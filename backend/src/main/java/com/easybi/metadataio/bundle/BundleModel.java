package com.easybi.metadataio.bundle;

import com.easybi.access.AccessAttributeService.SourceType;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.dashboard.DashboardApi.TileType;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Hierarchy;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.identity.Role;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.workspace.WorkspaceService.MemberRole;
import com.easybi.workspace.WorkspaceService.SpaceColor;
import com.easybi.workspace.WorkspaceService.SpaceIcon;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

/**
 * The environment bundle: a versioned JSON document that moves EasyBI's configuration between environments.
 * Everything refers to everything else by stable key (workspaces, datasets, reports, dashboards, glossary domains
 * and terms), by name (access attributes, users) or by connection key, schema and table (catalog objects). It never
 * holds secrets, connection settings, numeric ids or data.
 */
public final class BundleModel {

    public static final String FORMAT = "easybi-bundle";
    public static final int VERSION = 1;

    private BundleModel() {
    }

    /** What a bundle can hold; an export may leave sections out. */
    public enum Section { GLOSSARY, VIRTUAL_TABLES, WORKSPACES, DATASETS, REPORTS, DASHBOARDS, ACCESS }

    public record Bundle(String format, Integer version, OffsetDateTime exportedAt, String exportedBy,
                         List<Section> sections, List<ConnectionRef> connections, Glossary glossary,
                         List<Workspace> workspaces, List<Dataset> datasets, List<Report> reports,
                         List<Dashboard> dashboards, Access access, List<VirtualTable> virtualTables) {
    }

    /**
     * A custom SQL table: its SELECT runs on the connection with that key in the target. Datasets and policies
     * refer to it as schema {@code easybi_virtual}, table {@code name}. Only the SQL travels, never credentials.
     */
    public record VirtualTable(String connection, String name, String description, String sql) {
    }

    /** A connection the bundle's objects use. It must already exist in the target, with the same key. */
    public record ConnectionRef(String key, String name, String type) {
    }

    // ---- glossary -----------------------------------------------------------------------------------------------

    public record Glossary(List<Domain> domains, List<Term> terms, List<Mapping> mappings) {
    }

    public record Domain(String key, String name, String description, String parentKey, String owner) {
    }

    /** {@code status} is for information; an import never sets it (see asApproved). */
    public record Term(String key, String name, String definition, String domainKey, String owner, Boolean certified,
                       List<String> synonyms, String status) {
    }

    /** Catalog targets by connection, schema, table (and column); datasets by key (and field). */
    public record Mapping(String termKey, String targetType, String connection, String schema, String table,
                          String column, String dataset, String field) {
    }

    // ---- workspaces and content ---------------------------------------------------------------------------------

    /** {@code members} is only exported (and imported) when asked for. */
    public record Workspace(String key, String name, String description, SpaceColor color, SpaceIcon icon,
                            List<Member> members) {
    }

    public record Member(String username, MemberRole role) {
    }

    /**
     * {@code calculatedFields} and {@code hierarchies}: absent keeps a dataset's current ones on import; an empty list
     * removes them.
     */
    public record Dataset(String key, String workspace, String name, String description, Status status,
                          List<DatasetTable> tables, List<Field> fields, List<CalculatedField> calculatedFields,
                          List<Hierarchy> hierarchies) {
        public Dataset(String key, String workspace, String name, String description, Status status,
                       List<DatasetTable> tables, List<Field> fields, List<CalculatedField> calculatedFields) {
            this(key, workspace, name, description, status, tables, fields, calculatedFields, null);
        }
    }

    /**
     * The first table is the base table; joined tables name their parent by alias. {@code rangeConditions} is absent
     * (null) for joins on key equality only.
     */
    public record DatasetTable(String alias, String connection, String schema, String table, String parentAlias,
                               JoinType joinType, Cardinality cardinality, List<JoinColumn> joinColumns,
                               List<RangeCondition> rangeConditions) {
        public DatasetTable(String alias, String connection, String schema, String table, String parentAlias,
                            JoinType joinType, Cardinality cardinality, List<JoinColumn> joinColumns) {
            this(alias, connection, schema, table, parentAlias, joinType, cardinality, joinColumns, null);
        }
    }

    public record Field(String name, String tableAlias, String column, String label, String description,
                        FieldRole role, Aggregation aggregation, FieldFormat format) {
    }

    /** A formula over the dataset's fields ({@code [name]}), in EasyBI's expression language: never SQL. */
    public record CalculatedField(String name, String label, String description, String expression, FieldRole role,
                                  Aggregation aggregation, FieldFormat format) {
    }

    /** The report's latest version. {@code query} has no datasetId: {@code dataset} is the dataset's key. */
    public record Report(String key, String workspace, String name, String description, String dataset,
                         VisualSpec visual, QueryDefinition query, Boolean published) {
    }

    /**
     * {@code pages} hold the tiles; bundles written before dashboards had pages carry {@code tiles} instead, read as
     * one page.
     */
    public record Dashboard(String key, String workspace, String name, String description, List<Tile> tiles,
                            List<Filter> filters, Boolean published, List<Page> pages) {
        public Dashboard(String key, String workspace, String name, String description, List<Tile> tiles,
                         List<Filter> filters, Boolean published) {
            this(key, workspace, name, description, tiles, filters, published, null);
        }
    }

    /** A dashboard page (tab) and its tiles. */
    public record Page(String id, String name, List<Tile> tiles) {
    }

    /** A grid tile; REPORT tiles name their report by key. */
    public record Tile(String id, TileType type, String report, Integer x, Integer y, Integer w, Integer h,
                       String titleOverride, String markdown) {
    }

    /** A dashboard filter; {@code appliesTo} lists dataset keys. */
    public record Filter(String id, String label, String field, Operator operator, List<Object> values,
                         List<String> appliesTo) {
    }

    // ---- access ---------------------------------------------------------------------------------------------------

    public record Access(List<Attribute> attributes, List<RowPolicy> rowPolicies,
                         List<ColumnPolicy> columnPolicies) {
    }

    /** Matched by name. Users' attribute values are not part of a bundle. */
    public record Attribute(String name, String description, SourceType sourceType, String claimPath,
                            String valuePrefix) {
    }

    /** Matched by table, column and attribute. */
    public record RowPolicy(String connection, String schema, String table, String column, String attribute,
                            Set<Role> exemptRoles, Boolean enabled, String description) {
    }

    /** Matched by table and column. */
    public record ColumnPolicy(String connection, String schema, String table, String column, ColumnAction action,
                               Set<Role> exemptRoles, Boolean enabled, String description) {
    }
}
