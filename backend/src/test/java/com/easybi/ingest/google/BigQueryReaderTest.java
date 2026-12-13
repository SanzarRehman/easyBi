package com.easybi.ingest.google;

import com.easybi.common.ApiException;
import com.easybi.connector.TestResult;
import com.easybi.ingest.ApiFetcher;
import com.easybi.ingest.google.GoogleStub.Answer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** BigQuery's REST API v2 against a local stub: tables by tabledata.list, views by one capped query job. */
class BigQueryReaderTest {

    private static final String TABLES = "/bigquery/v2/projects/data-proj/datasets/sales/tables/";
    private static final String SCHEMA = "\"schema\":{\"fields\":[{\"name\":\"id\",\"type\":\"INTEGER\"},"
            + "{\"name\":\"at\",\"type\":\"TIMESTAMP\"},{\"name\":\"tags\",\"type\":\"STRING\",\"mode\":\"REPEATED\"},"
            + "{\"name\":\"addr\",\"type\":\"RECORD\"}]}";

    private GoogleStub stub;
    private BigQueryReader reader;
    private final Map<String, String> secrets = Map.of("serviceAccountKey", TestKeys.serviceAccountJson());

    @BeforeEach
    void start() throws Exception {
        stub = new GoogleStub();
        GoogleHttp http = stub.http();
        reader = new BigQueryReader(http, new GoogleServiceAccount(http));
        stub.on("/token", Answer.json("{\"access_token\":\"tok\",\"expires_in\":3600}"));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private static Map<String, Object> connection() {
        return new HashMap<>(Map.of("projectId", "bill-proj", "location", "EU", "maxGbBilled", 2L,
                "timeoutSeconds", 30L));
    }

    private static ApiFetcher.Call call(String table) {
        return new ApiFetcher.Call(connection(), Map.of("serviceAccountKey", TestKeys.serviceAccountJson()),
                Map.of("project", "data-proj", "dataset", "sales", "table", table, "maxRows", 3L));
    }

    private List<Map<String, String>> readAll(ApiFetcher.Call call, int maxPages) {
        List<Map<String, String>> all = new ArrayList<>();
        reader.fetch(call, maxPages, page -> all.addAll(page));
        return all;
    }

    @Test
    void aTableIsListedPageByPageWithoutAQuery() {
        stub.on(TABLES + "orders?fields", Answer.json("{\"type\":\"TABLE\"," + SCHEMA + "}"));
        stub.on(TABLES + "orders/data?", r -> r.target().contains("pageToken=p2")
                ? Answer.json("{\"rows\":[{\"f\":[{\"v\":\"3\"},{\"v\":null},{\"v\":[]},{\"v\":null}]},"
                        + "{\"f\":[{\"v\":\"4\"},{\"v\":null},{\"v\":[]},{\"v\":null}]}]}")
                : Answer.json("{\"pageToken\":\"p2\",\"rows\":[{\"f\":[{\"v\":\"1\"},{\"v\":\"1767312000123456\"},"
                        + "{\"v\":[{\"v\":\"a\"},{\"v\":\"b\"}]},{\"v\":{\"f\":[{\"v\":\"Main St\"},{\"v\":\"9\"}]}}]},"
                        + "{\"f\":[{\"v\":\"2\"},{\"v\":\"-1000000\"},{\"v\":[]},{\"v\":null}]}]}"));
        List<Map<String, String>> rows = readAll(call("orders"), 100);
        assertThat(rows).extracting(r -> r.get("id")).containsExactly("1", "2", "3");
        assertThat(rows.getFirst()).containsEntry("at", "2026-01-02T00:00:00.123456")
                .containsEntry("tags", "[\"a\",\"b\"]").containsEntry("addr", "[\"Main St\",\"9\"]");
        assertThat(rows.get(1)).containsEntry("at", "1969-12-31T23:59:59").containsEntry("addr", null);
        assertThat(stub.requestsTo("/bigquery/v2/projects/bill-proj/queries")).as("no query job").isEmpty();
        List<GoogleStub.Request> data = stub.requestsTo(TABLES + "orders/data");
        assertThat(data).hasSize(2);
        assertThat(data.getFirst().target()).endsWith("/data?formatOptions.useInt64Timestamp=true&maxResults=3");
        assertThat(data.getFirst().header("Authorization")).isEqualTo("Bearer tok");
        assertThat(reader.sourceName(call("orders"))).isEqualTo("BigQuery data-proj.sales.orders");
    }

    @Test
    void aViewIsReadByOneCappedQueryJobThatEasyBiWrites() {
        stub.on(TABLES + "v_orders?fields", Answer.json("{\"type\":\"VIEW\"," + SCHEMA + "}"));
        stub.on("/bigquery/v2/projects/bill-proj/queries", r -> r.method().equals("POST")
                ? Answer.json("{\"jobComplete\":false,\"jobReference\":{\"jobId\":\"job_1\",\"location\":\"EU\"}}")
                : Answer.json("{\"jobComplete\":true," + SCHEMA + ",\"rows\":[{\"f\":[{\"v\":\"7\"},{\"v\":null},"
                        + "{\"v\":[]},{\"v\":null}]}]}"));
        List<Map<String, String>> rows = readAll(call("v_orders"), 100);
        assertThat(rows).singleElement().satisfies(r -> assertThat(r).containsEntry("id", "7"));
        GoogleStub.Request job = stub.requestsTo("/bigquery/v2/projects/bill-proj/queries").getFirst();
        assertThat(job.method()).isEqualTo("POST");
        assertThat(job.body()).contains("\"query\":\"select * from `data-proj`.`sales`.`v_orders` limit 3\"")
                .contains("\"useLegacySql\":false").contains("\"maximumBytesBilled\":\"2000000000\"")
                .contains("\"location\":\"EU\"").contains("\"labels\":{\"source\":\"easybi\"}");
        assertThat(stub.requestsTo("/bigquery/v2/projects/bill-proj/queries/job_1").getFirst().target())
                .contains("location=EU").contains("maxResults=3");

        AtomicInteger pages = new AtomicInteger();
        reader.fetch(call("v_orders"), 1, page -> pages.incrementAndGet() > 0);
        assertThat(stub.requestsTo("/bigquery/v2/projects/bill-proj/queries").get(2).body())
                .as("a preview reads at most 1000 rows").contains("limit 1000");
        assertThat(pages).hasValue(1);
    }

    @Test
    void namesAreCheckedSoNoSettingBecomesSql() {
        assertThatThrownBy(() -> BigQueryReader.target(new ApiFetcher.Call(connection(), secrets,
                Map.of("dataset", "sales`; drop", "table", "t")))).hasMessageContaining("Dataset");
        assertThatThrownBy(() -> BigQueryReader.target(new ApiFetcher.Call(connection(), secrets,
                Map.of("dataset", "sales", "table", "a.b")))).hasMessageContaining("Table or view");
        assertThatThrownBy(() -> reader.validate(Map.of("projectId", "x/../y"))).hasMessageContaining("Project");
        assertThatThrownBy(() -> reader.validate(Map.of("projectId", "p", "location", "EU&x=1")))
                .hasMessageContaining("Location");
        BigQueryReader.Target own = BigQueryReader.target(new ApiFetcher.Call(connection(), secrets,
                Map.of("dataset", "sales", "table", "orders")));
        assertThat(own.project()).isEqualTo("bill-proj");
        assertThat(BigQueryReader.select(own, 10)).isEqualTo("select * from `bill-proj`.`sales`.`orders` limit 10");
    }

    @Test
    void testListsDatasetsAndErrorsCarryBigQuerysMessage() {
        stub.on("/bigquery/v2/projects/bill-proj/datasets?", Answer.json("{\"datasets\":[{},{}]}"));
        TestResult ok = reader.test(connection(), secrets);
        assertThat(ok.ok()).isTrue();
        assertThat(ok.message()).isEqualTo("Connected; 2 dataset(s) visible in bill-proj");

        stub.on("/bigquery/v2/projects/bill-proj/datasets?", Answer.of(403, "application/json",
                "{\"error\":{\"message\":\"Access Denied: Project bill-proj\"}}"));
        TestResult denied = reader.test(connection(), secrets);
        assertThat(denied.ok()).isFalse();
        assertThat(denied.message()).isEqualTo("BigQuery refused the service account (HTTP 403): Access Denied: "
                + "Project bill-proj");

        stub.on(TABLES + "gone?fields", Answer.of(404, "application/json",
                "{\"error\":{\"message\":\"Not found: Table data-proj:sales.gone\"}}"));
        assertThatThrownBy(() -> readAll(call("gone"), 1)).isInstanceOf(ApiException.class)
                .hasMessage("BigQuery: not found: Not found: Table data-proj:sales.gone");
    }
}
