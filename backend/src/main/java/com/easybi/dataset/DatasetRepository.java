package com.easybi.dataset;

import com.easybi.dataset.DatasetApi.DatasetSummary;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Hierarchy;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.dataset.DatasetModel.Relationship;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Storage of datasets. A save replaces the dataset's tables and fields as a whole. */
@Repository
public class DatasetRepository {

    private static final TypeReference<List<RangeCondition>> RANGES = new TypeReference<>() { };
    private static final TypeReference<List<Hierarchy>> HIERARCHIES = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public DatasetRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long insert(long workspaceId, String name, String description, Resolved resolved, long userId) {
        long id = jdbc.sql("""
                        insert into bi_dataset (workspace_id, name, description, base_table_id, created_by, updated_by,
                                                hierarchies)
                        values (?, ?, ?, ?, ?, ?, cast(? as jsonb)) returning id""")
                .params(workspaceId, name, description, resolved.tables().getFirst().tableId(), userId, userId,
                        json.writeValueAsString(resolved.hierarchies()))
                .query(Long.class).single();
        writeParts(id, resolved);
        return id;
    }

    public void replace(long id, String name, String description, Resolved resolved, long userId) {
        jdbc.sql("""
                        update bi_dataset set name = ?, description = ?, base_table_id = ?, updated_by = ?,
                               updated_at = now(), revision = revision + 1, hierarchies = cast(? as jsonb)
                        where id = ?""")
                .params(name, description, resolved.tables().getFirst().tableId(), userId,
                        json.writeValueAsString(resolved.hierarchies()), id).update();
        jdbc.sql("delete from bi_dataset_calculated_field where dataset_id = ?").param(id).update();
        jdbc.sql("delete from bi_dataset_field where dataset_id = ?").param(id).update();
        jdbc.sql("delete from bi_dataset_table where dataset_id = ?").param(id).update();
        writeParts(id, resolved);
    }

    private void writeParts(long id, Resolved resolved) {
        int ordinal = 0;
        for (DatasetTable t : resolved.tables()) {
            jdbc.sql("""
                            insert into bi_dataset_table (dataset_id, alias, table_id, ordinal, parent_alias, join_type,
                                                          cardinality, relationship, constraint_name, parent_columns,
                                                          child_columns, range_conditions)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))""")
                    .params(id, t.alias(), t.tableId(), ordinal++, t.parentAlias(), name(t.joinType()),
                            name(t.cardinality()), name(t.relationship()), t.constraintName(),
                            t.base() ? null : t.joinColumns().stream().map(JoinColumn::parentColumn)
                                    .toArray(String[]::new),
                            t.base() ? null : t.joinColumns().stream().map(JoinColumn::childColumn)
                                    .toArray(String[]::new),
                            json.writeValueAsString(t.rangeConditions()))
                    .update();
        }
        ordinal = 0;
        for (DatasetField f : resolved.fields()) {
            jdbc.sql("""
                            insert into bi_dataset_field (dataset_id, name, table_alias, column_name, ordinal, label,
                                                          description, role, aggregation, format)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(id, f.name(), f.tableAlias(), f.column(), ordinal++, f.label(), f.description(),
                            f.role().name(), f.aggregation().name(), f.format().name())
                    .update();
        }
        ordinal = 0;
        for (CalculatedField f : resolved.calculatedFields()) {
            jdbc.sql("""
                            insert into bi_dataset_calculated_field (dataset_id, name, ordinal, label, description,
                                                                     expression, role, aggregation, format)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(id, f.name(), ordinal++, f.label(), f.description(), f.expression(), f.role().name(),
                            f.aggregation().name(), f.format().name())
                    .update();
        }
    }

    private List<CalculatedField> calculatedFields(long id) {
        return jdbc.sql("""
                        select name, label, description, expression, role, aggregation, format
                        from bi_dataset_calculated_field where dataset_id = ? order by ordinal""")
                .param(id)
                .query((rs, i) -> new CalculatedField(rs.getString("name"), rs.getString("label"),
                        rs.getString("description"), rs.getString("expression"),
                        FieldRole.valueOf(rs.getString("role")), Aggregation.valueOf(rs.getString("aggregation")),
                        FieldFormat.valueOf(rs.getString("format"))))
                .list();
    }

    public Optional<Dataset> load(long id) {
        Optional<Header> header = jdbc.sql("""
                        select d.id, d.workspace_id, d.name, d.description, d.status, d.revision, cu.username as created_by,
                               d.created_at, uu.username as updated_by, d.updated_at, pu.username as published_by,
                               d.published_at, d.hierarchies::text as hierarchies
                        from bi_dataset d
                        join app_user cu on cu.id = d.created_by
                        join app_user uu on uu.id = d.updated_by
                        left join app_user pu on pu.id = d.published_by
                        where d.id = ?""")
                .param(id)
                .query((rs, i) -> new Header(rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("name"),
                        rs.getString("description"), Status.valueOf(rs.getString("status")), rs.getInt("revision"),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getString("published_by"), rs.getObject("published_at", OffsetDateTime.class),
                        json.readValue(rs.getString("hierarchies"), HIERARCHIES)))
                .optional();
        return header.map(h -> new Dataset(h.id(), h.workspaceId(), h.name(), h.description(), h.status(),
                h.revision(), tables(id), fields(id), h.createdBy(), h.createdAt(), h.updatedBy(), h.updatedAt(),
                h.publishedBy(), h.publishedAt(), calculatedFields(id), h.hierarchies()));
    }

    private List<DatasetTable> tables(long id) {
        return jdbc.sql("""
                        select dt.alias, dt.table_id, s.name as schema_name, t.name as table_name, t.status,
                               dt.parent_alias, dt.join_type, dt.cardinality, dt.relationship, dt.constraint_name,
                               dt.parent_columns, dt.child_columns, dt.range_conditions
                        from bi_dataset_table dt
                        join bi_table t on t.id = dt.table_id
                        join bi_schema s on s.id = t.schema_id
                        where dt.dataset_id = ? order by dt.ordinal""")
                .param(id)
                .query((rs, i) -> {
                    List<String> parent = CatalogLookup.textArray(rs, "parent_columns");
                    List<String> child = CatalogLookup.textArray(rs, "child_columns");
                    List<JoinColumn> columns = new ArrayList<>();
                    for (int c = 0; c < parent.size(); c++) {
                        columns.add(new JoinColumn(parent.get(c), child.get(c)));
                    }
                    return new DatasetTable(rs.getString("alias"), rs.getLong("table_id"), rs.getString("schema_name"),
                            rs.getString("table_name"), "ACTIVE".equals(rs.getString("status")),
                            rs.getString("parent_alias"), enumOrNull(rs, "join_type", JoinType::valueOf),
                            enumOrNull(rs, "cardinality", Cardinality::valueOf),
                            enumOrNull(rs, "relationship", Relationship::valueOf), rs.getString("constraint_name"),
                            columns, json.readValue(rs.getString("range_conditions"), RANGES));
                })
                .list();
    }

    private List<DatasetField> fields(long id) {
        return jdbc.sql("""
                        select f.name, f.table_alias, f.column_name, f.label, f.description, f.role, f.aggregation,
                               f.format, c.data_type
                        from bi_dataset_field f
                        join bi_dataset_table dt on dt.dataset_id = f.dataset_id and dt.alias = f.table_alias
                        left join bi_column c on c.table_id = dt.table_id and c.name = f.column_name
                        where f.dataset_id = ? order by f.ordinal""")
                .param(id)
                .query((rs, i) -> new DatasetField(rs.getString("name"), rs.getString("table_alias"),
                        rs.getString("column_name"), rs.getString("label"), rs.getString("description"),
                        FieldRole.valueOf(rs.getString("role")), Aggregation.valueOf(rs.getString("aggregation")),
                        FieldFormat.valueOf(rs.getString("format")), rs.getString("data_type")))
                .list();
    }

    /**
     * Datasets the user can see: every one in workspaces where they contribute or administer, published ones where
     * they only view. {@code query} searches names, descriptions and field names and labels (DS-02).
     */
    public List<DatasetSummary> list(AppUser user, Long workspaceId, String query) {
        String like = query == null || query.isBlank() ? null
                : "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                        select d.id, d.key, d.workspace_id, w.name as workspace_name, d.name, d.description,
                               d.status,
                               d.base_table_id, s.name || '.' || t.name as base_table,
                               (select count(*) from bi_dataset_table x where x.dataset_id = d.id) as table_count,
                               (select count(*) from bi_dataset_field x where x.dataset_id = d.id) as field_count,
                               cu.username as created_by, d.created_at, uu.username as updated_by, d.updated_at
                        from bi_dataset d
                        join workspace w on w.id = d.workspace_id and w.archived_at is null
                        join bi_table t on t.id = d.base_table_id
                        join bi_schema s on s.id = t.schema_id
                        join app_user cu on cu.id = d.created_by
                        join app_user uu on uu.id = d.updated_by
                        left join workspace_member me on me.workspace_id = d.workspace_id and me.user_id = :userId
                        where (:admin or me.role is not null)
                          and (:admin or me.role in ('ADMIN', 'CONTRIBUTOR') or d.status = 'PUBLISHED')
                          and (cast(:workspaceId as bigint) is null or d.workspace_id = :workspaceId)
                          and (cast(:like as text) is null or d.name ilike :like or d.description ilike :like
                               or exists (select 1 from bi_dataset_field f where f.dataset_id = d.id
                                          and (f.name ilike :like or f.label ilike :like)))
                        order by lower(d.name), d.id""")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("workspaceId", workspaceId).param("like", like)
                .query((rs, i) -> new DatasetSummary(rs.getLong("id"), rs.getLong("workspace_id"),
                        rs.getString("workspace_name"), rs.getString("name"), rs.getString("description"),
                        Status.valueOf(rs.getString("status")), rs.getLong("base_table_id"),
                        rs.getString("base_table"), rs.getInt("table_count"), rs.getInt("field_count"),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getString("key")))
                .list();
    }

    /** The stable key of a dataset (null when it does not exist). */
    public String key(long id) {
        return jdbc.sql("select key from bi_dataset where id = ?").param(id).query(String.class).optional()
                .orElse(null);
    }

    public void setStatus(long id, Status status, long userId) {
        if (status == Status.PUBLISHED) {
            jdbc.sql("""
                            update bi_dataset set status = 'PUBLISHED', published_by = ?, published_at = now()
                            where id = ?""")
                    .params(userId, id).update();
        } else {
            jdbc.sql("update bi_dataset set status = 'DRAFT', published_by = null, published_at = null where id = ?")
                    .param(id).update();
        }
    }

    /** Whether a published report version is built on the dataset. */
    public boolean backsPublishedReport(long id) {
        return jdbc.sql("""
                        select exists (select 1 from bi_report r
                                       join bi_report_version v on v.id = r.published_version_id
                                       where v.dataset_id = ?)""")
                .param(id).query(Boolean.class).single();
    }

    public long reportUsage(long id) {
        return jdbc.sql("select count(distinct report_id) from bi_report_version where dataset_id = ?")
                .param(id).query(Long.class).single();
    }

    public void delete(long id) {
        jdbc.sql("delete from bi_dataset where id = ?").param(id).update();
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static <E> E enumOrNull(ResultSet rs, String column, Function<String, E> parse) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : parse.apply(value);
    }

    private record Header(long id, long workspaceId, String name, String description, Status status, int revision,
                          String createdBy, OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt,
                          String publishedBy, OffsetDateTime publishedAt, List<Hierarchy> hierarchies) {
    }
}
