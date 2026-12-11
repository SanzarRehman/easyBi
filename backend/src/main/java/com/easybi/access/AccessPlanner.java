package com.easybi.access;

import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.access.AccessPolicyService.ColumnPolicy;
import com.easybi.access.AccessPolicyService.RowPolicy;
import com.easybi.common.ApiException;
import com.easybi.connection.SourceRegistry;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Works out what one user may see of one source table: which rows (row policies against the user's attribute
 * values) and which columns, plain, masked or hidden (column policies). Every data query EasyBi runs goes through
 * a plan from here, so the rules hold whatever asks for the data: preview, report, dashboard, export or AI.
 *
 * <p>Deny by default inside a policy: a user with no value for a required attribute sees no rows.
 */
@Service
public class AccessPlanner {

    public enum UnrestrictedTables { ALLOW, DENY }

    public record PlannedColumn(String name, String dataType, ColumnAction action) {
        public boolean masked() {
            return action == ColumnAction.MASK_FULL || action == ColumnAction.MASK_LAST4;
        }
    }

    /** One row restriction: the column's value must be one of {@code values}. Empty values mean no rows. */
    public record RowFilter(String column, String attribute, List<String> values) {
        public RowFilter {
            values = List.copyOf(values);
        }
    }

    /**
     * {@code sourceSql} is the SELECT of a custom SQL table (object type VIRTUAL), which queries read as a derived
     * table instead of {@code schema.table}; null for every other table.
     */
    public record TableAccessPlan(long tableId, String schema, String table, List<PlannedColumn> columns,
                                  List<String> hiddenColumns, List<RowFilter> rowFilters, boolean noRows,
                                  String noRowsReason, String sourceSql) {

        public TableAccessPlan(long tableId, String schema, String table, List<PlannedColumn> columns,
                               List<String> hiddenColumns, List<RowFilter> rowFilters, boolean noRows,
                               String noRowsReason) {
            this(tableId, schema, table, columns, hiddenColumns, rowFilters, noRows, noRowsReason, null);
        }

        public boolean virtual() {
            return sourceSql != null;
        }
    }

    private final JdbcClient jdbc;
    private final AccessPolicyService policies;
    private final AccessAttributeService attributes;
    private final UnrestrictedTables unrestrictedTables;
    private final SourceRegistry sources;

    public AccessPlanner(JdbcClient jdbc, AccessPolicyService policies, AccessAttributeService attributes,
                         @Value("${easybi.access.tables-without-row-policy:ALLOW}") UnrestrictedTables unrestricted,
                         SourceRegistry sources) {
        this.jdbc = jdbc;
        this.sources = sources;
        this.policies = policies;
        this.attributes = attributes;
        this.unrestrictedTables = unrestricted;
    }

    public TableAccessPlan plan(AppUser user, long tableId) {
        TableRef table = jdbc.sql("""
                        select t.canonical_id, s.source_id, s.name as schema_name, t.name, t.object_type, v.run_sql
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        left join bi_virtual_table v on v.catalog_table_id = t.id
                        where t.id = ? and t.status = 'ACTIVE'""")
                .param(tableId)
                .query((rs, i) -> new TableRef(rs.getString("canonical_id"), rs.getString("source_id"),
                        rs.getString("schema_name"),
                        rs.getString("name"), rs.getString("object_type"), rs.getString("run_sql")))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
        if ("VIRTUAL".equals(table.objectType()) && table.sql() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "The custom SQL table " + table.schema() + "."
                    + table.name() + " no longer exists. Update the dataset.");
        }
        if (table.sql() != null) {
            sources.requireCustomSqlAllowed(table.sourceId());
        }

        // A copy of a live table (import mode) also carries the source table's policies, so copying never widens
        // access: its columns are matched by their source names, and the stricter column action wins.
        Inherited inherited = inherited(table.canonicalId());
        Map<String, ColumnAction> columnActions = new HashMap<>();
        for (ColumnPolicy policy : policies.enabledColumnPolicies(table.canonicalId())) {
            if (!exempt(user, policy.exemptRoles())) {
                columnActions.merge(policy.column(), policy.action(), AccessPlanner::stricter);
            }
        }
        if (inherited != null) {
            for (ColumnPolicy policy : policies.enabledColumnPolicies(inherited.sourceCanonicalId())) {
                String column = inherited.columns().get(policy.column());
                if (column != null && !exempt(user, policy.exemptRoles())) {
                    columnActions.merge(column, policy.action(), AccessPlanner::stricter);
                }
            }
        }
        List<PlannedColumn> columns = new ArrayList<>();
        List<String> hidden = new ArrayList<>();
        jdbc.sql("""
                        select c.name, c.data_type from bi_column c join bi_table t on t.id = c.table_id
                        where t.id = ? order by c.ordinal""")
                .param(tableId)
                .query(rs -> {
                    String name = rs.getString("name");
                    ColumnAction action = columnActions.get(name);
                    if (action == ColumnAction.HIDE) {
                        hidden.add(name);
                    } else {
                        columns.add(new PlannedColumn(name, rs.getString("data_type"), action));
                    }
                });

        List<RowPolicy> rowPolicies = policies.enabledRowPolicies(table.canonicalId());
        List<RowPolicy> sourceRowPolicies = inherited == null ? List.of()
                : policies.enabledRowPolicies(inherited.sourceCanonicalId());
        List<RowFilter> filters = new ArrayList<>();
        Map<Long, List<String>> values = rowPolicies.isEmpty() && sourceRowPolicies.isEmpty() ? Map.of()
                : attributes.valuesFor(user.id());
        for (RowPolicy policy : rowPolicies) {
            if (!exempt(user, policy.exemptRoles())) {
                filters.add(new RowFilter(policy.column(), policy.attributeName(),
                        values.getOrDefault(policy.attributeId(), List.of())));
            }
        }
        String missingColumn = null;
        for (RowPolicy policy : sourceRowPolicies) {
            if (exempt(user, policy.exemptRoles())) {
                continue;
            }
            String column = inherited.columns().get(policy.column());
            if (column == null) {
                missingColumn = policy.column();
            } else {
                filters.add(new RowFilter(column, policy.attributeName(),
                        values.getOrDefault(policy.attributeId(), List.of())));
            }
        }

        boolean noRows = false;
        String reason = null;
        if (rowPolicies.isEmpty() && sourceRowPolicies.isEmpty() && unrestrictedTables == UnrestrictedTables.DENY) {
            noRows = true;
            reason = "This table has no row policy, and tables without one are closed by configuration";
        } else if (missingColumn != null) {
            noRows = true;
            reason = "The source table's row policy needs column '" + missingColumn + "', which this copy does "
                    + "not have; copy the table again";
        } else {
            for (RowFilter filter : filters) {
                if (filter.values().isEmpty()) {
                    noRows = true;
                    reason = "You have no '" + filter.attribute() + "' value, which this table requires";
                    break;
                }
            }
        }
        return new TableAccessPlan(tableId, table.schema(), table.name(), List.copyOf(columns), List.copyOf(hidden),
                List.copyOf(filters), noRows, reason, table.sql());
    }

    private static boolean exempt(AppUser user, Set<Role> exemptRoles) {
        return exemptRoles.stream().anyMatch(user::hasRole);
    }

    /** HIDE beats MASK_FULL beats MASK_LAST4. */
    public static ColumnAction stricter(ColumnAction a, ColumnAction b) {
        return a.ordinal() <= b.ordinal() ? a : b;
    }

    /** The source of a copied table: its canonical id and source column name to copy column name; else null. */
    private Inherited inherited(String canonicalId) {
        Map<String, String> columns = new HashMap<>();
        String[] source = {null};
        jdbc.sql("""
                        select ct.source_canonical_id, e ->> 'sourceName' as source_name, e ->> 'name' as name
                        from data_copy_table ct join data_import_table it on it.id = ct.import_table_id
                        cross join lateral jsonb_array_elements(it.columns) e
                        where ct.target_canonical_id = ?""")
                .param(canonicalId)
                .query(rs -> {
                    source[0] = rs.getString("source_canonical_id");
                    columns.put(rs.getString("source_name"), rs.getString("name"));
                });
        return source[0] == null ? null : new Inherited(source[0], columns);
    }

    private record Inherited(String sourceCanonicalId, Map<String, String> columns) {
    }

    private record TableRef(String canonicalId, String sourceId, String schema, String name, String objectType,
                            String sql) {
    }
}
