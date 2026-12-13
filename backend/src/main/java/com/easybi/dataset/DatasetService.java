package com.easybi.dataset;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.CalculatedFieldView;
import com.easybi.dataset.DatasetApi.CalculationKind;
import com.easybi.dataset.DatasetApi.DatasetDetail;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.DatasetSummary;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.dataset.DatasetApi.FieldView;
import com.easybi.dataset.DatasetApi.TableView;
import com.easybi.dataset.DatasetApi.UnverifiedJoin;
import com.easybi.dataset.DatasetApi.Validation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.graph.guard.JoinGuard;
import com.easybi.graph.guard.UnverifiedJoinsException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.query.QueryCompiler;
import com.easybi.query.QueryCompiler.FormulaInfo;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Datasets in workspaces: who may see, build, publish and delete them, and what each field means for the caller
 * under their column policies.
 */
@Service
public class DatasetService {

    /** Platform roles that may read the physical catalog, and so build datasets from it. */
    static final Set<Role> BUILDER_ROLES = EnumSet.of(Role.PLATFORM_ADMIN, Role.DATA_ADMIN, Role.DATA_STEWARD,
            Role.BI_DEVELOPER, Role.ANALYST, Role.AUDITOR);

    /** A dataset the caller may read, with their role in its workspace. */
    public record Readable(Dataset dataset, MemberRole role) {
    }

    private final DatasetRepository repository;
    private final DatasetResolver resolver;
    private final WorkspaceAccess access;
    private final AccessPlanner planner;
    private final AuditService audit;
    private final JoinGuard joinGuard;

    public DatasetService(DatasetRepository repository, DatasetResolver resolver, WorkspaceAccess access,
                          AccessPlanner planner, AuditService audit, JoinGuard joinGuard) {
        this.repository = repository;
        this.resolver = resolver;
        this.access = access;
        this.planner = planner;
        this.audit = audit;
        this.joinGuard = joinGuard;
    }

    public List<DatasetSummary> list(AppUser user, Long workspaceId, String query) {
        if (query != null && query.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        return repository.list(user, workspaceId, query);
    }

    /** Loads a dataset for reading: workspace members only, and viewers only once it is published. */
    public Readable readable(AppUser user, long id) {
        Dataset dataset = repository.load(id).orElseThrow(DatasetService::notFound);
        MemberRole role = access.require(user, dataset.workspaceId(), MemberRole.VIEWER, "Dataset");
        if (!WorkspaceAccess.canEdit(role) && dataset.status() != Status.PUBLISHED) {
            throw notFound();
        }
        return new Readable(dataset, role);
    }

    /**
     * For filter dropdowns: like {@link #readable}, but viewers may also use a draft dataset that a published report
     * is built on, since they can already run that report (and their row and column policies still apply).
     */
    public Dataset readableForFilterValues(AppUser user, long id) {
        Dataset dataset = repository.load(id).orElseThrow(DatasetService::notFound);
        MemberRole role = access.require(user, dataset.workspaceId(), MemberRole.VIEWER, "Dataset");
        if (WorkspaceAccess.canEdit(role) || dataset.status() == Status.PUBLISHED
                || repository.backsPublishedReport(id)) {
            return dataset;
        }
        throw notFound();
    }

    /** Loads a dataset without a permission check, for content (a report) the caller is already allowed to run. */
    public Dataset load(long id) {
        return repository.load(id).orElseThrow(DatasetService::notFound);
    }

    public DatasetDetail detail(AppUser user, long id) {
        Readable readable = readable(user, id);
        Dataset d = readable.dataset();
        List<UnverifiedJoin> unverified = joinGuard.unverified(d.tables());
        List<String> warnings = new ArrayList<>(warnings(d));
        warnings.addAll(JoinGuard.warnings(unverified));
        return new DatasetDetail(d.id(), d.workspaceId(), d.name(), d.description(), d.status(), d.revision(),
                readable.role().name(), tableViews(d.tables()), fieldViews(user, d.tables(), d.fields()),
                warnings, d.createdBy(), d.createdAt(), d.updatedBy(), d.updatedAt(), d.publishedBy(),
                d.publishedAt(), unverified, calculatedFieldViews(user, d), repository.key(d.id()), d.hierarchies());
    }

    public Validation validate(AppUser user, DatasetRequest request) {
        requireBuilder(user);
        Resolved resolved = resolver.resolve(request);
        List<UnverifiedJoin> unverified = joinGuard.unverified(resolved.tables());
        List<String> warnings = new ArrayList<>(resolved.warnings());
        warnings.addAll(JoinGuard.warnings(unverified));
        Dataset probe = new Dataset(0, 0, request.name(), null, Status.DRAFT, 0, resolved.tables(), resolved.fields(),
                null, null, null, null, null, null, resolved.calculatedFields());
        return new Validation(tableViews(resolved.tables()), fieldViews(user, resolved.tables(), resolved.fields()),
                warnings, unverified, calculatedFieldViews(user, probe), resolved.hierarchies());
    }

    @Transactional
    public long create(AppUser user, DatasetRequest request) {
        requireBuilder(user);
        if (request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace of the dataset");
        }
        access.require(user, request.workspaceId(), MemberRole.CONTRIBUTOR, "Workspace");
        Resolved resolved = resolver.resolve(request);
        long id;
        try {
            id = repository.insert(request.workspaceId(), request.name().trim(), blankToNull(request.description()),
                    resolved, user.id());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A dataset with that name already exists in the workspace");
        }
        audit.record(user.username(), "DATASET_CREATED", "DATASET", id, Map.of("name", request.name().trim(),
                "workspaceId", request.workspaceId(), "tables", tableNames(resolved.tables()),
                "fields", resolved.fields().size(), "calculatedFields", resolved.calculatedFields().size(),
                "hierarchies", resolved.hierarchies().size()));
        return id;
    }

    @Transactional
    public void update(AppUser user, long id, DatasetRequest request) {
        requireBuilder(user);
        Dataset current = load(id);
        MemberRole role = access.require(user, current.workspaceId(), MemberRole.CONTRIBUTOR, "Dataset");
        if (current.status() == Status.PUBLISHED && role != MemberRole.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "This dataset is published; only workspace administrators can change it");
        }
        Resolved resolved = resolver.resolve(request, current.calculatedFields(), current.hierarchies());
        if (current.status() == Status.PUBLISHED) {
            requireNoNewUnverifiedJoins(current, resolved);
        }
        try {
            repository.replace(id, request.name().trim(), blankToNull(request.description()), resolved, user.id());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A dataset with that name already exists in the workspace");
        }
        audit.record(user.username(), "DATASET_CHANGED", "DATASET", id, Map.of("name", request.name().trim(),
                "revision", current.revision() + 1, "tables", tableNames(resolved.tables()),
                "fields", resolved.fields().size(), "calculatedFields", resolved.calculatedFields().size(),
                "hierarchies", resolved.hierarchies().size()));
    }

    /**
     * A published dataset stays published when it is edited, so an edit cannot add joins that no verified
     * relationship backs: that would skip the check publishing makes (KG-10). Joins that were already unverified
     * when it was published (a relationship rejected later) do not block unrelated edits.
     */
    private void requireNoNewUnverifiedJoins(Dataset current, Resolved resolved) {
        Set<String> before = joinGuard.unverified(current.tables()).stream().map(DatasetService::joinKey)
                .collect(java.util.stream.Collectors.toSet());
        List<UnverifiedJoin> added = joinGuard.unverified(resolved.tables()).stream()
                .filter(j -> !before.contains(joinKey(j))).toList();
        if (!added.isEmpty()) {
            throw new UnverifiedJoinsException(added, "This dataset is published, and the change adds "
                    + added.size() + (added.size() == 1 ? " join" : " joins") + " that no verified relationship "
                    + "backs. Unpublish it to change its joins, or ask a data steward to verify them first.");
        }
    }

    private static String joinKey(UnverifiedJoin j) {
        return j.kind() + "|" + j.parentTableId() + ":" + j.parentColumns() + ">" + j.tableId() + ":" + j.columns()
                + "|" + j.conditions();
    }

    public void setStatus(AppUser user, long id, Status status) {
        setStatus(user, id, status, false);
    }

    /**
     * Publishes or unpublishes. Publishing a dataset with joins no verified relationship backs (KG-10) needs
     * {@code acknowledgeUnverifiedJoins}; without it the answer is 409 listing them, with it each is recorded as a
     * human-defined relationship (audited).
     */
    @Transactional
    public void setStatus(AppUser user, long id, Status status, boolean acknowledgeUnverifiedJoins) {
        Dataset current = load(id);
        access.require(user, current.workspaceId(), MemberRole.ADMIN, "Dataset");
        int acknowledged = 0;
        if (status == Status.PUBLISHED) {
            List<UnverifiedJoin> unverified = joinGuard.unverified(current.tables());
            if (!unverified.isEmpty() && !acknowledgeUnverifiedJoins) {
                throw new UnverifiedJoinsException(unverified);
            }
            joinGuard.acknowledge(user, id, unverified);
            acknowledged = unverified.size();
        }
        repository.setStatus(id, status, user.id());
        audit.record(user.username(), status == Status.PUBLISHED ? "DATASET_PUBLISHED" : "DATASET_UNPUBLISHED",
                "DATASET", id, acknowledged == 0 ? Map.of("name", current.name(), "revision", current.revision())
                        : Map.of("name", current.name(), "revision", current.revision(),
                        "acknowledgedJoins", acknowledged));
    }

    @Transactional
    public void delete(AppUser user, long id) {
        Dataset current = load(id);
        access.require(user, current.workspaceId(), MemberRole.ADMIN, "Dataset");
        long reports = repository.reportUsage(id);
        if (reports > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "This dataset is used by " + reports
                    + (reports == 1 ? " report" : " reports") + "; delete or move them first");
        }
        try {
            repository.delete(id);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "This dataset is still in use");
        }
        audit.record(user.username(), "DATASET_DELETED", "DATASET", id, Map.of("name", current.name()));
    }

    /** Column-policy view of each field for this user; plans are made per table, once. */
    public List<FieldView> fieldViews(AppUser user, List<DatasetTable> tables, List<DatasetField> fields) {
        Map<String, TableAccessPlan> plans = plans(user, tables);
        List<FieldView> views = new ArrayList<>();
        for (DatasetField f : fields) {
            views.add(new FieldView(f.name(), f.tableAlias(), f.column(), f.label(), f.description(), f.role(),
                    f.aggregation(), f.format(), f.dataType(), f.sourceType(), f.columnExists(),
                    fieldAccess(plans.get(f.tableAlias()), f.column())));
        }
        return views;
    }

    private Map<String, TableAccessPlan> plans(AppUser user, List<DatasetTable> tables) {
        Map<String, TableAccessPlan> plans = new HashMap<>();
        for (DatasetTable t : tables) {
            if (t.active()) {
                plans.put(t.alias(), planner.plan(user, t.tableId()));
            }
        }
        return plans;
    }

    /**
     * The calculated fields with their type and kind. A formula that no longer checks (a field it uses was removed
     * from the source) carries its error; one that uses a field the caller may not use is HIDDEN.
     */
    public List<CalculatedFieldView> calculatedFieldViews(AppUser user, Dataset dataset) {
        if (dataset.calculatedFields().isEmpty()) {
            return List.of();
        }
        Map<String, TableAccessPlan> plans = plans(user, dataset.tables());
        List<CalculatedFieldView> views = new ArrayList<>();
        for (CalculatedField c : dataset.calculatedFields()) {
            FormulaInfo info = null;
            com.easybi.common.ApiError error = null;
            FieldAccess access = FieldAccess.VISIBLE;
            try {
                info = QueryCompiler.describe(dataset, null, c.name());
                QueryCompiler.describe(dataset, plans, c.name());
            } catch (ApiErrorsException e) {
                if (info != null && e.status() == HttpStatus.FORBIDDEN) {
                    access = FieldAccess.HIDDEN;
                } else {
                    error = e.errors().getFirst();
                }
            }
            views.add(new CalculatedFieldView(c.name(), c.label(), c.description(), c.expression(), c.role(),
                    c.aggregation(), c.format(), info == null ? null : info.dataType(),
                    info == null ? null : info.aggregate() ? CalculationKind.AGGREGATE : CalculationKind.ROW,
                    info == null ? List.of() : info.references(), access, error));
        }
        return views;
    }

    static FieldAccess fieldAccess(TableAccessPlan plan, String column) {
        if (plan == null || plan.hiddenColumns().contains(column)) {
            return FieldAccess.HIDDEN;
        }
        return plan.columns().stream().filter(c -> c.name().equals(column)).findFirst()
                .map((PlannedColumn c) -> c.masked() ? FieldAccess.MASKED : FieldAccess.VISIBLE)
                .orElse(FieldAccess.HIDDEN);
    }

    /** Problems a dataset has picked up since it was saved, and join shapes authors should know about. */
    static List<String> warnings(Dataset d) {
        List<String> warnings = new ArrayList<>();
        for (DatasetTable t : d.tables()) {
            if (!t.active()) {
                warnings.add("Table " + t.qualifiedName() + " ('" + t.alias() + "') no longer exists in the source");
            }
            if (t.joinType() == DatasetModel.JoinType.CROSS) {
                warnings.add("'" + t.alias() + "' is CROSS joined: every '" + t.parentAlias() + "' row repeats once "
                        + "per '" + t.alias() + "' row. EasyBi warns when measures may be overstated.");
            } else if (t.cardinality() == Cardinality.ONE_TO_MANY) {
                warnings.add("'" + t.alias() + "' joins one-to-many: when its fields are used, measures from '"
                        + t.parentAlias() + "' repeat once per '" + t.alias() + "' row. EasyBi warns on such "
                        + "queries.");
            }
        }
        for (DatasetField f : d.fields()) {
            if (!f.columnExists()) {
                warnings.add("Field '" + f.name() + "' uses column " + f.column()
                        + ", which no longer exists in the source");
            }
        }
        for (CalculatedField c : d.calculatedFields()) {
            try {
                QueryCompiler.describe(d, null, c.name());
            } catch (ApiErrorsException e) {
                warnings.add("Calculated field '" + c.name() + "' no longer works: " + e.getMessage());
            }
        }
        return warnings;
    }

    static List<TableView> tableViews(List<DatasetTable> tables) {
        return tables.stream().map(t -> new TableView(t.alias(), t.tableId(), t.schema(), t.table(), t.active(),
                t.parentAlias(), t.joinType(), t.cardinality(), t.relationship(), t.constraintName(),
                t.joinColumns(), t.rangeConditions())).toList();
    }

    /** True when the user's platform role lets them build datasets from the catalog. */
    public static boolean canBuild(AppUser user) {
        return BUILDER_ROLES.stream().anyMatch(user::hasRole);
    }

    static void requireBuilder(AppUser user) {
        if (!canBuild(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Your role cannot build datasets");
        }
    }

    private static List<String> tableNames(List<DatasetTable> tables) {
        return tables.stream().map(DatasetTable::qualifiedName).toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Dataset not found");
    }
}
