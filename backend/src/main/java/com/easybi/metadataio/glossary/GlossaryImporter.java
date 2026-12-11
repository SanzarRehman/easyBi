package com.easybi.metadataio.glossary;

import com.easybi.common.ApiException;
import com.easybi.glossary.DomainService;
import com.easybi.glossary.GlossaryApi.DomainRequest;
import com.easybi.glossary.GlossaryApi.DomainView;
import com.easybi.glossary.GlossaryApi.MappingRequest;
import com.easybi.glossary.GlossaryApi.MappingView;
import com.easybi.glossary.GlossaryApi.PendingRevision;
import com.easybi.glossary.GlossaryApi.SynonymRequest;
import com.easybi.glossary.GlossaryApi.SynonymView;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermRequest;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryApi.TermView;
import com.easybi.glossary.GlossaryApi.WorkflowRequest;
import com.easybi.glossary.GlossaryProperties;
import com.easybi.glossary.MappingService;
import com.easybi.glossary.TermReviewService;
import com.easybi.glossary.TermService;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ContentKeys;
import com.easybi.metadataio.ContentKeys.Kind;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.Table.Row;
import com.easybi.metadataio.io.TabularReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Imports glossary rows through the glossary services, so every change is validated, versioned and audited as if
 * made in the app. Rows are matched by key and only written when they differ, so importing a file twice changes
 * nothing the second time. Imports add: synonyms and mappings missing from a file are kept.
 *
 * <p>New terms land as DRAFT, and edits to an APPROVED term become its pending revision. With {@code asApproved}
 * (the importer is always an approver) they are submitted and approved at once; when
 * {@code easybi.glossary.require-different-approver} is on they are only submitted (IN_REVIEW).
 */
@Service
public class GlossaryImporter {

    /** A row and the sheet it came from. */
    public record Item(String sheet, Row row) {
    }

    private static final String IMPORT_COMMENT = "Imported";

    private final DomainService domains;
    private final TermService terms;
    private final TermReviewService reviews;
    private final MappingService mappings;
    private final CatalogRefs catalog;
    private final ContentKeys keys;
    private final boolean differentApprover;

    public GlossaryImporter(DomainService domains, TermService terms, TermReviewService reviews,
                            MappingService mappings, CatalogRefs catalog, ContentKeys keys,
                            GlossaryProperties properties) {
        this.domains = domains;
        this.terms = terms;
        this.reviews = reviews;
        this.mappings = mappings;
        this.catalog = catalog;
        this.keys = keys;
        this.differentApprover = properties.requireDifferentApprover();
    }

    /** The rows of a glossary file by record type. */
    public record Input(List<Item> domains, List<Item> terms, List<Item> mappings) {
    }

    /**
     * Reads an XLSX workbook (sheets Domains, Terms and Mappings; any may be missing, other sheets are ignored) or a
     * CSV file with a {@code record} column.
     */
    public static Input read(byte[] bytes, Format format, int maxRows) {
        List<Item> domainRows = new ArrayList<>();
        List<Item> termRows = new ArrayList<>();
        List<Item> mappingRows = new ArrayList<>();
        if (format == Format.CSV) {
            Table table = TabularReader.csv(bytes, "csv", maxRows);
            TabularReader.require(table, "record");
            for (Row r : table.rows()) {
                String record = r.get("record") == null ? "" : r.get("record").toUpperCase(Locale.ROOT);
                switch (record) {
                    case "DOMAIN" -> domainRows.add(new Item("csv", r));
                    case "TERM" -> termRows.add(new Item("csv", r));
                    case "MAPPING" -> mappingRows.add(new Item("csv", r));
                    default -> throw bad("Row " + r.number() + ": record must be DOMAIN, TERM or MAPPING");
                }
            }
        } else {
            Map<String, Table> sheets = TabularReader.xlsx(bytes, maxRows);
            Table d = sheets.get(GlossaryFormat.DOMAINS.toLowerCase(Locale.ROOT));
            Table t = sheets.get(GlossaryFormat.TERMS.toLowerCase(Locale.ROOT));
            Table m = sheets.get(GlossaryFormat.MAPPINGS.toLowerCase(Locale.ROOT));
            if (d == null && t == null && m == null) {
                throw bad("The workbook has none of the sheets Domains, Terms and Mappings");
            }
            if (d != null) {
                TabularReader.require(d, "key", "name");
                d.rows().forEach(r -> domainRows.add(new Item(d.name(), r)));
            }
            if (t != null) {
                TabularReader.require(t, "key", "name", "definition");
                t.rows().forEach(r -> termRows.add(new Item(t.name(), r)));
            }
            if (m != null) {
                TabularReader.require(m, "term_key", "target_type");
                m.rows().forEach(r -> mappingRows.add(new Item(m.name(), r)));
            }
        }
        return new Input(domainRows, termRows, mappingRows);
    }

    // ---- domains ----------------------------------------------------------------------------------------------

    /** Domains, parents first (a parent defined later in the file is handled before its children). */
    public void domains(ImportRun run, AppUser user, List<Item> items) {
        for (Item item : parentsFirst(items)) {
            Row r = item.row();
            run.step(item.sheet(), r.number(), "DOMAIN", r.get("key"), () -> domain(user, r));
        }
    }

    private Outcome domain(AppUser user, Row r) {
        String key = ContentKeys.check(r.get("key"), "A domain");
        Long parentId = r.get("parent_key") == null ? null : keys.require(Kind.DOMAIN, r.get("parent_key"));
        Long ownerId = r.get("owner") == null ? null : catalog.requireUser(r.get("owner"));
        DomainRequest request = new DomainRequest(key, r.get("name"), r.get("description"), ownerId, parentId);
        DomainView current = keys.id(Kind.DOMAIN, key).map(domains::get).orElse(null);
        if (current == null) {
            domains.create(user, request);
            return Outcome.created();
        }
        List<String> changes = new ArrayList<>();
        diff(changes, "name", current.name(), r.get("name"));
        diff(changes, "description", current.description(), r.get("description"));
        diff(changes, "parent_key", current.parent() == null ? null : current.parent().id(), parentId);
        diff(changes, "owner", current.owner() == null ? null : current.owner().id(), ownerId);
        if (!changes.isEmpty()) {
            domains.update(user, current.id(), request);
        }
        return Outcome.of(false, changes);
    }

    static List<Item> parentsFirst(List<Item> items) {
        List<Item> ordered = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        Set<String> inFile = new HashSet<>();
        items.forEach(i -> inFile.add(i.row().get("key")));
        List<Item> pending = new ArrayList<>(items);
        boolean progress = true;
        while (!pending.isEmpty() && progress) {
            progress = false;
            for (Item i : List.copyOf(pending)) {
                String parent = i.row().get("parent_key");
                if (parent == null || !inFile.contains(parent) || placed.contains(parent)) {
                    ordered.add(i);
                    placed.add(i.row().get("key"));
                    pending.remove(i);
                    progress = true;
                }
            }
        }
        ordered.addAll(pending); // a loop: these fail on their missing parent
        return ordered;
    }

    // ---- terms ------------------------------------------------------------------------------------------------

    public void terms(ImportRun run, AppUser user, List<Item> items, boolean asApproved) {
        for (Item item : items) {
            Row r = item.row();
            run.step(item.sheet(), r.number(), "TERM", r.get("key"), () -> term(user, r, asApproved));
        }
    }

    private Outcome term(AppUser user, Row r, boolean asApproved) {
        String key = ContentKeys.check(r.get("key"), "A term");
        Long domainId = r.get("domain_key") == null ? null : keys.require(Kind.DOMAIN, r.get("domain_key"));
        Long ownerId = r.get("owner") == null ? null : catalog.requireUser(r.get("owner"));
        Boolean certified = bool(r.get("certified"));
        List<String> synonyms = split(r.get("synonyms"));
        Long id = keys.id(Kind.TERM, key).orElse(null);
        if (id == null) {
            TermView created = terms.create(user, new TermRequest(key, r.get("name"), r.get("definition"), domainId,
                    ownerId, certified, synonyms, null, IMPORT_COMMENT));
            String note = asApproved ? approve(user, created) : null;
            return Outcome.created().withReason(note);
        }
        TermView current = terms.get(user, id);
        Content wanted = new Content(r.get("name"), r.get("definition"), domainId, ownerId,
                certified == null ? current.certificationRequested() : certified);
        List<String> changes = new ArrayList<>(wanted.diff(Content.live(current)));
        if (!changes.isEmpty() && current.status() == TermStatus.DEPRECATED) {
            throw new ApiException(HttpStatus.CONFLICT, "Term '" + key + "' is deprecated; restore it before "
                    + "importing changes to it");
        }
        PendingRevision pending = current.pendingRevision();
        if (!changes.isEmpty() && pending != null && wanted.diff(Content.pending(pending)).isEmpty()) {
            changes.clear(); // the file matches the revision already waiting for review
        }
        String note = null;
        if (!changes.isEmpty()) {
            current = terms.update(user, id, new TermRequest(null, wanted.name(), wanted.definition(), domainId,
                    ownerId, wanted.certified(), null, null, IMPORT_COMMENT));
            if (current.pendingRevision() != null) {
                note = "Saved as a pending revision of the approved term";
            }
        }
        if (asApproved && current.status() != TermStatus.DEPRECATED
                && (current.status() != TermStatus.APPROVED || current.pendingRevision() != null)) {
            note = approve(user, current);
            changes.add("status");
        }
        changes.addAll(addSynonyms(user, current, synonyms));
        return Outcome.of(false, changes).withReason(note);
    }

    /** Submits (when still a draft) and approves a term or its pending revision; returns a note for the plan. */
    private String approve(AppUser user, TermView term) {
        boolean draft = term.pendingRevision() != null
                ? term.pendingRevision().status() == com.easybi.glossary.GlossaryApi.RevisionStatus.DRAFT
                : term.status() == TermStatus.DRAFT;
        if (draft) {
            reviews.submit(user, term.id(), new WorkflowRequest(IMPORT_COMMENT));
        }
        if (differentApprover) {
            return "Submitted for review: another person must approve it "
                    + "(easybi.glossary.require-different-approver)";
        }
        reviews.approve(user, term.id(), new WorkflowRequest(IMPORT_COMMENT));
        return "Approved on import";
    }

    private List<String> addSynonyms(AppUser user, TermView term, List<String> wanted) {
        Set<String> have = new HashSet<>();
        term.synonyms().stream().map(SynonymView::synonym).forEach(s -> have.add(s.toLowerCase(Locale.ROOT)));
        boolean added = false;
        for (String synonym : wanted) {
            if (have.add(synonym.toLowerCase(Locale.ROOT))) {
                terms.addSynonym(user, term.id(), new SynonymRequest(synonym));
                added = true;
            }
        }
        return added ? List.of("synonyms") : List.of();
    }

    /** The comparable content of a term (live text or pending revision). */
    record Content(String name, String definition, Long domainId, Long ownerId, boolean certified) {
        static Content live(TermView t) {
            return new Content(t.name(), t.definition(), t.domain() == null ? null : t.domain().id(),
                    t.owner() == null ? null : t.owner().id(), t.certificationRequested());
        }

        static Content pending(PendingRevision p) {
            return new Content(p.name(), p.definition(), p.domain() == null ? null : p.domain().id(),
                    p.owner() == null ? null : p.owner().id(), p.certified());
        }

        List<String> diff(Content other) {
            List<String> changes = new ArrayList<>();
            GlossaryImporter.diff(changes, "name", other.name(), name);
            GlossaryImporter.diff(changes, "definition", other.definition(), definition);
            GlossaryImporter.diff(changes, "domain_key", other.domainId(), domainId);
            GlossaryImporter.diff(changes, "owner", other.ownerId(), ownerId);
            GlossaryImporter.diff(changes, "certified", other.certified(), certified);
            return changes;
        }
    }

    // ---- mappings ---------------------------------------------------------------------------------------------

    public void mappings(ImportRun run, AppUser user, List<Item> items) {
        for (Item item : items) {
            Row r = item.row();
            run.step(item.sheet(), r.number(), "MAPPING", mappingRef(r), () -> mapping(user, r));
        }
    }

    private Outcome mapping(AppUser user, Row r) {
        String termKey = r.get("term_key");
        if (termKey == null) {
            throw bad("A mapping needs term_key");
        }
        long termId = keys.require(Kind.TERM, termKey);
        TargetType type = targetType(r.get("target_type"));
        MappingRequest request = switch (type) {
            case TABLE, COLUMN -> {
                TableRef table = catalog.requireTable(r.get("connection"), r.get("schema"), r.get("table"));
                if (type == TargetType.TABLE) {
                    yield new MappingRequest(type, table.id(), null);
                }
                if (r.get("column") == null) {
                    throw bad("A COLUMN mapping needs the column");
                }
                yield new MappingRequest(type, catalog.requireColumn(table, r.get("column")), null);
            }
            case DATASET, DATASET_FIELD -> {
                if (r.get("dataset") == null) {
                    throw bad("A " + type + " mapping needs the dataset key");
                }
                long dataset = keys.require(Kind.DATASET, r.get("dataset"));
                if (type == TargetType.DATASET_FIELD && r.get("field") == null) {
                    throw bad("A DATASET_FIELD mapping needs the field");
                }
                yield new MappingRequest(type, dataset, type == TargetType.DATASET ? null : r.get("field"));
            }
        };
        TermView term = terms.get(user, termId);
        for (MappingView m : term.mappings()) {
            if (m.targetType() == type && Objects.equals(m.targetId(), request.targetId())
                    && Objects.equals(m.field(), request.field())) {
                return Outcome.unchanged();
            }
        }
        mappings.add(user, termId, request);
        return Outcome.created();
    }

    static String mappingRef(Row r) {
        String target = r.get("dataset") != null
                ? r.get("dataset") + (r.get("field") == null ? "" : "." + r.get("field"))
                : String.join(".", nonNull(r.get("connection"), r.get("schema"), r.get("table"), r.get("column")));
        return r.get("term_key") + " -> " + target;
    }

    private static TargetType targetType(String value) {
        try {
            return TargetType.valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw bad("target_type must be TABLE, COLUMN, DATASET or DATASET_FIELD");
        }
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    static void diff(List<String> changes, String field, Object current, Object wanted) {
        if (!Objects.equals(normalize(current), normalize(wanted))) {
            changes.add(field);
        }
    }

    private static Object normalize(Object value) {
        if (value instanceof String s) {
            String trimmed = s.strip();
            return trimmed.isEmpty() ? null : trimmed;
        }
        return value;
    }

    /** "TRUE", "yes", "1" and "x" are true; "FALSE", "no", "0" false; blank is "not given". */
    static Boolean bool(String value) {
        if (value == null) {
            return null;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true", "yes", "y", "1", "x" -> true;
            case "false", "no", "n", "0" -> false;
            default -> throw bad("'" + value + "' is not TRUE or FALSE");
        };
    }

    /** "a | b|c" → [a, b, c], without blanks or duplicates. */
    static List<String> split(String value) {
        if (value == null) {
            return List.of();
        }
        Set<String> parts = new LinkedHashSet<>();
        Arrays.stream(value.split("\\|")).map(String::strip).filter(s -> !s.isEmpty()).forEach(parts::add);
        return List.copyOf(parts);
    }

    private static List<String> nonNull(String... values) {
        return Arrays.stream(values).filter(Objects::nonNull).toList();
    }

    static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
