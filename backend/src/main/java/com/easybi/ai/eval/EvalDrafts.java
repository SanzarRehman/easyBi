package com.easybi.ai.eval;

import com.easybi.ai.eval.DraftShape.FieldRef;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryService;
import com.easybi.query.QueryService.Origin;
import com.easybi.query.QueryService.PlanCache;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Turns an Ask draft into something the eval can score and run: the dataset behind it (an existing one, or the
 * proposed one resolved exactly as Ask resolved it), its {@link DraftShape}, and the rows of its query. A proposed
 * dataset is never saved: its query is compiled with the caller's row and column security and run read-only
 * against the source, like a saved dataset's, and audited as {@code AI_EVAL_QUERY}.
 */
@Component
public class EvalDrafts {

    /** Rows read at most: the query's own limit applies below this. */
    static final int RUN_ROWS = 10_000;

    private final DatasetService datasets;
    private final DatasetResolver resolver;
    private final QueryService queries;
    private final Clock clock;

    public EvalDrafts(DatasetService datasets, DatasetResolver resolver, QueryService queries, Clock clock) {
        this.datasets = datasets;
        this.resolver = resolver;
        this.queries = queries;
        this.clock = clock;
    }

    public Dataset existing(AppUser user, long datasetId) {
        return datasets.readable(user, datasetId).dataset();
    }

    /** The proposed dataset as Ask resolved it (id 0, never saved). */
    public Dataset proposed(AppUser user, long workspaceId, DatasetRequest proposal) {
        Resolved r = resolver.resolve(proposal);
        OffsetDateTime now = OffsetDateTime.now(clock);
        return new Dataset(0, workspaceId, proposal.name(), proposal.description(), Status.DRAFT, 0, r.tables(),
                r.fields(), user.username(), now, user.username(), now, null, null, r.calculatedFields());
    }

    /** The dataset's tables and the source columns behind each field. */
    public static DraftShape shape(Dataset dataset) {
        Map<String, String> tableOfAlias = new HashMap<>();
        List<String> tables = new ArrayList<>();
        for (DatasetTable t : dataset.tables()) {
            tableOfAlias.put(t.alias(), t.qualifiedName());
            tables.add(t.qualifiedName());
        }
        DraftShape.Builder shape = new DraftShape.Builder(tables);
        for (DatasetField f : dataset.fields()) {
            String table = tableOfAlias.get(f.tableAlias());
            if (table != null) {
                shape.field(f.name(), f.label(), FieldRef.column(table + "." + f.column(), f.aggregation()));
            }
        }
        for (CalculatedField c : dataset.calculatedFields()) {
            shape.field(c.name(), c.label(), FieldRef.formula(c.expression(), c.aggregation()));
        }
        return shape.build();
    }

    /** Runs the draft's query as the caller and returns its rows (at most the query's limit). */
    public List<List<Object>> run(AppUser user, Dataset dataset, QueryDefinition query) {
        if (dataset.id() > 0) {
            return queries.execute(user, dataset, query, Origin.AD_HOC, new PlanCache(user)).rows();
        }
        return queries.preview(user, dataset, query, RUN_ROWS, "AI_EVAL_QUERY").rows();
    }
}
