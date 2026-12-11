package com.easybi.metadataio.relationship;

import com.easybi.common.ApiException;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipService;
import com.easybi.graph.relationship.RelationshipService.CreateRequest;
import com.easybi.graph.relationship.RelationshipService.EditRequest;
import com.easybi.graph.relationship.RelationshipService.ReviewRequest;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ExportFile;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.Table.Row;
import com.easybi.metadataio.io.TabularReader;
import com.easybi.metadataio.io.TabularWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Relationships as CSV. Export: the registry's relationships of one connection (or all), VERIFIED ones unless another
 * state is asked for, with both sides by connection, schema, table and columns. Import (reviewers only): every row
 * becomes a VERIFIED relationship. A new join is created as HUMAN_DEFINED; a discovered candidate (PENDING_REVIEW or
 * INFERRED) for the same columns is approved; a join a reviewer rejected is a CONFLICT and stays rejected. Rows are
 * matched by their columns in either direction, so a second import of the same file changes nothing.
 */
@Service
public class RelationshipFiles {

    static final List<String> COLUMNS = List.of("key", "connection", "source_schema", "source_table",
            "source_columns", "target_schema", "target_table", "target_columns", "cardinality", "state", "method",
            "note");

    private final RelationshipRepository repository;
    private final RelationshipService service;
    private final CatalogRefs catalog;

    public RelationshipFiles(RelationshipRepository repository, RelationshipService service, CatalogRefs catalog) {
        this.repository = repository;
        this.service = service;
        this.catalog = catalog;
    }

    /**
     * @param state VERIFIED (default), PENDING_REVIEW, INFERRED, REJECTED or ALL
     */
    public ExportFile export(String connection, String schema, String state, int maxRows) {
        State wanted = null;
        String s = state == null || state.isBlank() ? "VERIFIED" : state.trim().toUpperCase(Locale.ROOT);
        if (!s.equals("ALL")) {
            try {
                wanted = State.valueOf(s);
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "state must be VERIFIED, PENDING_REVIEW, INFERRED, "
                        + "REJECTED or ALL");
            }
        }
        List<Relationship> all = connection == null || connection.isBlank()
                ? repository.activeInStates(List.of(State.values()))
                : repository.ofConnection(connection.trim());
        List<List<String>> rows = new ArrayList<>();
        for (Relationship r : all) {
            boolean inSchema = schema == null || schema.isBlank() || r.source().schema().equals(schema.trim())
                    || r.target().schema().equals(schema.trim());
            if (r.active() && inSchema && (wanted == null || r.state() == wanted)) {
                rows.add(new ArrayList<>(Arrays.asList(r.key(), r.connectionKey(), r.source().schema(),
                        r.source().table(), String.join("|", r.source().columns()), r.target().schema(),
                        r.target().table(), String.join("|", r.target().columns()), r.cardinality().name(),
                        r.state().name(), r.method().name(), r.note())));
            }
        }
        ExportFile.checkSize(rows.size(), maxRows);
        String name = "easybi-relationships" + (connection == null || connection.isBlank() ? "" : "-"
                + connection.trim().replaceAll("[^A-Za-z0-9_.-]", "_")) + ".csv";
        return new ExportFile(name, ExportFile.CSV, TabularWriter.csv(COLUMNS, rows), Map.of("relationships",
                rows.size()));
    }

    public void run(ImportRun run, AppUser user, byte[] bytes, int maxRows) {
        Table table = TabularReader.csv(bytes, "csv", maxRows);
        TabularReader.require(table, "connection", "source_schema", "source_table", "source_columns",
                "target_schema", "target_table", "target_columns");
        for (Row r : table.rows()) {
            run.step(table.name(), r.number(), "RELATIONSHIP", ref(r), () -> row(user, r));
        }
    }

    private Outcome row(AppUser user, Row r) {
        TableRef source = catalog.requireTable(r.get("connection"), r.get("source_schema"), r.get("source_table"));
        TableRef target = catalog.requireTable(r.get("connection"), r.get("target_schema"), r.get("target_table"));
        List<String> sourceColumns = columns(r.get("source_columns"), "source_columns");
        List<String> targetColumns = columns(r.get("target_columns"), "target_columns");
        Cardinality cardinality = cardinality(r.get("cardinality"));
        String note = r.get("note");
        String signature = com.easybi.graph.relationship.RelationshipModel.signature(source.canonicalId(),
                sourceColumns, target.canonicalId(), targetColumns);
        Relationship existing = repository.findBySignature(signature).orElse(null);
        if (existing == null) {
            service.create(user, new CreateRequest(source.id(), sourceColumns, target.id(), targetColumns,
                    cardinality == null ? Cardinality.MANY_TO_ONE : cardinality, note));
            return Outcome.created();
        }
        if (existing.state() == State.REJECTED) {
            throw new ApiException(HttpStatus.CONFLICT, "A reviewer rejected this join (" + existing.key()
                    + "); approve it in the app if it is right after all");
        }
        List<String> changes = new ArrayList<>();
        if (existing.state() != State.VERIFIED) {
            service.approve(user, existing.id(), new ReviewRequest(note == null ? "Imported" : note));
            changes.add("state");
        }
        if (cardinality != null) {
            boolean sameDirection = existing.source().canonicalId().equals(source.canonicalId())
                    && existing.source().columns().equals(sourceColumns);
            Cardinality asStored = sameDirection ? cardinality : cardinality.reversed();
            if (asStored != existing.cardinality()) {
                service.edit(user, existing.id(), new EditRequest(null, null, asStored));
                changes.add("cardinality");
            }
        }
        return Outcome.of(false, changes);
    }

    static List<String> columns(String value, String field) {
        if (value == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, field + " is required");
        }
        return Arrays.stream(value.split("\\|")).map(String::strip).filter(c -> !c.isEmpty()).toList();
    }

    static Cardinality cardinality(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Cardinality.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "cardinality must be MANY_TO_ONE, ONE_TO_ONE, "
                    + "ONE_TO_MANY or MANY_TO_MANY");
        }
    }

    private static String ref(Row r) {
        return r.get("connection") + "/" + r.get("source_schema") + "." + r.get("source_table") + "("
                + r.get("source_columns") + ") -> " + r.get("target_schema") + "." + r.get("target_table") + "("
                + r.get("target_columns") + ")";
    }
}
