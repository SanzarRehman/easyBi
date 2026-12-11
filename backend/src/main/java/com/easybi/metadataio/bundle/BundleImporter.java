package com.easybi.metadataio.bundle;

import static com.easybi.metadataio.bundle.BundleAccessImporter.bad;
import static com.easybi.metadataio.bundle.BundleAccessImporter.nonNull;

import com.easybi.identity.AppUser;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.bundle.BundleModel.Bundle;
import com.easybi.metadataio.bundle.BundleModel.ConnectionRef;
import com.easybi.metadataio.bundle.BundleModel.Glossary;
import com.easybi.metadataio.bundle.BundleModel.VirtualTable;
import com.easybi.virtualtable.VirtualTableService;
import com.easybi.metadataio.glossary.GlossaryImporter;
import com.easybi.metadataio.glossary.GlossaryImporter.Item;
import com.easybi.metadataio.io.Table.Row;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports an environment bundle. Order: connections (checked, never created), glossary domains and terms, custom
 * SQL tables, access
 * attributes and policies, workspaces, datasets, reports, dashboards, and last the glossary mappings (they may point
 * at datasets of the bundle).
 */
@Service
public class BundleImporter {

    /** Choices of a bundle import. */
    public record Options(boolean includeMembers, boolean asApproved) {
    }

    private final JsonMapper json;
    private final CatalogRefs catalog;
    private final GlossaryImporter glossary;
    private final BundleAccessImporter access;
    private final BundleContentImporter content;
    private final VirtualTableService virtual;

    public BundleImporter(JsonMapper json, CatalogRefs catalog, GlossaryImporter glossary,
                          BundleAccessImporter access, BundleContentImporter content, VirtualTableService virtual) {
        this.virtual = virtual;
        this.json = json;
        this.catalog = catalog;
        this.glossary = glossary;
        this.access = access;
        this.content = content;
    }

    /** Reads and checks a bundle file; 400 when it is not one this version understands. */
    public Bundle read(byte[] bytes) {
        Bundle bundle;
        try {
            bundle = json.readerFor(Bundle.class).without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(bytes);
        } catch (JacksonException e) {
            throw bad("The file is not a valid EasyBI bundle (JSON): " + e.getOriginalMessage());
        }
        if (bundle == null || !BundleModel.FORMAT.equals(bundle.format())) {
            throw bad("The file is not an EasyBI bundle (\"format\" must be \"" + BundleModel.FORMAT + "\")");
        }
        if (bundle.version() == null || bundle.version() > BundleModel.VERSION || bundle.version() < 1) {
            throw bad("This EasyBI understands bundle version " + BundleModel.VERSION + "; the file has version "
                    + bundle.version());
        }
        return bundle;
    }

    /** Row count of a bundle, for the import row limit. */
    public static int size(Bundle b) {
        return BundleExporter.counts(b).values().stream().mapToInt(Integer::intValue).sum();
    }

    public void run(ImportRun run, AppUser user, Bundle bundle, Options options) {
        connections(run, bundle.connections());
        Glossary g = bundle.glossary();
        if (g != null) {
            glossary.domains(run, user, items("domains", nonNull(g.domains()).stream().map(d -> row(
                    "key", d.key(), "name", d.name(), "description", d.description(), "parent_key", d.parentKey(),
                    "owner", d.owner())).toList()));
            glossary.terms(run, user, items("terms", nonNull(g.terms()).stream().map(t -> row(
                    "key", t.key(), "name", t.name(), "definition", t.definition(), "domain_key", t.domainKey(),
                    "owner", t.owner(), "certified", t.certified() == null ? null : t.certified().toString(),
                    "synonyms", t.synonyms() == null ? null : String.join("|", t.synonyms()),
                    "status", t.status())).toList()), options.asApproved());
        }
        virtualTables(run, user, bundle.virtualTables());
        if (bundle.access() != null) {
            access.run(run, user, bundle.access());
        }
        content.workspaces(run, user, bundle.workspaces(), options.includeMembers());
        content.datasets(run, user, bundle.datasets());
        content.reports(run, user, bundle.reports());
        content.dashboards(run, user, bundle.dashboards());
        if (g != null) {
            glossary.mappings(run, user, items("mappings", nonNull(g.mappings()).stream().map(m -> row(
                    "term_key", m.termKey(), "target_type", m.targetType(), "connection", m.connection(),
                    "schema", m.schema(), "table", m.table(), "column", m.column(), "dataset", m.dataset(),
                    "field", m.field())).toList()));
        }
    }

    /** Connections must already exist here with the same key and type; their settings are never in a bundle. */
    private void connections(ImportRun run, List<ConnectionRef> connections) {
        int i = 0;
        for (ConnectionRef c : nonNull(connections)) {
            run.step("connections", ++i, "CONNECTION", c.key(), () -> {
                var here = catalog.connection(c.key()).orElseThrow(() -> bad("Connection '" + c.key()
                        + "' does not exist here. Create it under Data → Get data with the key '" + c.key()
                        + "' first; a bundle never carries connection settings or passwords."));
                if (c.type() != null && !c.type().equalsIgnoreCase(here.type())) {
                    throw bad("Connection '" + c.key() + "' is a " + here.type() + " connection here, but "
                            + c.type() + " in the bundle");
                }
                return Outcome.unchanged();
            });
        }
    }

    /**
     * Custom SQL tables, before policies and datasets that refer to them. Each one's SQL is checked and run (LIMIT 0)
     * on the target connection, like when an author saves it.
     */
    private void virtualTables(ImportRun run, AppUser user, List<VirtualTable> tables) {
        int i = 0;
        for (VirtualTable t : nonNull(tables)) {
            run.step("virtualTables", ++i, "VIRTUAL_TABLE", t.connection() + "/" + t.name(), () -> {
                if (t.connection() == null || t.connection().isBlank()) {
                    throw bad("The custom SQL table has no connection key");
                }
                var applied = virtual.apply(user, t.connection(), t.name(), t.description(), t.sql());
                return Outcome.of(applied.created(), applied.changes());
            });
        }
    }

    private static List<Item> items(String sheet, List<Map<String, String>> rows) {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            items.add(new Item(sheet, new Row(i + 1, rows.get(i))));
        }
        return items;
    }

    private static Map<String, String> row(String... pairs) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                values.put(pairs[i], pairs[i + 1]);
            }
        }
        return values;
    }
}
