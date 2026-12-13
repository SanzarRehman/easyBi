package com.easybi.metadataio.bundle;

import static com.easybi.metadataio.bundle.BundleAccessImporter.bad;
import static com.easybi.metadataio.bundle.BundleAccessImporter.blank;
import static com.easybi.metadataio.bundle.BundleAccessImporter.diff;
import static com.easybi.metadataio.bundle.BundleAccessImporter.nonNull;

import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.DashboardRequest;
import com.easybi.dashboard.DashboardApi.Layout;
import com.easybi.dashboard.DashboardService;
import com.easybi.dataset.DatasetApi.CalculatedFieldRequest;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ContentKeys;
import com.easybi.metadataio.ContentKeys.Kind;
import com.easybi.metadataio.ImportApi.Action;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.bundle.BundleModel.Dashboard;
import com.easybi.metadataio.bundle.BundleModel.Dataset;
import com.easybi.metadataio.bundle.BundleModel.Member;
import com.easybi.metadataio.bundle.BundleModel.Report;
import com.easybi.metadataio.bundle.BundleModel.Workspace;
import com.easybi.report.ReportApi.ReportRequest;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportService;
import com.easybi.workspace.WorkspaceService;
import com.easybi.workspace.WorkspaceService.MemberView;
import com.easybi.workspace.WorkspaceService.SpaceChange;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports workspaces, datasets, reports and dashboards of a bundle, matched by key. A new object gets the bundle's
 * key; an existing one gets a new revision (dataset) or version (report, dashboard) only when it differs. Objects
 * marked published are published after the import; nothing is ever unpublished or deleted.
 */
@Service
class BundleContentImporter {

    static final String NOTE = "Imported from a bundle";

    private final WorkspaceService workspaces;
    private final DatasetService datasets;
    private final DatasetResolver resolver;
    private final ReportService reports;
    private final DashboardService dashboards;
    private final ContentKeys keys;
    private final CatalogRefs catalog;
    private final JsonMapper json;

    BundleContentImporter(WorkspaceService workspaces, DatasetService datasets, DatasetResolver resolver,
                          ReportService reports, DashboardService dashboards, ContentKeys keys, CatalogRefs catalog,
                          JsonMapper json) {
        this.workspaces = workspaces;
        this.datasets = datasets;
        this.resolver = resolver;
        this.reports = reports;
        this.dashboards = dashboards;
        this.keys = keys;
        this.catalog = catalog;
        this.json = json;
    }

    // ---- workspaces -------------------------------------------------------------------------------------------

    void workspaces(ImportRun run, AppUser user, List<Workspace> items, boolean includeMembers) {
        int i = 0;
        for (Workspace w : nonNull(items)) {
            run.step("workspaces", ++i, "WORKSPACE", w.key(), () -> workspace(user, w, includeMembers));
        }
    }

    private Outcome workspace(AppUser user, Workspace w, boolean includeMembers) {
        ContentKeys.check(w.key(), "A workspace key");
        SpaceChange change = new SpaceChange(w.name(), w.description(), w.color(), w.icon());
        Optional<Long> existing = keys.id(Kind.WORKSPACE, w.key());
        long id;
        List<String> changes = new ArrayList<>();
        if (existing.isEmpty()) {
            if (w.name() == null || w.name().isBlank()) {
                throw bad("A workspace needs a name");
            }
            id = workspaces.create(user, change);
            keys.assign(Kind.WORKSPACE, id, w.key());
        } else {
            id = existing.get();
            var current = workspaces.get(user, id).workspace();
            diff(changes, "name", current.name(), w.name() == null ? null : w.name().strip());
            diff(changes, "description", blank(current.description()), blank(w.description()));
            diff(changes, "color", current.color(), w.color());
            diff(changes, "icon", current.icon(), w.icon());
            if (!changes.isEmpty()) {
                workspaces.update(user, id, change);
            }
        }
        if (includeMembers && w.members() != null) {
            List<MemberView> current = workspaces.get(user, id).members();
            for (Member m : w.members()) {
                long userId = catalog.requireUser(m.username());
                if (m.role() == null) {
                    throw bad("Member " + m.username() + " needs a role (ADMIN, CONTRIBUTOR or VIEWER)");
                }
                boolean same = current.stream().anyMatch(c -> c.userId() == userId && c.role() == m.role());
                if (!same) {
                    workspaces.setMember(user, id, userId, m.role());
                    if (!changes.contains("members")) {
                        changes.add("members");
                    }
                }
            }
        }
        return Outcome.of(existing.isEmpty(), changes);
    }

    // ---- datasets ---------------------------------------------------------------------------------------------

    void datasets(ImportRun run, AppUser user, List<Dataset> items) {
        int i = 0;
        for (Dataset d : nonNull(items)) {
            run.step("datasets", ++i, "DATASET", d.key(), () -> dataset(run, user, d));
        }
    }

    private Outcome dataset(ImportRun run, AppUser user, Dataset d) {
        ContentKeys.check(d.key(), "A dataset key");
        long workspaceId = keys.require(Kind.WORKSPACE, d.workspace());
        DatasetRequest request = new DatasetRequest(workspaceId, d.name(), d.description(), tables(d), fields(d),
                calculated(d), d.hierarchies());
        Optional<Long> existing = keys.id(Kind.DATASET, d.key());
        long id;
        Outcome outcome;
        if (existing.isEmpty()) {
            id = datasets.create(user, request);
            keys.assign(Kind.DATASET, id, d.key());
            outcome = Outcome.created();
        } else {
            id = existing.get();
            var current = datasets.load(id);
            if (current.workspaceId() != workspaceId) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Dataset " + d.key() + " belongs to another workspace here");
            }
            var wanted = resolver.resolve(request, current.calculatedFields(), current.hierarchies());
            List<String> changes = new ArrayList<>();
            diff(changes, "name", current.name(), d.name() == null ? null : d.name().strip());
            diff(changes, "description", blank(current.description()), blank(d.description()));
            diff(changes, "tables", tableShape(current.tables()), tableShape(wanted.tables()));
            diff(changes, "fields", fieldShape(current.fields()), fieldShape(wanted.fields()));
            diff(changes, "calculatedFields", calculatedShape(current.calculatedFields()),
                    calculatedShape(wanted.calculatedFields()));
            diff(changes, "hierarchies", tree(current.hierarchies()), tree(wanted.hierarchies()));
            if (!changes.isEmpty()) {
                datasets.update(user, id, request);
            }
            outcome = Outcome.of(false, changes);
        }
        if (d.status() == Status.PUBLISHED && datasets.load(id).status() != Status.PUBLISHED) {
            Optional<RuntimeException> failed = run.attempt(() -> datasets.setStatus(user, id, Status.PUBLISHED));
            if (failed.isPresent()) {
                return outcome.withReason("Left as a draft: " + failed.get().getMessage()
                        + " Review its joins and publish it in the app.");
            }
            return outcome.action() == Action.UNCHANGED ? Outcome.updated(List.of("status")) : outcome;
        }
        return outcome;
    }

    private List<TableRequest> tables(Dataset d) {
        List<TableRequest> tables = new ArrayList<>();
        for (BundleModel.DatasetTable t : nonNull(d.tables())) {
            TableRef table = catalog.requireTable(t.connection(), t.schema(), t.table());
            boolean base = t.parentAlias() == null;
            tables.add(new TableRequest(t.alias(), table.id(), t.parentAlias(), base ? null : t.joinType(),
                    base ? null : t.cardinality(), base ? null : t.joinColumns(),
                    base ? null : t.rangeConditions()));
        }
        return tables;
    }

    private static List<FieldRequest> fields(Dataset d) {
        return nonNull(d.fields()).stream()
                .map(f -> new FieldRequest(f.name(), f.tableAlias(), f.column(), f.label(), f.description(),
                        f.role(), f.aggregation(), f.format()))
                .toList();
    }

    /** Null (absent in the bundle) keeps the dataset's current calculated fields. */
    private static List<CalculatedFieldRequest> calculated(Dataset d) {
        if (d.calculatedFields() == null) {
            return null;
        }
        return d.calculatedFields().stream()
                .map(c -> new CalculatedFieldRequest(c.name(), c.label(), c.description(), c.expression(), c.role(),
                        c.aggregation(), c.format()))
                .toList();
    }

    static List<List<Object>> calculatedShape(List<CalculatedField> fields) {
        return fields.stream().map(c -> List.<Object>of(c.name(), Objects.toString(c.label()),
                Objects.toString(blank(c.description())), c.expression(), Objects.toString(c.role()),
                Objects.toString(c.aggregation()), Objects.toString(c.format()))).toList();
    }

    /** What makes two dataset table lists the same, ignoring catalog state. */
    static List<List<Object>> tableShape(List<DatasetTable> tables) {
        return tables.stream().map(t -> List.<Object>of(t.alias(), t.tableId(), Objects.toString(t.parentAlias()),
                Objects.toString(t.joinType()), Objects.toString(t.cardinality()), t.joinColumns(),
                t.rangeConditions())).toList();
    }

    static List<List<Object>> fieldShape(List<DatasetField> fields) {
        return fields.stream().map(f -> List.<Object>of(f.name(), f.tableAlias(), f.column(),
                Objects.toString(f.label()), Objects.toString(blank(f.description())), Objects.toString(f.role()),
                Objects.toString(f.aggregation()), Objects.toString(f.format()))).toList();
    }

    // ---- reports ----------------------------------------------------------------------------------------------

    void reports(ImportRun run, AppUser user, List<Report> items) {
        int i = 0;
        for (Report r : nonNull(items)) {
            run.step("reports", ++i, "REPORT", r.key(), () -> report(user, r));
        }
    }

    private Outcome report(AppUser user, Report r) {
        ContentKeys.check(r.key(), "A report key");
        long workspaceId = keys.require(Kind.WORKSPACE, r.workspace());
        long datasetId = keys.require(Kind.DATASET, r.dataset());
        if (r.query() == null) {
            throw bad("Report " + r.key() + " has no query");
        }
        ReportRequest request = new ReportRequest(workspaceId, r.name(), r.description(), datasetId, r.visual(),
                r.query().withDatasetId(datasetId), NOTE);
        Optional<Long> existing = keys.id(Kind.REPORT, r.key());
        long id;
        List<String> changes = new ArrayList<>();
        if (existing.isEmpty()) {
            id = reports.create(user, request);
            keys.assign(Kind.REPORT, id, r.key());
        } else {
            id = existing.get();
            var visible = reports.visible(user, id, VersionChoice.LATEST);
            if (visible.report().workspaceId() != workspaceId) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Report " + r.key() + " belongs to another workspace here");
            }
            var v = visible.version();
            diff(changes, "name", v.name(), r.name() == null ? null : r.name().strip());
            diff(changes, "description", blank(v.description()), blank(r.description()));
            diff(changes, "dataset", v.datasetId(), datasetId);
            diff(changes, "visual", tree(v.visual()), tree(r.visual()));
            diff(changes, "query", tree(v.query().withDatasetId(datasetId)), tree(request.query()));
            if (!changes.isEmpty()) {
                reports.save(user, id, request);
            }
        }
        var row = reports.visible(user, id, VersionChoice.LATEST).report();
        if (Boolean.TRUE.equals(r.published()) && !Objects.equals(row.publishedVersionId(), row.latestVersionId())) {
            reports.publish(user, id, null);
            if (existing.isPresent()) {
                changes.add("published");
            }
        }
        return Outcome.of(existing.isEmpty(), changes);
    }

    // ---- dashboards -------------------------------------------------------------------------------------------

    void dashboards(ImportRun run, AppUser user, List<Dashboard> items) {
        int i = 0;
        for (Dashboard d : nonNull(items)) {
            run.step("dashboards", ++i, "DASHBOARD", d.key(), () -> dashboard(user, d));
        }
    }

    private Outcome dashboard(AppUser user, Dashboard d) {
        ContentKeys.check(d.key(), "A dashboard key");
        long workspaceId = keys.require(Kind.WORKSPACE, d.workspace());
        List<BundleModel.Page> bundlePages = d.pages() != null ? d.pages()
                : List.of(new BundleModel.Page(Layout.FIRST_PAGE_ID, Layout.FIRST_PAGE_NAME, d.tiles()));
        List<com.easybi.dashboard.DashboardApi.Page> pages = new ArrayList<>();
        for (BundleModel.Page page : bundlePages) {
            if (page == null) {
                continue;
            }
            List<com.easybi.dashboard.DashboardApi.Tile> tiles = new ArrayList<>();
            for (BundleModel.Tile t : nonNull(page.tiles())) {
                Long reportId = t.report() == null ? null : keys.require(Kind.REPORT, t.report());
                tiles.add(new com.easybi.dashboard.DashboardApi.Tile(t.id(), t.type(), reportId, t.x(), t.y(), t.w(),
                        t.h(), t.titleOverride(), t.markdown()));
            }
            pages.add(new com.easybi.dashboard.DashboardApi.Page(page.id(), page.name(), tiles));
        }
        List<DashboardFilter> filters = new ArrayList<>();
        for (BundleModel.Filter f : nonNull(d.filters())) {
            List<Long> appliesTo = f.appliesTo() == null ? null
                    : f.appliesTo().stream().map(k -> keys.require(Kind.DATASET, k)).toList();
            filters.add(new DashboardFilter(f.id(), f.label(), f.field(), f.operator(), f.values(), appliesTo));
        }
        DashboardRequest request = new DashboardRequest(workspaceId, d.name(), d.description(), new Layout(pages),
                filters, NOTE);
        Optional<Long> existing = keys.id(Kind.DASHBOARD, d.key());
        long id;
        List<String> changes = new ArrayList<>();
        if (existing.isEmpty()) {
            id = dashboards.create(user, request);
            keys.assign(Kind.DASHBOARD, id, d.key());
        } else {
            id = existing.get();
            var visible = dashboards.visible(user, id, VersionChoice.LATEST);
            if (visible.dashboard().workspaceId() != workspaceId) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Dashboard " + d.key() + " belongs to another workspace here");
            }
            var v = visible.version();
            diff(changes, "name", v.name(), d.name() == null ? null : d.name().strip());
            diff(changes, "description", blank(v.description()), blank(d.description()));
            diff(changes, "layout", tree(v.layout()), tree(request.layout()));
            diff(changes, "filters", tree(v.filters() == null ? List.of() : v.filters()), tree(filters));
            if (!changes.isEmpty()) {
                dashboards.save(user, id, request);
            }
        }
        var row = dashboards.visible(user, id, VersionChoice.LATEST).dashboard();
        if (Boolean.TRUE.equals(d.published()) && !Objects.equals(row.publishedVersionId(), row.latestVersionId())) {
            dashboards.publish(user, id, null);
            if (existing.isPresent()) {
                changes.add("published");
            }
        }
        return Outcome.of(existing.isEmpty(), changes);
    }

    private Object tree(Object value) {
        return value == null ? null : json.valueToTree(value);
    }
}
