package com.easybi.metadataio;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.bundle.BundleExporter;
import com.easybi.metadataio.bundle.BundleModel.Section;
import com.easybi.metadataio.catalog.CatalogExporter;
import com.easybi.knowledge.KnowledgeController;
import com.easybi.metadataio.glossary.GlossaryExporter;
import com.easybi.metadataio.knowledge.KnowledgePackExporter;
import com.easybi.metadataio.relationship.RelationshipFiles;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Metadata exports, as file downloads (Content-Disposition: attachment). Every catalog reader may export; a file
 * only ever holds what the caller can already see. Every export is audited (METADATA_EXPORT).
 */
@RestController
@RequestMapping("/api/metadata")
@PreAuthorize(MetadataRoles.READERS)
public class MetadataExportController {

    private final GlossaryExporter glossary;
    private final CatalogExporter catalog;
    private final RelationshipFiles relationships;
    private final BundleExporter bundles;
    private final KnowledgePackExporter knowledge;
    private final MetadataProperties properties;
    private final AuditService audit;

    public MetadataExportController(GlossaryExporter glossary, CatalogExporter catalog,
                                    RelationshipFiles relationships, BundleExporter bundles,
                                    KnowledgePackExporter knowledge, MetadataProperties properties,
                                    AuditService audit) {
        this.glossary = glossary;
        this.catalog = catalog;
        this.relationships = relationships;
        this.bundles = bundles;
        this.knowledge = knowledge;
        this.properties = properties;
        this.audit = audit;
    }

    @GetMapping("/glossary/export")
    public ResponseEntity<byte[]> glossary(@AuthenticationPrincipal AppUser user,
                                           @RequestParam(defaultValue = "xlsx") String format) {
        Format chosen = format(format, Set.of(Format.XLSX, Format.CSV));
        return send(user, "GLOSSARY", chosen, glossary.export(user, chosen, properties.maxExportRows()),
                Map.of());
    }

    @GetMapping("/catalog/export")
    public ResponseEntity<byte[]> catalog(@AuthenticationPrincipal AppUser user, @RequestParam String connection,
                                          @RequestParam(required = false) String schema) {
        return send(user, "CATALOG", Format.XLSX, catalog.export(connection, schema, properties.maxExportRows()),
                scope(connection, schema));
    }

    @GetMapping("/relationships/export")
    public ResponseEntity<byte[]> relationships(@AuthenticationPrincipal AppUser user,
                                                @RequestParam(required = false) String connection,
                                                @RequestParam(required = false) String schema,
                                                @RequestParam(required = false) String state) {
        return send(user, "RELATIONSHIPS", Format.CSV,
                relationships.export(connection, schema, state, properties.maxExportRows()), scope(connection, schema));
    }

    @GetMapping("/bundle/export")
    public ResponseEntity<byte[]> bundle(@AuthenticationPrincipal AppUser user,
                                         @RequestParam(required = false) Set<Section> sections,
                                         @RequestParam(required = false) Set<String> workspaces,
                                         @RequestParam(defaultValue = "false") boolean includeMembers) {
        return send(user, "BUNDLE", Format.JSON, bundles.export(user,
                new BundleExporter.Request(sections, workspaces, includeMembers), properties.maxExportRows()),
                Map.of("includeMembers", includeMembers));
    }

    /** The prepared knowledge of one connection (or one schema of it): stewards only, since it carries examples. */
    @GetMapping("/knowledge/export")
    @PreAuthorize(KnowledgeController.STEWARDS)
    public ResponseEntity<byte[]> knowledge(@AuthenticationPrincipal AppUser user, @RequestParam String connection,
                                            @RequestParam(required = false) String schema) {
        return send(user, "KNOWLEDGE", Format.JSON,
                knowledge.export(user, connection, schema, properties.maxExportRows()), scope(connection, schema));
    }

    private ResponseEntity<byte[]> send(AppUser user, String artifact, Format format, ExportFile file,
                                        Map<String, Object> scope) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("artifact", artifact);
        details.put("format", format.name());
        details.put("file", file.fileName());
        details.put("counts", file.counts());
        details.putAll(scope);
        audit.record(user.username(), "METADATA_EXPORT", "METADATA_EXPORT", null, details);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.bytes());
    }

    private static Map<String, Object> scope(String connection, String schema) {
        Map<String, Object> scope = new LinkedHashMap<>();
        if (connection != null) {
            scope.put("connection", connection);
        }
        if (schema != null) {
            scope.put("schema", schema);
        }
        return scope;
    }

    static Format format(String value, Set<Format> allowed) {
        Format format;
        try {
            format = Format.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            format = null;
        }
        if (format == null || !allowed.contains(format)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "format must be one of " + allowed.stream()
                    .map(f -> f.name().toLowerCase(Locale.ROOT)).sorted().toList());
        }
        return format;
    }
}
