package com.easybi.graph.guard;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.JoinKind;
import com.easybi.dataset.DatasetApi.UnverifiedJoin;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.RangeConditions;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.graph.relationship.RelationshipModel;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Keeps unapproved joins out of published datasets (KG-10). A dataset join is backed when the relationship registry
 * holds the same columns as VERIFIED (declared, approved or human-defined), or when a declared foreign key covers
 * them and no reviewer rejected it. Unbacked joins are reported as warnings; publishing needs an explicit
 * acknowledgement, which records each join as a human-defined relationship (or approves the pending candidate).
 * A rejected relationship cannot be acknowledged away.
 */
@Component
public class JoinGuard {

    /** The roles that may review relationships (as {@code RelationshipController.REVIEWERS}). */
    static final Set<Role> REVIEWER_ROLES = Set.of(Role.PLATFORM_ADMIN, Role.DATA_ADMIN, Role.DATA_STEWARD);

    private final JdbcClient jdbc;
    private final RelationshipRepository relationships;
    private final RelationshipService service;

    public JoinGuard(JdbcClient jdbc, RelationshipRepository relationships, RelationshipService service) {
        this.jdbc = jdbc;
        this.relationships = relationships;
        this.service = service;
    }

    /** Joins of the dataset (in table order) that no VERIFIED relationship backs. Inactive tables are skipped. */
    public List<UnverifiedJoin> unverified(List<DatasetTable> tables) {
        Map<String, DatasetTable> byAlias = new HashMap<>();
        tables.forEach(t -> byAlias.put(t.alias(), t));
        List<UnverifiedJoin> result = new ArrayList<>();
        for (DatasetTable child : tables) {
            DatasetTable parent = child.parentAlias() == null ? null : byAlias.get(child.parentAlias());
            if (parent == null || !child.active() || !parent.active()) {
                continue;
            }
            if (child.joinType() == JoinType.CROSS || child.rangeJoin()) {
                result.add(unregistrable(parent, child));
                continue;
            }
            if (child.joinColumns().isEmpty()) {
                continue;
            }
            List<String> parentColumns = child.joinColumns().stream().map(JoinColumn::parentColumn).toList();
            List<String> childColumns = child.joinColumns().stream().map(JoinColumn::childColumn).toList();
            String parentCanonical = canonical(parent.tableId());
            String childCanonical = canonical(child.tableId());
            Relationship registered = relationships.findBySignature(RelationshipModel.signature(parentCanonical,
                    parentColumns, childCanonical, childColumns)).orElse(null);
            boolean backed = registered != null ? registered.state() == State.VERIFIED
                    : declared(child.tableId(), childColumns, parentCanonical, parentColumns)
                    || declared(parent.tableId(), parentColumns, childCanonical, childColumns);
            if (!backed) {
                result.add(new UnverifiedJoin(child.alias(), parent.alias(), parent.tableId(),
                        parent.qualifiedName(), parentColumns, child.tableId(), child.qualifiedName(), childColumns,
                        child.cardinality(), child.relationship(), registered == null ? null : registered.id(),
                        registered == null ? null : registered.state().name()));
            }
        }
        return result;
    }

    /**
     * A range or CROSS join: the relationship registry (and the graph) only holds key equality, so no relationship
     * can back it. It is always reported, and acknowledging it records nothing in the registry.
     */
    private static UnverifiedJoin unregistrable(DatasetTable parent, DatasetTable child) {
        boolean cross = child.joinType() == JoinType.CROSS;
        List<String> conditions = new ArrayList<>();
        child.joinColumns().forEach(c -> conditions.add(parent.alias() + "." + c.parentColumn() + " = "
                + child.alias() + "." + c.childColumn()));
        conditions.addAll(RangeConditions.describe(child));
        return new UnverifiedJoin(child.alias(), parent.alias(), parent.tableId(), parent.qualifiedName(),
                child.joinColumns().stream().map(JoinColumn::parentColumn).toList(), child.tableId(),
                child.qualifiedName(), child.joinColumns().stream().map(JoinColumn::childColumn).toList(),
                child.cardinality(), child.relationship(), null, null, cross ? JoinKind.CROSS : JoinKind.RANGE,
                conditions);
    }

    /** A warning text per unverified join. */
    public static List<String> warnings(List<UnverifiedJoin> joins) {
        return joins.stream().map(j -> j.kind() == JoinKind.EQUALITY
                ? "Join '" + j.alias() + "' (" + j.parentTable() + j.parentColumns() + " = "
                + j.table() + j.columns() + ") is not backed by a verified relationship"
                + (j.relationshipState() == null ? "" : " (the registry has it as " + j.relationshipState() + ")")
                + "; publishing needs an acknowledgement"
                : "Join '" + j.alias() + "' (" + j.parentTable() + " to " + j.table() + ") is a "
                + (j.kind() == JoinKind.CROSS ? "CROSS join" : "range join (" + String.join("; ", j.conditions())
                + ")") + ", which no relationship can verify; publishing needs a reviewer's acknowledgement")
                .toList();
    }

    /**
     * Records the acknowledgement of the publisher: each join becomes a verified relationship. Refused (409) when a
     * reviewer rejected one of them.
     */
    public void acknowledge(AppUser user, long datasetId, List<UnverifiedJoin> joins) {
        if (joins.isEmpty()) {
            return;
        }
        // An acknowledged join becomes a VERIFIED relationship for everyone (Ask plans joins from them), so only the
        // roles that review relationships may vouch for one; a workspace administrator is not enough.
        if (REVIEWER_ROLES.stream().noneMatch(user::hasRole)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a data steward or a data or platform administrator "
                    + "can acknowledge joins that no verified relationship backs; ask one to verify them");
        }
        for (UnverifiedJoin j : joins) {
            if (State.REJECTED.name().equals(j.relationshipState())) {
                throw new ApiException(HttpStatus.CONFLICT, "Join '" + j.alias() + "' uses relationship "
                        + j.relationshipId() + ", which a reviewer rejected; change the dataset or ask a data "
                        + "steward to review it again");
            }
        }
        for (UnverifiedJoin j : joins) {
            if (j.kind() != JoinKind.EQUALITY) {
                continue; // nothing to record: the registry holds key equality only
            }
            Cardinality cardinality = j.cardinality() == null ? Cardinality.MANY_TO_ONE
                    : Cardinality.valueOf(j.cardinality().name());
            service.acknowledge(user, j.parentTableId(), j.parentColumns(), j.tableId(), j.columns(), cardinality,
                    Map.of("datasetId", datasetId, "join", j.alias()));
        }
    }

    private String canonical(long tableId) {
        return jdbc.sql("select canonical_id from bi_table where id = ?").param(tableId).query(String.class).single();
    }

    /** A declared foreign key on {@code tableId} over exactly these columns, pointing at these target columns. */
    private boolean declared(long tableId, List<String> columns, String targetCanonical, List<String> targetColumns) {
        return jdbc.sql("""
                        select exists (select 1 from bi_constraint
                                       where table_id = ? and constraint_type = 'FOREIGN_KEY'
                                         and ref_table_canonical_id = ?
                                         and columns = cast(? as text[]) and ref_columns = cast(? as text[]))""")
                .params(tableId, targetCanonical, pgArray(columns), pgArray(targetColumns))
                .query(Boolean.class).single();
    }

    /** A text[] literal; names are quoted and escaped, so any column name is safe. */
    static String pgArray(List<String> values) {
        StringBuilder s = new StringBuilder("{");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                s.append(',');
            }
            s.append('"').append(values.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return s.append('}').toString();
    }
}
