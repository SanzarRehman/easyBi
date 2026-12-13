package com.easybi.ingest.athena;

import com.easybi.common.ApiException;
import com.easybi.connector.TestResult;
import com.easybi.ingest.ApiFetcher;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.athena.AthenaClient;
import software.amazon.awssdk.services.athena.model.AthenaException;
import software.amazon.awssdk.services.athena.model.ColumnInfo;
import software.amazon.awssdk.services.athena.model.Datum;
import software.amazon.awssdk.services.athena.model.GetQueryExecutionRequest;
import software.amazon.awssdk.services.athena.model.GetQueryExecutionResponse;
import software.amazon.awssdk.services.athena.model.GetQueryResultsRequest;
import software.amazon.awssdk.services.athena.model.GetQueryResultsResponse;
import software.amazon.awssdk.services.athena.model.GetWorkGroupRequest;
import software.amazon.awssdk.services.athena.model.GetWorkGroupResponse;
import software.amazon.awssdk.services.athena.model.QueryExecutionState;
import software.amazon.awssdk.services.athena.model.Row;
import software.amazon.awssdk.services.athena.model.StartQueryExecutionRequest;
import software.amazon.awssdk.services.athena.model.StartQueryExecutionResponse;
import software.amazon.awssdk.services.athena.model.StopQueryExecutionRequest;
import software.amazon.awssdk.services.athena.model.StopQueryExecutionResponse;
import software.amazon.awssdk.services.athena.model.WorkGroupState;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Athena with a fake client (no AWS call): the query EasyBI starts, polling, paging, timeouts and errors. */
class AthenaReaderTest {

    /** Records the requests and answers from queued states and result pages. */
    static final class FakeAthena implements AthenaClient {
        final List<Object> requests = new ArrayList<>();
        final LinkedList<QueryExecutionState> states = new LinkedList<>();
        final LinkedList<GetQueryResultsResponse> pages = new LinkedList<>();
        boolean closed;

        @Override
        public StartQueryExecutionResponse startQueryExecution(StartQueryExecutionRequest request) {
            requests.add(request);
            return StartQueryExecutionResponse.builder().queryExecutionId("q-1").build();
        }

        @Override
        public GetQueryExecutionResponse getQueryExecution(GetQueryExecutionRequest request) {
            requests.add(request);
            QueryExecutionState state = states.size() > 1 ? states.removeFirst() : states.getFirst();
            return GetQueryExecutionResponse.builder().queryExecution(q -> q.queryExecutionId("q-1")
                    .status(s -> s.state(state).stateChangeReason(state == QueryExecutionState.FAILED
                            ? "TABLE_NOT_FOUND: line 1:15: Table 'x' does not exist" : null))).build();
        }

        @Override
        public GetQueryResultsResponse getQueryResults(GetQueryResultsRequest request) {
            requests.add(request);
            return pages.removeFirst();
        }

        @Override
        public StopQueryExecutionResponse stopQueryExecution(StopQueryExecutionRequest request) {
            requests.add(request);
            return StopQueryExecutionResponse.builder().build();
        }

        @Override
        public GetWorkGroupResponse getWorkGroup(GetWorkGroupRequest request) {
            requests.add(request);
            return GetWorkGroupResponse.builder().workGroup(w -> w.name(request.workGroup())
                    .state(WorkGroupState.ENABLED)).build();
        }

        @Override
        public String serviceName() {
            return "athena";
        }

        @Override
        public void close() {
            closed = true;
        }

        <T> List<T> of(Class<T> type) {
            return requests.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    private static final List<ColumnInfo> COLUMNS = List.of(ColumnInfo.builder().name("id").type("integer").build(),
            ColumnInfo.builder().name("at").type("timestamp").build(),
            ColumnInfo.builder().name("note").type("varchar").build());

    private static GetQueryResultsResponse page(String next, List<List<String>> rows) {
        List<Row> out = new ArrayList<>();
        for (List<String> row : rows) {
            out.add(Row.builder().data(row.stream().map(v -> Datum.builder().varCharValue(v).build()).toList())
                    .build());
        }
        return GetQueryResultsResponse.builder().nextToken(next).resultSet(r -> r.rows(out)
                .resultSetMetadata(m -> m.columnInfo(COLUMNS))).build();
    }

    private final FakeAthena fake = new FakeAthena();
    private final AthenaReader reader = new AthenaReader((config, secrets) -> fake, Duration.ZERO);

    private static Map<String, Object> config() {
        return new HashMap<>(Map.of("region", "eu-west-1", "workgroup", "analysts", "outputLocation",
                "s3://easybi-results/athena/", "catalog", "AwsDataCatalog", "credentials", "ACCESS_KEY",
                "accessKeyId", "AKIAFAKE", "timeoutSeconds", 60L));
    }

    private static ApiFetcher.Call call(Map<String, Object> config, long maxRows) {
        return new ApiFetcher.Call(config, Map.of("secretAccessKey", "fake-secret"),
                Map.of("database", "sales", "table", "orders", "maxRows", maxRows));
    }

    @Test
    void readsTheCappedSelectPageByPageWithoutTheHeaderRow() {
        fake.states.addAll(List.of(QueryExecutionState.QUEUED, QueryExecutionState.RUNNING,
                QueryExecutionState.SUCCEEDED));
        fake.pages.add(page("t2", List.of(List.of("id", "at", "note"), List.of("1", "2026-05-14 10:30:00.000",
                "a"), List.of("2", "2026-05-14 10:30:00.000 UTC", "b"))));
        fake.pages.add(page(null, List.of(List.of("3", "2026-05-15 00:00:00.000", "c"))));
        List<Map<String, String>> rows = new ArrayList<>();
        int pages = reader.fetch(call(config(), 10), 100, page -> rows.addAll(page));
        assertThat(pages).isEqualTo(2);
        assertThat(rows).extracting(r -> r.get("id")).containsExactly("1", "2", "3");
        assertThat(rows.getFirst()).containsEntry("at", "2026-05-14T10:30:00.000").containsEntry("note", "a");
        assertThat(rows.get(1)).containsEntry("at", "2026-05-14T10:30:00.000");

        StartQueryExecutionRequest start = fake.of(StartQueryExecutionRequest.class).getFirst();
        assertThat(start.queryString()).isEqualTo("select * from \"sales\".\"orders\" limit 10");
        assertThat(start.workGroup()).isEqualTo("analysts");
        assertThat(start.queryExecutionContext().catalog()).isEqualTo("AwsDataCatalog");
        assertThat(start.queryExecutionContext().database()).isEqualTo("sales");
        assertThat(start.resultConfiguration().outputLocation()).isEqualTo("s3://easybi-results/athena/");
        assertThat(fake.of(GetQueryExecutionRequest.class)).hasSize(3);
        assertThat(fake.of(GetQueryResultsRequest.class)).extracting(GetQueryResultsRequest::nextToken)
                .containsExactly(null, "t2");
        assertThat(fake.closed).isTrue();
        assertThat(reader.sourceName(call(config(), 10))).isEqualTo("Athena sales.orders");
    }

    @Test
    void maxRowsAndPreviewsStopEarly() {
        fake.states.add(QueryExecutionState.SUCCEEDED);
        fake.pages.add(page("t2", List.of(List.of("id", "at", "note"), List.of("1", "", "a"), List.of("2", "", "b"))));
        List<Map<String, String>> rows = new ArrayList<>();
        reader.fetch(call(config(), 1), 100, page -> rows.addAll(page));
        assertThat(rows).hasSize(1);
        assertThat(fake.of(GetQueryResultsRequest.class)).hasSize(1);

        fake.pages.add(page("t2", List.of(List.of("id", "at", "note"))));
        reader.fetch(call(config(), 5), 1, page -> true);
        assertThat(fake.of(StartQueryExecutionRequest.class).get(1).queryString()).endsWith("limit 1000");
    }

    @Test
    void failuresAndTimeoutsAreExplainedAndTheQueryIsStopped() {
        fake.states.add(QueryExecutionState.FAILED);
        assertThatThrownBy(() -> reader.fetch(call(config(), 10), 10, page -> true))
                .isInstanceOf(ApiException.class)
                .hasMessage("Athena: the query failed: TABLE_NOT_FOUND: line 1:15: Table 'x' does not exist");

        FakeAthena slow = new FakeAthena();
        slow.states.add(QueryExecutionState.RUNNING);
        Map<String, Object> config = config();
        config.put("timeoutSeconds", 0L);
        AthenaReader impatient = new AthenaReader((c, s) -> slow, Duration.ofMillis(5));
        assertThatThrownBy(() -> impatient.fetch(call(config, 10), 10, page -> true))
                .hasMessageContaining("did not finish in time");
        assertThat(slow.of(StopQueryExecutionRequest.class)).singleElement()
                .satisfies(r -> assertThat(r.queryExecutionId()).isEqualTo("q-1"));

        AthenaReader denied = new AthenaReader((c, s) -> {
            throw AthenaException.builder().message("User is not authorized (Service: Athena, Status Code: 400, "
                    + "Request ID: abc)").awsErrorDetails(AwsErrorDetails.builder().errorCode("AccessDenied")
                    .build()).build();
        }, Duration.ZERO);
        assertThatThrownBy(() -> denied.fetch(call(config(), 10), 10, page -> true))
                .hasMessage("Athena: User is not authorized");
        TestResult test = denied.test(config(), Map.of());
        assertThat(test.ok()).isFalse();
        assertThat(test.message()).isEqualTo("Athena: User is not authorized");
    }

    @Test
    void settingsAreCheckedAndTheTestReadsTheWorkgroup() {
        TestResult ok = reader.test(config(), Map.of("secretAccessKey", "fake-secret"));
        assertThat(ok.ok()).isTrue();
        assertThat(ok.message()).isEqualTo("Connected; workgroup analysts is ENABLED");

        for (Map.Entry<String, Object> bad : List.of(Map.entry("region", (Object) "eu-west-1.evil.example"),
                Map.entry("workgroup", (Object) "a b"), Map.entry("outputLocation", (Object) "https://bucket/x"),
                Map.entry("catalog", (Object) "cat\"alog"))) {
            Map<String, Object> config = config();
            config.put(bad.getKey(), bad.getValue());
            assertThatThrownBy(() -> reader.validate(config)).as(bad.getKey()).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> reader.fetch(new ApiFetcher.Call(config(), Map.of(), Map.of("database",
                "sales\"; drop", "table", "t")), 1, page -> true)).hasMessageContaining("Database");
        assertThat(AthenaReader.value(null, "varchar")).isNull();
        assertThat(AthenaReader.value("2026-01-02", "date")).isEqualTo("2026-01-02");
    }

    @Test
    void theServersOwnAwsIdentityIsRefusedUnlessAllowed() {
        Map<String, Object> chain = Map.of("region", "eu-west-1", "credentials", "DEFAULT_CHAIN");
        assertThatThrownBy(() -> new AthenaClients(false).credentials(chain, Map.of()))
                .hasMessageContaining("allow-default-credentials");
        assertThatThrownBy(() -> new AthenaClients(false).credentials(Map.of("accessKeyId", "AKIAFAKE"), Map.of()))
                .hasMessageContaining("Secret access key");
        assertThat(new AthenaClients(false).credentials(Map.of("accessKeyId", "AKIAFAKE"),
                Map.of("secretAccessKey", "fake-secret"))).isInstanceOf(StaticCredentialsProvider.class);
        try (AthenaClient client = new AthenaClients(false).open(config(), Map.of("secretAccessKey",
                "fake-secret"))) {
            assertThat(client.serviceName()).isEqualTo("athena");
        }
    }
}
