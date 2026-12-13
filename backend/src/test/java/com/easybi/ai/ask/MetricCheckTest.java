package com.easybi.ai.ask;

import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.ask.MetricCheck.Gate;
import com.easybi.ai.ask.MetricCheck.Metric;
import com.easybi.dataset.DatasetApi.CalculatedFieldRequest;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.glossary.GlossaryLookup.MatchedTerm;
import com.easybi.glossary.GlossaryLookup.Semantics;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.CalculatedField;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetricCheckTest {

    private static final long RECEIVABLES = 10;
    private static final long WORK_ORDERS = 20;
    private static final Metric RECEIVABLE = new Metric("Receivables", RECEIVABLES, "public.receivables",
            "SUM([amount])", "[void] = false");

    private static FieldRequest field(String name, String alias, String column, Aggregation aggregation) {
        return new FieldRequest(name, alias, column, name, null,
                aggregation == null ? FieldRole.DIMENSION : FieldRole.MEASURE, aggregation, null);
    }

    private static DatasetRequest dataset(List<FieldRequest> fields, List<CalculatedFieldRequest> formulas) {
        return new DatasetRequest(1L, "d", null, List.of(new TableRequest("wo", WORK_ORDERS, null, null, null, null),
                new TableRequest("r", RECEIVABLES, "wo", null, null, null)), fields, formulas);
    }

    private static QueryDefinition query(List<Measure> measures, List<Filter> filters, List<CalculatedField> calcs) {
        return new QueryDefinition(null, List.of(new Dimension("state", null)), measures, filters, List.of(), null,
                calcs, List.of(), null);
    }

    private static final List<FieldRequest> FIELDS = List.of(field("state", "wo", "state", null),
            field("receivable", "r", "amount", Aggregation.SUM), field("invoice_total", "wo", "invoice_total",
                    Aggregation.SUM), field("is_void", "r", "void", null));

    @Test
    void aPlainMeasureOnTheMetricsColumnWithItsConditionAsAFilterComputesIt() {
        QueryDefinition q = query(List.of(new Measure("receivable", Aggregation.SUM, null)),
                List.of(new Filter("is_void", QueryDefinition.Operator.EQ, List.of(false))), List.of());
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), dataset(FIELDS, List.of()), q)).isEmpty();
        // The field's own aggregation counts when the measure leaves it out.
        QueryDefinition implicit = query(List.of(new Measure("receivable", null, null)),
                List.of(new Filter("is_void", QueryDefinition.Operator.EQ, List.of(false))), List.of());
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), dataset(FIELDS, List.of()), implicit)).isEmpty();
    }

    @Test
    void aFormulaThatWrapsTheMeasureInItsConditionComputesIt() {
        QueryDefinition q = query(List.of(new Measure("open_receivable", null, null)), List.of(),
                List.of(new CalculatedField("open_receivable", "SUM(IF([is_void] = false, [receivable], 0))", null,
                        null)));
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), dataset(FIELDS, List.of()), q)).isEmpty();
        // Through a dataset formula that uses another formula.
        DatasetRequest nested = dataset(FIELDS, List.of(new CalculatedFieldRequest("valid", null, null,
                "IF([is_void] = false, [receivable], 0)", FieldRole.DIMENSION, null, null)));
        QueryDefinition viaNested = query(List.of(new Measure("total", null, null)), List.of(),
                List.of(new CalculatedField("total", "SUM([valid])", null, null)));
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), nested, viaNested)).isEmpty();
    }

    @Test
    void anotherColumnAnotherAggregateAMissingConditionOrAMissingTableIsAMiss() {
        Filter notVoid = new Filter("is_void", QueryDefinition.Operator.EQ, List.of(false));
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), dataset(FIELDS, List.of()),
                query(List.of(new Measure("invoice_total", Aggregation.SUM, null)), List.of(notVoid), List.of())))
                .as("the work order's invoice column").containsExactly(RECEIVABLE);
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), dataset(FIELDS, List.of()),
                query(List.of(new Measure("receivable", Aggregation.AVG, null)), List.of(notVoid), List.of())))
                .as("another aggregate").containsExactly(RECEIVABLE);
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), dataset(FIELDS, List.of()),
                query(List.of(new Measure("receivable", Aggregation.SUM, null)), List.of(), List.of())))
                .as("the condition left out").containsExactly(RECEIVABLE);
        DatasetRequest noReceivables = new DatasetRequest(1L, "d", null,
                List.of(new TableRequest("wo", WORK_ORDERS, null, null, null, null)),
                List.of(field("state", "wo", "state", null)), List.of());
        assertThat(MetricCheck.missed(List.of(RECEIVABLE), noReceivables,
                query(List.of(new Measure(null, Aggregation.COUNT, null)), List.of(), List.of())))
                .as("the metric's table is not in the dataset").containsExactly(RECEIVABLE);
    }

    @Test
    void aCountingMetricWithoutColumnsNeedsItsTableAndACount() {
        Metric workOrders = new Metric("Work order count", WORK_ORDERS, "public.wo", "COUNT()", null);
        QueryDefinition count = query(List.of(new Measure(null, Aggregation.COUNT, null)), List.of(), List.of());
        assertThat(MetricCheck.missed(List.of(workOrders), dataset(FIELDS, List.of()), count)).isEmpty();
        QueryDefinition sum = query(List.of(new Measure("invoice_total", Aggregation.SUM, null)), List.of(),
                List.of());
        assertThat(MetricCheck.missed(List.of(workOrders), dataset(FIELDS, List.of()), sum)).hasSize(1);
    }

    @Test
    void onlyMetricTermsWithARuleOnAnActiveTableAreChecked() {
        MatchedTerm metric = new MatchedTerm(1, "k", "Receivables", "d", "receivables", List.of(), List.of(),
                new Semantics("METRIC", RECEIVABLES, "public.receivables", " SUM([amount]) ", " ", null, List.of()));
        MatchedTerm noTable = new MatchedTerm(2, "k", "Payables", "d", "payables", List.of(), List.of(),
                new Semantics("METRIC", null, null, null, null, null, List.of()));
        MatchedTerm concept = new MatchedTerm(3, "k", "Client", "d", "client", List.of(), List.of(),
                new Semantics("CONCEPT", 5L, "public.clients", null, null, null, List.of()));
        MatchedTerm plain = new MatchedTerm(4, "k", "Region", "d", "region", List.of(), List.of());
        assertThat(MetricCheck.metrics(List.of(metric, noTable, concept, plain)))
                .containsExactly(new Metric("Receivables", RECEIVABLES, "public.receivables", "SUM([amount])",
                        null));
        assertThat(MetricCheck.metrics(null)).isEmpty();
    }

    @Test
    void theGateSendsTheFirstMissBackWithTheDefinitionAndThenOnlyWarns() {
        Gate gate = new Gate(List.of(RECEIVABLE));
        QueryDefinition wrong = query(List.of(new Measure("invoice_total", Aggregation.SUM, null)), List.of(),
                List.of());
        assertThatThrownBy(() -> gate.check(dataset(FIELDS, List.of()), wrong)).isInstanceOf(Invalid.class)
                .hasMessageContaining("\"Receivables\" is SUM([amount]) over public.receivables, only rows where "
                        + "[void] = false");
        assertThat(gate.check(dataset(FIELDS, List.of()), wrong)).singleElement().asString()
                .startsWith("This answer does not compute \"Receivables\"");
        assertThat(Gate.NONE.check(dataset(FIELDS, List.of()), wrong)).isEmpty();
    }

    @Test
    void aMetricsTableIsAddedToTheChosenTablesWhenThePickLeftItOut() {
        CatalogRetriever.Candidate a = new CatalogRetriever.Candidate(1, "s", "a", "TABLE", null, null, null, 1L, 1);
        CatalogRetriever.Candidate b = new CatalogRetriever.Candidate(2, "s", "b", "TABLE", null, null, null, 1L, 1);
        CatalogRetriever.Candidate c = new CatalogRetriever.Candidate(3, "s", "c", "TABLE", null, null, null, 1L, 1);
        assertThat(AskService.withTables(List.of(a), List.of(a, b, c), java.util.Set.of(3L, 1L, 9L)))
                .containsExactly(a, c);
        assertThat(AskService.withTables(List.of(a), List.of(a, b, c), java.util.Set.of())).containsExactly(a);
    }
}
