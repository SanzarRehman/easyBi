package com.easybi.ai.ask;

import com.easybi.ai.ask.AskApi.DatasetOutcome;
import com.easybi.ai.ask.AskApi.SaveRequest;
import com.easybi.ai.ask.AskApi.SaveResponse;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetResolver;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryService;
import com.easybi.report.ReportApi.ReportRequest;
import com.easybi.report.ReportService;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves an Ask answer in one transaction: the proposed dataset (when the answer has one) and the report. Both go
 * through {@link DatasetService} and {@link ReportService}, so the rights, validation and audit events are the same
 * as saving them one after the other (building a dataset needs a builder role and workspace edit rights; the
 * dataset is saved as a draft, so the publish guard applies when it is published).
 *
 * <p>Reuse: a dataset created here is remembered with the scope it was saved in (a conversation, the side panel or a
 * dashboard build) for the saving user. A later proposal in the same scope is reused when a remembered dataset is
 * still readable, has the same join tree (the same tables joined along the same columns, aliases aside) and has
 * every proposed field (same name, table and column), and the query still validates on it.
 */
@Service
public class AskSaveService {

    static final String DEFAULT_NOTE = "Created from an AI answer";
    static final int MAX_NAME = 200;

    private final DatasetService datasets;
    private final DatasetResolver resolver;
    private final ReportService reports;
    private final QueryService queries;
    private final WorkspaceAccess access;
    private final AuditService audit;
    private final JdbcClient jdbc;

    public AskSaveService(DatasetService datasets, DatasetResolver resolver, ReportService reports,
                          QueryService queries, WorkspaceAccess access, AuditService audit, JdbcClient jdbc) {
        this.datasets = datasets;
        this.resolver = resolver;
        this.reports = reports;
        this.queries = queries;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** The scope of an interactive save: its conversation, or the side panel. */
    static String scopeOf(SaveRequest request) {
        return request.conversationId() == null ? "panel" : "conversation:" + request.conversationId();
    }

    /** An interactive save: a name already taken is a 409 the user resolves. */
    @Transactional
    public SaveResponse save(AppUser user, SaveRequest request) {
        if (request == null) {
            throw bad("Send the answer to save");
        }
        return save(user, request, scopeOf(request), false);
    }

    /**
     * Saves as above in the given reuse scope. With {@code freeNames} (background jobs) a name already taken gets
     * a number, "Name (2)", instead of failing.
     */
    @Transactional
    public SaveResponse save(AppUser user, SaveRequest request, String scope, boolean freeNames) {
        return save(user, request, scope, freeNames, false);
    }

    /**
     * Saves as above. With {@code extend} (an AI dashboard build) a proposal that no remembered dataset of the scope
     * has as it is is merged into one of them when it can be ({@link DatasetMerge}: same base table, LEFT equality
     * joins, only additions), so every chart of the build reads one shared dataset; the report's query is renamed to
     * the merged field names. The outcome is EXTENDED, or REUSED when nothing had to be added.
     */
    @Transactional
    public SaveResponse save(AppUser user, SaveRequest request, String scope, boolean freeNames, boolean extend) {
        if (request.workspaceId() == null) {
            throw bad("Choose the workspace to save in (workspaceId)");
        }
        long workspaceId = request.workspaceId();
        if ((request.datasetId() == null) == (request.proposedDataset() == null)) {
            throw bad("Send either the answer's datasetId or its proposedDataset");
        }
        if (request.query() == null) {
            throw bad("A report needs a query");
        }
        MemberRole role = access.require(user, workspaceId, MemberRole.VIEWER, "Workspace");
        if (!WorkspaceAccess.canEdit(role)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Saving reports needs edit rights in this workspace");
        }
        long datasetId;
        String datasetName;
        DatasetOutcome outcome;
        QueryDefinition query = request.query();
        if (request.datasetId() != null) {
            Dataset dataset = datasets.readable(user, request.datasetId()).dataset();
            if (dataset.workspaceId() != workspaceId) {
                throw bad("The dataset must be in the report's workspace");
            }
            datasetId = dataset.id();
            datasetName = dataset.name();
            outcome = DatasetOutcome.EXISTING;
        } else {
            if (!DatasetService.canBuild(user)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Your role cannot build datasets, so the proposed "
                        + "dataset cannot be saved");
            }
            DatasetRequest proposal = named(request, workspaceId);
            Optional<Dataset> reused = reusable(user, workspaceId, scope, proposal, request.query());
            Optional<Extended> extended = reused.isPresent() || !extend ? Optional.empty()
                    : extended(user, workspaceId, scope, proposal, request.query());
            if (reused.isPresent()) {
                datasetId = reused.get().id();
                datasetName = reused.get().name();
                outcome = DatasetOutcome.REUSED;
            } else if (extended.isPresent()) {
                datasetId = extended.get().dataset().id();
                datasetName = extended.get().dataset().name();
                outcome = extended.get().added() ? DatasetOutcome.EXTENDED : DatasetOutcome.REUSED;
                query = extended.get().query();
            } else {
                if (freeNames) {
                    proposal = withName(proposal, freeName("bi_dataset", workspaceId, proposal.name()));
                }
                datasetId = datasets.create(user, proposal);
                datasetName = proposal.name().trim();
                outcome = DatasetOutcome.CREATED;
                remember(scope, user, workspaceId, datasetId);
            }
        }
        String reportName = blankToNull(request.reportName());
        if (reportName == null) {
            throw bad("A report needs a name of at most " + MAX_NAME + " characters");
        }
        if (freeNames) {
            reportName = freeName("bi_report", workspaceId, reportName);
        }
        String note = blankToNull(request.note());
        long reportId = reports.create(user, new ReportRequest(workspaceId, reportName, request.description(),
                datasetId, request.visual(), query.withDatasetId(datasetId), note == null ? DEFAULT_NOTE : note));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("workspaceId", workspaceId);
        details.put("datasetId", datasetId);
        details.put("dataset", outcome.name());
        details.put("scope", scope);
        audit.record(user.username(), "AI_ANSWER_SAVED", "REPORT", reportId, details);
        return new SaveResponse(reportId, reportName.trim(), datasetId, datasetName, outcome);
    }

    /** The proposal in the request's workspace, with the name the user gave (or its own, or a default). */
    private static DatasetRequest named(SaveRequest request, long workspaceId) {
        DatasetRequest p = request.proposedDataset();
        String name = blankToNull(request.datasetName());
        if (name == null) {
            name = blankToNull(p.name());
        }
        if (name == null) {
            name = "AI dataset";
        }
        return new DatasetRequest(workspaceId, name, p.description(), p.tables(), p.fields(), p.calculatedFields());
    }

    private static DatasetRequest withName(DatasetRequest p, String name) {
        return new DatasetRequest(p.workspaceId(), name, p.description(), p.tables(), p.fields(),
                p.calculatedFields());
    }

    // ---- reuse ------------------------------------------------------------------------------------------------

    private Optional<Dataset> reusable(AppUser user, long workspaceId, String scope, DatasetRequest proposal,
                                       QueryDefinition query) {
        if (scope == null) {
            return Optional.empty();
        }
        List<Long> saved = jdbc.sql("""
                        select dataset_id from ai_saved_dataset
                        where user_id = ? and workspace_id = ? and scope = ? order by id desc limit 20""")
                .params(user.id(), workspaceId, scope).query(Long.class).list();
        if (saved.isEmpty()) {
            return Optional.empty();
        }
        Resolved resolved;
        try {
            resolved = resolver.resolve(proposal);
        } catch (ApiException e) {
            return Optional.empty(); // creating it reports the problem
        }
        String wanted = joinTree(resolved.tables());
        for (long id : saved) {
            Dataset candidate;
            try {
                candidate = datasets.readable(user, id).dataset();
            } catch (ApiException e) {
                continue;
            }
            if (candidate.workspaceId() != workspaceId || !wanted.equals(joinTree(candidate.tables()))
                    || !hasFields(candidate, resolved)) {
                continue;
            }
            try {
                queries.validate(candidate, query.withDatasetId(candidate.id()));
                return Optional.of(candidate);
            } catch (ApiException e) {
                // the query does not fit it after all
            }
        }
        return Optional.empty();
    }

    /** A remembered dataset the proposal was merged into, and the query renamed to it. */
    record Extended(Dataset dataset, QueryDefinition query, boolean added) {
    }

    /**
     * Merges the proposal into the first remembered dataset of the scope it fits (oldest first, so the build's first
     * dataset collects the charts): a draft in the workspace the user may change, where the merged dataset resolves
     * and the renamed query validates on it. The merged dataset is saved only when something is added.
     */
    private Optional<Extended> extended(AppUser user, long workspaceId, String scope, DatasetRequest proposal,
                                        QueryDefinition query) {
        List<Long> saved = jdbc.sql("""
                        select dataset_id from ai_saved_dataset
                        where user_id = ? and workspace_id = ? and scope = ? order by id limit 20""")
                .params(user.id(), workspaceId, scope).query(Long.class).list();
        if (saved.isEmpty()) {
            return Optional.empty();
        }
        Resolved resolved;
        try {
            resolved = resolver.resolve(proposal);
        } catch (ApiException e) {
            return Optional.empty();
        }
        for (long id : saved) {
            Dataset target;
            try {
                target = datasets.readable(user, id).dataset();
            } catch (ApiException e) {
                continue;
            }
            if (target.workspaceId() != workspaceId || target.status() != Status.DRAFT) {
                continue;
            }
            Optional<DatasetMerge.Merged> merged = DatasetMerge.merge(target, resolved, reservedNames(id));
            if (merged.isEmpty()) {
                continue;
            }
            QueryDefinition renamed = DatasetMerge.rename(query, merged.get().renames()).withDatasetId(id);
            try {
                Resolved result = resolver.resolve(merged.get().request(), target.calculatedFields());
                Dataset probe = new Dataset(id, workspaceId, target.name(), target.description(), Status.DRAFT,
                        target.revision(), result.tables(), result.fields(), target.createdBy(), target.createdAt(),
                        target.updatedBy(), target.updatedAt(), null, null, result.calculatedFields());
                queries.validate(probe, renamed);
            } catch (ApiException e) {
                continue; // it does not fit this dataset after all: try the next
            }
            if (!merged.get().adds()) {
                return Optional.of(new Extended(target, renamed, false));
            }
            // Checked above (a builder with edit rights, a draft, the same name, a request that resolves), so the
            // update does not fail; if it did, the save fails rather than committing half of it.
            datasets.update(user, id, merged.get().request());
            return Optional.of(new Extended(datasets.readable(user, id).dataset(), renamed, true));
        }
        return Optional.empty();
    }

    /** Names of the calculated fields that queries saved on the dataset define (a dataset field may not take one). */
    private List<String> reservedNames(long datasetId) {
        return jdbc.sql("""
                        select distinct c ->> 'name' from bi_report_version v,
                               jsonb_array_elements(coalesce(v.query -> 'calculatedFields', '[]'::jsonb)) c
                        where v.dataset_id = ?""")
                .param(datasetId).query(String.class).list();
    }

    /**
     * The join tree without aliases: the base table, and each join as parent table, child table, join type and
     * columns, sorted. Two datasets with the same tree read the same rows the same way.
     */
    static String joinTree(List<DatasetTable> tables) {
        Map<String, Long> byAlias = new HashMap<>();
        tables.forEach(t -> byAlias.put(t.alias(), t.tableId()));
        TreeSet<String> joins = new TreeSet<>();
        String base = "";
        for (DatasetTable t : tables) {
            if (t.base()) {
                base = String.valueOf(t.tableId());
                continue;
            }
            List<String> columns = new ArrayList<>();
            t.joinColumns().forEach(c -> columns.add(c.parentColumn() + "=" + c.childColumn()));
            t.rangeConditions().forEach(c -> columns.add(c.toString()));
            columns.sort(null);
            joins.add(byAlias.get(t.parentAlias()) + ">" + t.tableId() + ":" + t.joinType() + ":" + columns);
        }
        return base + "|" + joins;
    }

    /** Every resolved field exists in the candidate under the same name, from the same table and column. */
    static boolean hasFields(Dataset candidate, Resolved resolved) {
        Map<String, Long> wantedTables = new HashMap<>();
        resolved.tables().forEach(t -> wantedTables.put(t.alias(), t.tableId()));
        for (DatasetField f : resolved.fields()) {
            Optional<DatasetField> have = candidate.field(f.name());
            if (have.isEmpty() || !have.get().column().equals(f.column()) || have.get().role() != f.role()) {
                return false;
            }
            Long haveTable = candidate.table(have.get().tableAlias()).map(DatasetTable::tableId).orElse(null);
            if (haveTable == null || !haveTable.equals(wantedTables.get(f.tableAlias()))) {
                return false;
            }
        }
        return true;
    }

    private void remember(String scope, AppUser user, long workspaceId, long datasetId) {
        if (scope == null) {
            return;
        }
        jdbc.sql("insert into ai_saved_dataset (scope, user_id, workspace_id, dataset_id) values (?, ?, ?, ?)")
                .params(scope, user.id(), workspaceId, datasetId).update();
    }

    // ---- names ------------------------------------------------------------------------------------------------

    /** {@code name}, or "name (2)", "name (3)" … when taken in the workspace (case-insensitive, as the indexes). */
    public String freeName(String table, long workspaceId, String name) {
        if (!List.of("bi_dataset", "bi_report", "bi_dashboard").contains(table)) {
            throw new IllegalArgumentException("Unknown table");
        }
        String base = name.trim().length() > MAX_NAME - 6 ? name.trim().substring(0, MAX_NAME - 6) : name.trim();
        String candidate = base;
        for (int n = 2; taken(table, workspaceId, candidate) && n < 1000; n++) {
            candidate = base + " (" + n + ")";
        }
        return candidate;
    }

    private boolean taken(String table, long workspaceId, String name) {
        return jdbc.sql("select exists (select 1 from " + table + " where workspace_id = ? and lower(name) = lower(?))")
                .params(workspaceId, name).query(Boolean.class).single();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
