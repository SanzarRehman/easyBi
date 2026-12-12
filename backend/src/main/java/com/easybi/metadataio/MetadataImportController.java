package com.easybi.metadataio;

import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.ImportApi.Artifact;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.ImportApi.ImportJob;
import com.easybi.metadataio.ImportApi.Mode;
import com.easybi.metadataio.ImportEngine.Upload;
import com.easybi.metadataio.bundle.BundleImporter;
import com.easybi.metadataio.bundle.BundleModel.Bundle;
import com.easybi.metadataio.catalog.CatalogImporter;
import com.easybi.metadataio.glossary.GlossaryImporter;
import com.easybi.metadataio.glossary.GlossaryImporter.Input;
import com.easybi.knowledge.KnowledgeController;
import com.easybi.metadataio.knowledge.KnowledgePack.Pack;
import com.easybi.metadataio.knowledge.KnowledgePackImporter;
import com.easybi.metadataio.relationship.RelationshipFiles;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Metadata imports (multipart/form-data, part {@code file}). {@code mode=DRY_RUN} (the default) returns the full
 * plan and changes nothing; {@code mode=APPLY} carries it out in one transaction, and only when no row has a
 * conflict or error unless {@code skipErrors=true}. Every attempt is stored as an import job and audited.
 */
@RestController
@RequestMapping("/api/metadata")
public class MetadataImportController {

    private final ImportEngine engine;
    private final GlossaryImporter glossary;
    private final CatalogImporter catalog;
    private final RelationshipFiles relationships;
    private final BundleImporter bundles;
    private final KnowledgePackImporter knowledge;
    private final MetadataProperties properties;

    public MetadataImportController(ImportEngine engine, GlossaryImporter glossary, CatalogImporter catalog,
                                    RelationshipFiles relationships, BundleImporter bundles,
                                    KnowledgePackImporter knowledge, MetadataProperties properties) {
        this.knowledge = knowledge;
        this.engine = engine;
        this.glossary = glossary;
        this.catalog = catalog;
        this.relationships = relationships;
        this.bundles = bundles;
        this.properties = properties;
    }

    @PostMapping(value = "/glossary/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(MetadataRoles.STEWARDS)
    public ImportJob glossary(@AuthenticationPrincipal AppUser user, @RequestPart("file") MultipartFile file,
                              @RequestParam(defaultValue = "DRY_RUN") Mode mode,
                              @RequestParam(required = false) String format,
                              @RequestParam(defaultValue = "false") boolean asApproved,
                              @RequestParam(defaultValue = "false") boolean skipErrors) {
        Upload upload = upload(file, format, Set.of(Format.XLSX, Format.CSV));
        int maxRows = properties.maxImportRows();
        return engine.run(user, Artifact.GLOSSARY, upload, mode, skipErrors, Map.of("asApproved", asApproved),
                run -> {
                    Input input = GlossaryImporter.read(upload.bytes(), upload.format(), maxRows);
                    glossary.domains(run, user, input.domains());
                    glossary.terms(run, user, input.terms(), asApproved);
                    glossary.mappings(run, user, input.mappings());
                });
    }

    @PostMapping(value = "/catalog/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(MetadataRoles.STEWARDS)
    public ImportJob catalog(@AuthenticationPrincipal AppUser user, @RequestPart("file") MultipartFile file,
                             @RequestParam(defaultValue = "DRY_RUN") Mode mode,
                             @RequestParam(defaultValue = "false") boolean skipErrors) {
        Upload upload = upload(file, null, Set.of(Format.XLSX));
        return engine.run(user, Artifact.CATALOG, upload, mode, skipErrors, Map.of(),
                run -> catalog.run(run, user, upload.bytes(), properties.maxImportRows()));
    }

    @PostMapping(value = "/relationships/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(MetadataRoles.STEWARDS)
    public ImportJob relationships(@AuthenticationPrincipal AppUser user, @RequestPart("file") MultipartFile file,
                                   @RequestParam(defaultValue = "DRY_RUN") Mode mode,
                                   @RequestParam(defaultValue = "false") boolean skipErrors) {
        Upload upload = upload(file, null, Set.of(Format.CSV));
        return engine.run(user, Artifact.RELATIONSHIPS, upload, mode, skipErrors, Map.of(),
                run -> relationships.run(run, user, upload.bytes(), properties.maxImportRows()));
    }

    @PostMapping(value = "/bundle/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(MetadataRoles.PLATFORM_ADMIN)
    public ImportJob bundle(@AuthenticationPrincipal AppUser user, @RequestPart("file") MultipartFile file,
                            @RequestParam(defaultValue = "DRY_RUN") Mode mode,
                            @RequestParam(defaultValue = "false") boolean includeMembers,
                            @RequestParam(defaultValue = "false") boolean asApproved,
                            @RequestParam(defaultValue = "false") boolean skipErrors) {
        Upload upload = upload(file, null, Set.of(Format.JSON));
        BundleImporter.Options options = new BundleImporter.Options(includeMembers, asApproved);
        return engine.run(user, Artifact.BUNDLE, upload, mode, skipErrors,
                Map.of("includeMembers", includeMembers, "asApproved", asApproved), run -> {
                    Bundle bundle = bundles.read(upload.bytes());
                    int rows = BundleImporter.size(bundle);
                    if (rows > properties.maxImportRows()) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "The bundle has " + rows
                                + " objects; at most " + properties.maxImportRows()
                                + " can be imported at once (easybi.metadata.max-import-rows)");
                    }
                    bundles.run(run, user, bundle, options);
                });
    }

    /**
     * A knowledge pack. {@code connection}: the key of the connection to apply it to, when it is not the one the pack
     * was exported from (a copy of the same database under another name, say).
     */
    @PostMapping(value = "/knowledge/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(KnowledgeController.STEWARDS)
    public ImportJob knowledge(@AuthenticationPrincipal AppUser user, @RequestPart("file") MultipartFile file,
                               @RequestParam(defaultValue = "DRY_RUN") Mode mode,
                               @RequestParam(required = false) String connection,
                               @RequestParam(defaultValue = "false") boolean skipErrors) {
        Upload upload = upload(file, null, Set.of(Format.JSON));
        Map<String, Object> options = connection == null || connection.isBlank() ? Map.of()
                : Map.of("connection", connection.trim());
        return engine.run(user, Artifact.KNOWLEDGE, upload, mode, skipErrors, options, run -> {
            Pack pack = knowledge.read(upload.bytes());
            int rows = KnowledgePackImporter.size(pack);
            if (rows > properties.maxImportRows()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The pack has " + rows + " objects; at most "
                        + properties.maxImportRows() + " can be imported at once (easybi.metadata.max-import-rows)");
            }
            knowledge.run(run, user, pack, connection, mode == Mode.DRY_RUN);
        });
    }

    /** Reads the upload, checking its size and format (from the parameter, else the file name). */
    private Upload upload(MultipartFile file, String format, Set<Format> allowed) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a file to import");
        }
        if (file.getSize() > properties.maxImportBytes()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "The file is larger than "
                    + properties.maxImportMb() + " MB (easybi.metadata.max-import-mb)");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        Format chosen = format != null ? MetadataExportController.format(format, allowed) : fromName(name, allowed);
        try {
            return new Upload(name.isBlank() ? null : shorten(name), file.getBytes(), chosen);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file could not be read");
        }
    }

    static Format fromName(String name, Set<Format> allowed) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (Format f : allowed) {
            if (lower.endsWith("." + f.name().toLowerCase(Locale.ROOT))) {
                return f;
            }
        }
        if (allowed.size() == 1) {
            return allowed.iterator().next();
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "Name the file .xlsx or .csv, or say which it is with format");
    }

    private static String shorten(String name) {
        return name.length() > 255 ? name.substring(0, 255) : name;
    }
}
