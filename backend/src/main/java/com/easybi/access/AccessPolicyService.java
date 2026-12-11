package com.easybi.access;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.Role;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Row and column policies on source tables (IAM-07, IAM-08). Columns are checked against the catalog when a
 * policy is saved, so a policy can only name a column that exists.
 */
@Service
public class AccessPolicyService {

    public enum ColumnAction { HIDE, MASK_FULL, MASK_LAST4 }

    public record RowPolicy(long id, long tableId, String schema, String table, String column, long attributeId,
                            String attributeName, Set<Role> exemptRoles, boolean enabled, String description,
                            String createdBy, OffsetDateTime updatedAt) {
    }

    public record ColumnPolicy(long id, long tableId, String schema, String table, String column, ColumnAction action,
                               Set<Role> exemptRoles, boolean enabled, String description, String createdBy,
                               OffsetDateTime updatedAt) {
    }

    public record RowPolicyRequest(Long tableId, String column, Long attributeId, Set<Role> exemptRoles,
                                   Boolean enabled, String description) {
    }

    public record ColumnPolicyRequest(Long tableId, String column, ColumnAction action, Set<Role> exemptRoles,
                                      Boolean enabled, String description) {
    }

    private final JdbcClient jdbc;
    private final AccessAttributeService attributes;
    private final AuditService audit;

    public AccessPolicyService(JdbcClient jdbc, AccessAttributeService attributes, AuditService audit) {
        this.jdbc = jdbc;
        this.attributes = attributes;
        this.audit = audit;
    }

    // ---- row policies -----------------------------------------------------------------------------------------

    public List<RowPolicy> rowPolicies(Long tableId) {
        return jdbc.sql(ROW_SELECT + " where (cast(:tableId as bigint) is null or t.id = :tableId)"
                        + " order by s.name, t.name, p.column_name")
                .param("tableId", tableId).query((rs, i) -> mapRow(rs)).list();
    }

    /** Enabled row policies of one table, for query planning. */
    List<RowPolicy> enabledRowPolicies(String tableCanonicalId) {
        return jdbc.sql(ROW_SELECT + " where t.canonical_id = :canonical and p.enabled order by p.id")
                .param("canonical", tableCanonicalId).query((rs, i) -> mapRow(rs)).list();
    }

    public long createRowPolicy(String actor, RowPolicyRequest request) {
        String canonicalId = requireColumn(request.tableId(), request.column());
        if (request.attributeId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the user attribute that decides access");
        }
        String attributeName = attributes.get(request.attributeId()).name();
        try {
            long id = jdbc.sql("""
                            insert into row_policy (table_canonical_id, column_name, attribute_id, exempt_roles,
                                                    enabled, description, created_by)
                            values (?, ?, ?, cast(? as text[]), ?, ?, ?) returning id""")
                    .params(canonicalId, request.column(), request.attributeId(), rolesLiteral(request.exemptRoles()),
                            request.enabled() == null || request.enabled(), request.description(), actor)
                    .query(Long.class).single();
            audit.record(actor, "ROW_POLICY_CREATED", "ROW_POLICY", id, Map.of("table", canonicalId,
                    "column", request.column(), "attribute", attributeName, "exemptRoles", roles(request.exemptRoles())));
            return id;
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "That column is already restricted by that attribute");
        }
    }

    public void updateRowPolicy(String actor, long id, RowPolicyRequest request) {
        RowPolicy current = rowPolicy(id);
        requireEnabledFlag(request.enabled());
        int updated = jdbc.sql("""
                        update row_policy set exempt_roles = cast(? as text[]), enabled = ?, description = ?,
                               updated_at = now()
                        where id = ?""")
                .params(rolesLiteral(request.exemptRoles()), request.enabled() == null || request.enabled(),
                        request.description(), id)
                .update();
        if (updated == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Row policy not found");
        }
        audit.record(actor, "ROW_POLICY_CHANGED", "ROW_POLICY", id, Map.of(
                "table", current.schema() + "." + current.table(), "column", current.column(),
                "enabled", request.enabled() == null || request.enabled(), "exemptRoles", roles(request.exemptRoles())));
    }

    /** Switches a row policy on or off and changes nothing else. */
    public void setRowPolicyEnabled(String actor, long id, Boolean enabled) {
        requireEnabledFlag(enabled);
        RowPolicy current = rowPolicy(id);
        jdbc.sql("update row_policy set enabled = ?, updated_at = now() where id = ?").params(enabled, id).update();
        audit.record(actor, "ROW_POLICY_CHANGED", "ROW_POLICY", id, Map.of(
                "table", current.schema() + "." + current.table(), "column", current.column(), "enabled", enabled));
    }

    public void deleteRowPolicy(String actor, long id) {
        RowPolicy current = rowPolicy(id);
        jdbc.sql("delete from row_policy where id = ?").param(id).update();
        audit.record(actor, "ROW_POLICY_DELETED", "ROW_POLICY", id,
                Map.of("table", current.schema() + "." + current.table(), "column", current.column()));
    }

    private RowPolicy rowPolicy(long id) {
        return jdbc.sql(ROW_SELECT + " where p.id = ?").param(id).query((rs, i) -> mapRow(rs)).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Row policy not found"));
    }

    // ---- column policies --------------------------------------------------------------------------------------

    public List<ColumnPolicy> columnPolicies(Long tableId) {
        return jdbc.sql(COLUMN_SELECT + " where (cast(:tableId as bigint) is null or t.id = :tableId)"
                        + " order by s.name, t.name, p.column_name")
                .param("tableId", tableId).query((rs, i) -> mapColumn(rs)).list();
    }

    List<ColumnPolicy> enabledColumnPolicies(String tableCanonicalId) {
        return jdbc.sql(COLUMN_SELECT + " where t.canonical_id = :canonical and p.enabled")
                .param("canonical", tableCanonicalId).query((rs, i) -> mapColumn(rs)).list();
    }

    public long createColumnPolicy(String actor, ColumnPolicyRequest request) {
        String canonicalId = requireColumn(request.tableId(), request.column());
        if (request.action() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose whether to hide or mask the column");
        }
        try {
            long id = jdbc.sql("""
                            insert into column_policy (table_canonical_id, column_name, action, exempt_roles, enabled,
                                                       description, created_by)
                            values (?, ?, ?, cast(? as text[]), ?, ?, ?) returning id""")
                    .params(canonicalId, request.column(), request.action().name(),
                            rolesLiteral(request.exemptRoles()), request.enabled() == null || request.enabled(),
                            request.description(), actor)
                    .query(Long.class).single();
            audit.record(actor, "COLUMN_POLICY_CREATED", "COLUMN_POLICY", id, Map.of("table", canonicalId,
                    "column", request.column(), "action", request.action().name(),
                    "exemptRoles", roles(request.exemptRoles())));
            return id;
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "That column already has a column policy");
        }
    }

    public void updateColumnPolicy(String actor, long id, ColumnPolicyRequest request) {
        ColumnPolicy current = columnPolicy(id);
        requireEnabledFlag(request.enabled());
        ColumnAction action = request.action() == null ? current.action() : request.action();
        jdbc.sql("""
                        update column_policy set action = ?, exempt_roles = cast(? as text[]), enabled = ?,
                               description = ?, updated_at = now()
                        where id = ?""")
                .params(action.name(), rolesLiteral(request.exemptRoles()),
                        request.enabled(), request.description(), id)
                .update();
        audit.record(actor, "COLUMN_POLICY_CHANGED", "COLUMN_POLICY", id, Map.of(
                "table", current.schema() + "." + current.table(), "column", current.column(), "action", action.name(),
                "enabled", request.enabled() == null || request.enabled(), "exemptRoles", roles(request.exemptRoles())));
    }

    /** Switches a column policy on or off and changes nothing else. */
    public void setColumnPolicyEnabled(String actor, long id, Boolean enabled) {
        requireEnabledFlag(enabled);
        ColumnPolicy current = columnPolicy(id);
        jdbc.sql("update column_policy set enabled = ?, updated_at = now() where id = ?").params(enabled, id)
                .update();
        audit.record(actor, "COLUMN_POLICY_CHANGED", "COLUMN_POLICY", id, Map.of(
                "table", current.schema() + "." + current.table(), "column", current.column(),
                "action", current.action().name(), "enabled", enabled));
    }

    public void deleteColumnPolicy(String actor, long id) {
        ColumnPolicy current = columnPolicy(id);
        jdbc.sql("delete from column_policy where id = ?").param(id).update();
        audit.record(actor, "COLUMN_POLICY_DELETED", "COLUMN_POLICY", id,
                Map.of("table", current.schema() + "." + current.table(), "column", current.column()));
    }

    private ColumnPolicy columnPolicy(long id) {
        return jdbc.sql(COLUMN_SELECT + " where p.id = ?").param(id).query((rs, i) -> mapColumn(rs)).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Column policy not found"));
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    /** A full update (PUT) or a toggle must say whether the policy is enabled; a missing value is not "true". */
    private static void requireEnabledFlag(Boolean enabled) {
        if (enabled == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Say whether the policy is enabled (enabled: true or false)");
        }
    }

    /** Returns the table's canonical id after checking the table is active and has the column. */
    private String requireColumn(Long tableId, String column) {
        if (tableId == null || column == null || column.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a table and a column");
        }
        String canonicalId = jdbc.sql("select canonical_id from bi_table where id = ? and status = 'ACTIVE'")
                .param(tableId).query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
        boolean exists = jdbc.sql("select exists (select 1 from bi_column where table_id = ? and name = ?)")
                .params(tableId, column).query(Boolean.class).single();
        if (!exists) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The table has no column named '" + column + "'");
        }
        return canonicalId;
    }

    private static Set<Role> roles(Set<Role> roles) {
        return roles == null ? Set.of() : roles;
    }

    /** Roles as a Postgres text[] literal; enum names only, so nothing needs escaping. */
    private static String rolesLiteral(Set<Role> roles) {
        return roles(roles).stream().map(Role::name).sorted().collect(Collectors.joining(",", "{", "}"));
    }

    private static Set<Role> readRoles(ResultSet rs) throws SQLException {
        Array array = rs.getArray("exempt_roles");
        EnumSet<Role> roles = EnumSet.noneOf(Role.class);
        if (array != null) {
            Arrays.stream((String[]) array.getArray()).map(Role::valueOf).forEach(roles::add);
        }
        return roles;
    }

    private static final String ROW_SELECT = """
            select p.id, t.id as table_id, s.name as schema_name, t.name as table_name, p.column_name,
                   p.attribute_id, a.name as attribute_name, p.exempt_roles, p.enabled, p.description, p.created_by,
                   p.updated_at
            from row_policy p
            join bi_table t on t.canonical_id = p.table_canonical_id
            join bi_schema s on s.id = t.schema_id
            join security_attribute a on a.id = p.attribute_id""";

    private static final String COLUMN_SELECT = """
            select p.id, t.id as table_id, s.name as schema_name, t.name as table_name, p.column_name, p.action,
                   p.exempt_roles, p.enabled, p.description, p.created_by, p.updated_at
            from column_policy p
            join bi_table t on t.canonical_id = p.table_canonical_id
            join bi_schema s on s.id = t.schema_id""";

    private static RowPolicy mapRow(ResultSet rs) throws SQLException {
        return new RowPolicy(rs.getLong("id"), rs.getLong("table_id"), rs.getString("schema_name"),
                rs.getString("table_name"), rs.getString("column_name"), rs.getLong("attribute_id"),
                rs.getString("attribute_name"), readRoles(rs), rs.getBoolean("enabled"), rs.getString("description"),
                rs.getString("created_by"), rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static ColumnPolicy mapColumn(ResultSet rs) throws SQLException {
        return new ColumnPolicy(rs.getLong("id"), rs.getLong("table_id"), rs.getString("schema_name"),
                rs.getString("table_name"), rs.getString("column_name"),
                ColumnAction.valueOf(rs.getString("action")), readRoles(rs), rs.getBoolean("enabled"),
                rs.getString("description"), rs.getString("created_by"),
                rs.getObject("updated_at", OffsetDateTime.class));
    }
}
