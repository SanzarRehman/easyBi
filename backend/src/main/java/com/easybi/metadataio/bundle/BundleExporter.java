package com.easybi.metadataio.bundle;

import com.easybi.access.AccessAttributeService;
import com.easybi.access.AccessPolicyService;
import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.DashboardSummary;
import com.easybi.dashboard.DashboardService;
import com.easybi.dataset.DatasetApi.DatasetSummary;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ContentKeys;
import com.easybi.metadataio.ContentKeys.Kind;
import com.easybi.metadataio.ExportFile;
import com.easybi.metadataio.bundle.BundleModel.Access;
import com.easybi.metadataio.bundle.BundleModel.Attribute;
import com.easybi.metadataio.bundle.BundleModel.Bundle;
import com.easybi.metadataio.bundle.BundleModel.ColumnPolicy;
import com.easybi.metadataio.bundle.BundleModel.ConnectionRef;
import com.easybi.metadataio.bundle.BundleModel.Dashboard;
import com.easybi.metadataio.bundle.BundleModel.Dataset;
import com.easybi.metadataio.bundle.BundleModel.Field;
import com.easybi.metadataio.bundle.BundleModel.Filter;
import com.easybi.metadataio.bundle.BundleModel.Glossary;
import com.easybi.metadataio.bundle.BundleModel.Member;
import com.easybi.metadataio.bundle.BundleModel.Report;
import com.easybi.metadataio.bundle.BundleModel.RowPolicy;
import com.easybi.metadataio.bundle.BundleModel.Section;
import com.easybi.metadataio.bundle.BundleModel.Tile;
import com.easybi.metadataio.bundle.BundleModel.VirtualTable;
import com.easybi.metadataio.bundle.BundleModel.Workspace;
import com.easybi.metadataio.glossary.GlossaryExporter;
import com.easybi.report.ReportApi.ReportSummary;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportService;
import com.easybi.virtualtable.VirtualTableService;
import com.easybi.workspace.WorkspaceService;
import com.easybi.workspace.WorkspaceService.MemberRole;
import com.easybi.workspace.WorkspaceService.WorkspaceView;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exports an environment bundle with what the caller can see: their workspaces (all of them for platform
 * administrators), the datasets, reports and dashboards they can read there (editors get the latest version,
 * viewers the published one), the glossary, and, for platform and data administrators only, attributes and access
 * policies. Members are included only on request and only for workspaces the caller administers.
 */
@Service
public class BundleExporter {

    /** What to export: null sections means all the caller may export; null workspaces means all visible ones. */
    public record Request(Set<Section> sections, Set<String> workspaces, boolean includeMembers) {
    }

    private final GlossaryExporter glossary;
    private final WorkspaceService workspaces;
    private final DatasetService datasets;
    private final ReportService reports;
    private final DashboardService dashboards;
    private final AccessAttributeService attributes;
    private final AccessPolicyService policies;
    private final ContentKeys keys;
    private final CatalogRefs catalog;
    private final JsonMapper json;
    private final VirtualTableService virtualTables;

    public BundleExporter(GlossaryExporter glossary, WorkspaceService workspaces, DatasetService datasets,
                          ReportService reports, DashboardService dashboards, AccessAttributeService attributes,
                          AccessPolicyService policies, ContentKeys keys, CatalogRefs catalog, JsonMapper json,
                          VirtualTableService virtualTables) {
        this.virtualTables = virtualTables;
        this.glossary = glossary;
        this.workspaces = workspaces;
        this.datasets = datasets;
        this.reports = reports;
        this.dashboards = dashboards;
        this.attributes = attributes;
        this.policies = policies;
        this.keys = keys;
        this.catalog = catalog;
        // Absent values are left out, so the file holds only what is set (and no "datasetId": null).
        this.json = json.rebuild().changeDefaultPropertyInclusion(
                inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL)).build();
    }

    public ExportFile export(AppUser user, Request request, int maxRows) {
        Bundle bundle = bundle(user, request);
        Map<String, Integer> counts = counts(bundle);
        ExportFile.checkSize(counts.values().stream().mapToInt(Integer::intValue).sum(), maxRows);
        byte[] bytes = json.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsBytes(bundle);
        return new ExportFile("easybi-bundle.json", ExportFile.JSON, bytes, counts);
    }

    public Bundle bundle(AppUser user, Request request) {
        Set<Section> sections = sections(user, request.sections());
        Content content = new Content();
        if (sections.contains(Section.WORKSPACES) || sections.contains(Section.DATASETS)
                || sections.contains(Section.REPORTS) || sections.contains(Section.DASHBOARDS)) {
            content(user, request, sections, content);
        }
        Glossary glossarySection = sections.contains(Section.GLOSSARY) ? glossary(user, content) : null;
        Access access = sections.contains(Section.ACCESS) ? access(content) : null;
        List<VirtualTable> customSql = sections.contains(Section.VIRTUAL_TABLES) ? virtualTables(content) : null;
        List<ConnectionRef> connections = content.connections.keySet().stream()
                .map(key -> catalog.connection(key).map(c -> new ConnectionRef(c.key(), c.name(), c.type()))
                        .orElse(new ConnectionRef(key, null, null)))
                .toList();
        return new Bundle(BundleModel.FORMAT, BundleModel.VERSION, OffsetDateTime.now(), user.username(),
                List.copyOf(sections), connections, glossarySection,
                sections.contains(Section.WORKSPACES) ? content.workspaces : null,
                sections.contains(Section.DATASETS) ? content.datasets : null,
                sections.contains(Section.REPORTS) ? content.reports : null,
                sections.contains(Section.DASHBOARDS) ? content.dashboards : null, access, customSql);
    }

    /** Every custom SQL table, with the SQL as written. */
    private List<VirtualTable> virtualTables(Content content) {
        List<VirtualTable> out = new ArrayList<>();
        for (var v : virtualTables.all()) {
            content.connections.put(v.connectionKey(), true);
            out.add(new VirtualTable(v.connectionKey(), v.name(), v.description(), v.sql()));
        }
        return out;
    }

    static Map<String, Integer> counts(Bundle b) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("connections", size(b.connections()));
        if (b.glossary() != null) {
            counts.put("domains", size(b.glossary().domains()));
            counts.put("terms", size(b.glossary().terms()));
            counts.put("mappings", size(b.glossary().mappings()));
        }
        if (b.virtualTables() != null) {
            counts.put("virtualTables", size(b.virtualTables()));
        }
        counts.put("workspaces", size(b.workspaces()));
        counts.put("datasets", size(b.datasets()));
        counts.put("reports", size(b.reports()));
        counts.put("dashboards", size(b.dashboards()));
        if (b.access() != null) {
            counts.put("attributes", size(b.access().attributes()));
            counts.put("rowPolicies", size(b.access().rowPolicies()));
            counts.put("columnPolicies", size(b.access().columnPolicies()));
        }
        return counts;
    }

    private static int size(List<?> list) {
        return list == null ? 0 : list.size();
    }

    static boolean mayExportAccess(AppUser user) {
        return user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.DATA_ADMIN);
    }

    /** Custom SQL is for the roles that may write it (it reveals the source's tables and logic). */
    static boolean mayExportCustomSql(AppUser user) {
        return mayExportAccess(user) || user.hasRole(Role.BI_DEVELOPER);
    }

    private static Set<Section> sections(AppUser user, Set<Section> asked) {
        if (asked == null || asked.isEmpty()) {
            Set<Section> all = EnumSet.allOf(Section.class);
            if (!mayExportAccess(user)) {
                all.remove(Section.ACCESS);
            }
            if (!mayExportCustomSql(user)) {
                all.remove(Section.VIRTUAL_TABLES);
            }
            return all;
        }
        if (asked.contains(Section.ACCESS) && !mayExportAccess(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Only platform and data administrators can export access policies");
        }
        if (asked.contains(Section.VIRTUAL_TABLES) && !mayExportCustomSql(user)) {
            throw new ApiException(HttpStatus.FORBIDDEN,
                    "Only BI developers and data or platform administrators can export custom SQL tables");
        }
        return EnumSet.copyOf(asked);
    }

    /** The content the caller can see, with the connections it refers to. */
    private static final class Content {
        final List<Workspace> workspaces = new ArrayList<>();
        final List<Dataset> datasets = new ArrayList<>();
        final List<Report> reports = new ArrayList<>();
        final List<Dashboard> dashboards = new ArrayList<>();
        final Map<String, Boolean> connections = new TreeMap<>();
    }

    private void content(AppUser user, Request request, Set<Section> sections, Content content) {
        for (WorkspaceView w : workspaces.list(user)) {
            String key = keys.key(Kind.WORKSPACE, w.id());
            if (request.workspaces() != null && !request.workspaces().isEmpty()
                    && !request.workspaces().contains(key)) {
                continue;
            }
            content.workspaces.add(new Workspace(key, w.name(), w.description(), w.color(), w.icon(),
                    members(user, request, w)));
            if (sections.contains(Section.DATASETS)) {
                for (DatasetSummary d : datasets.list(user, w.id(), null)) {
                    content.datasets.add(dataset(user, key, d.id(), content));
                }
            }
            if (sections.contains(Section.REPORTS)) {
                for (ReportSummary r : reports.list(user, w.id(), null, null)) {
                    report(user, key, r.id()).ifPresent(content.reports::add);
                }
            }
            if (sections.contains(Section.DASHBOARDS)) {
                for (DashboardSummary d : dashboards.list(user, w.id(), null)) {
                    dashboard(user, key, d.id()).ifPresent(content.dashboards::add);
                }
            }
        }
    }

    private List<Member> members(AppUser user, Request request, WorkspaceView w) {
        boolean admin = user.hasRole(Role.PLATFORM_ADMIN) || MemberRole.ADMIN.name().equals(w.myRole());
        if (!request.includeMembers() || !admin) {
            return null;
        }
        return workspaces.get(user, w.id()).members().stream()
                .map(m -> new Member(m.username(), m.role())).toList();
    }

    private Dataset dataset(AppUser user, String workspaceKey, long id, Content content) {
        var d = datasets.readable(user, id).dataset();
        List<BundleModel.DatasetTable> tables = new ArrayList<>();
        for (DatasetTable t : d.tables()) {
            String connection = catalog.table(t.tableId()).map(TableRef::connection).orElse(null);
            if (connection != null) {
                content.connections.put(connection, true);
            }
            tables.add(new BundleModel.DatasetTable(t.alias(), connection, t.schema(), t.table(), t.parentAlias(),
                    t.joinType(), t.cardinality(), t.base() ? null : t.joinColumns(),
                    t.rangeConditions().isEmpty() ? null : t.rangeConditions()));
        }
        List<Field> fields = new ArrayList<>();
        for (DatasetField f : d.fields()) {
            fields.add(new Field(f.name(), f.tableAlias(), f.column(), f.label(), f.description(), f.role(),
                    f.aggregation(), f.format()));
        }
        List<BundleModel.CalculatedField> calculated = d.calculatedFields().stream()
                .map(c -> new BundleModel.CalculatedField(c.name(), c.label(), c.description(), c.expression(),
                        c.role(), c.aggregation(), c.format()))
                .toList();
        return new Dataset(keys.key(Kind.DATASET, id), workspaceKey, d.name(), d.description(), d.status(), tables,
                fields, calculated.isEmpty() ? null : calculated, d.hierarchies().isEmpty() ? null : d.hierarchies());
    }

    private Optional<Report> report(AppUser user, String workspaceKey, long id) {
        try {
            var visible = reports.visible(user, id, VersionChoice.LATEST);
            var v = visible.version();
            return Optional.of(new Report(keys.key(Kind.REPORT, id), workspaceKey, v.name(), v.description(),
                    keys.key(Kind.DATASET, v.datasetId()), v.visual(), v.query().withDatasetId(null),
                    v.published()));
        } catch (ApiException e) {
            return Optional.empty();
        }
    }

    private Optional<Dashboard> dashboard(AppUser user, String workspaceKey, long id) {
        try {
            var v = dashboards.visible(user, id, VersionChoice.LATEST).version();
            List<BundleModel.Page> pages = new ArrayList<>();
            for (var page : v.layout() == null ? List.<com.easybi.dashboard.DashboardApi.Page>of()
                    : v.layout().pages()) {
                List<Tile> tiles = new ArrayList<>();
                for (var t : page.tiles()) {
                    tiles.add(new Tile(t.id(), t.type(), t.reportId() == null ? null
                            : keys.key(Kind.REPORT, t.reportId()), t.x(), t.y(), t.w(), t.h(), t.titleOverride(),
                            t.markdown()));
                }
                pages.add(new BundleModel.Page(page.id(), page.name(), tiles));
            }
            List<Filter> filters = new ArrayList<>();
            if (v.filters() != null) {
                for (DashboardFilter f : v.filters()) {
                    List<String> appliesTo = f.appliesTo() == null ? null : f.appliesTo().stream()
                            .map(datasetId -> keys.key(Kind.DATASET, datasetId)).toList();
                    filters.add(new Filter(f.id(), f.label(), f.field(), f.operator(), f.values(), appliesTo));
                }
            }
            return Optional.of(new Dashboard(keys.key(Kind.DASHBOARD, id), workspaceKey, v.name(), v.description(),
                    null, filters, v.published(), pages));
        } catch (ApiException e) {
            return Optional.empty();
        }
    }

    private Glossary glossary(AppUser user, Content content) {
        GlossaryExporter.Rows rows = glossary.rows(user);
        List<BundleModel.Domain> domains = rows.domains().stream()
                .map(d -> new BundleModel.Domain(d.get(0), d.get(1), d.get(2), d.get(3), d.get(4))).toList();
        List<BundleModel.Term> terms = rows.terms().stream()
                .map(t -> new BundleModel.Term(t.get(0), t.get(1), t.get(2), t.get(3), t.get(4),
                        "TRUE".equals(t.get(5)), t.get(6) == null ? List.of() : List.of(t.get(6).split("\\|")),
                        t.get(7)))
                .toList();
        List<BundleModel.Mapping> mappings = new ArrayList<>();
        for (List<String> m : rows.mappings()) {
            if (m.get(2) != null) {
                content.connections.put(m.get(2), true);
            }
            mappings.add(new BundleModel.Mapping(m.get(0), m.get(1), m.get(2), m.get(3), m.get(4), m.get(5),
                    m.get(6), m.get(7)));
        }
        return new Glossary(domains, terms, mappings);
    }

    private Access access(Content content) {
        List<Attribute> attributeList = attributes.list().stream()
                .map(a -> new Attribute(a.name(), a.description(), a.sourceType(), a.claimPath(), a.valuePrefix()))
                .toList();
        List<RowPolicy> rows = new ArrayList<>();
        for (var p : policies.rowPolicies(null)) {
            String connection = connection(p.tableId(), content);
            rows.add(new RowPolicy(connection, p.schema(), p.table(), p.column(), p.attributeName(), p.exemptRoles(),
                    p.enabled(), p.description()));
        }
        List<ColumnPolicy> columns = new ArrayList<>();
        for (var p : policies.columnPolicies(null)) {
            String connection = connection(p.tableId(), content);
            columns.add(new ColumnPolicy(connection, p.schema(), p.table(), p.column(), p.action(), p.exemptRoles(),
                    p.enabled(), p.description()));
        }
        return new Access(attributeList, rows, columns);
    }

    private String connection(long tableId, Content content) {
        String connection = catalog.table(tableId).map(TableRef::connection).orElse(null);
        if (connection != null) {
            content.connections.put(connection, true);
        }
        return connection;
    }
}
