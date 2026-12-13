package com.easybi.ingest.google;

import com.easybi.common.ApiException;
import com.easybi.connector.ConnectorFields;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.TestResult;
import com.easybi.connector.dialect.BigQueryDialect;
import com.easybi.ingest.ApiFetcher;
import com.easybi.ingest.RemoteReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads one BigQuery table or view through the BigQuery REST API v2 (no SDK). A table is read with
 * {@code tabledata.list}, which runs no query, costs nothing and cannot change anything; a view (or materialized or
 * external table) with one {@code jobs.query} of a SELECT that EasyBI writes from the quoted names, capped by
 * "maximum bytes billed". No SQL typed by a person is ever sent. Timestamps are read as microseconds and written as
 * UTC; nested and repeated fields become JSON text.
 */
@Component
public class BigQueryReader implements RemoteReader {

    static final String SCOPE = "https://www.googleapis.com/auth/bigquery";
    static final int PAGE_ROWS = 10_000;
    static final int PREVIEW_ROWS = 1000;
    private static final Pattern PROJECT = Pattern.compile("[A-Za-z0-9.:_-]{1,128}");
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_-]{1,1024}");
    private static final Pattern LOCATION = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GoogleHttp http;
    private final GoogleServiceAccount accounts;

    public BigQueryReader(GoogleHttp http, GoogleServiceAccount accounts) {
        this.http = http;
        this.accounts = accounts;
    }

    @Override
    public SourceKind kind() {
        return SourceKind.BIGQUERY;
    }

    @Override
    public void validate(Map<String, Object> config) {
        project(ConnectorFields.string(config, "projectId"));
        String location = ConnectorFields.string(config, "location");
        if (location != null && !LOCATION.matcher(location).matches()) {
            throw ConnectorFields.bad("'Location' may only contain letters, digits and -");
        }
    }

    /** The table to read: project (the data's, else the connection's), dataset and table, all checked. */
    record Target(String project, String dataset, String table) {
    }

    static Target target(ApiFetcher.Call call) {
        String own = ConnectorFields.string(call.request(), "project");
        String project = project(own == null || own.isBlank() ? ConnectorFields.string(call.connection(),
                "projectId") : own);
        return new Target(project, name(ConnectorFields.string(call.request(), "dataset"), "Dataset"),
                name(ConnectorFields.string(call.request(), "table"), "Table or view"));
    }

    private static String project(String value) {
        if (value == null || !PROJECT.matcher(value).matches()) {
            throw ConnectorFields.bad("'Project' must be a Google Cloud project id");
        }
        return value;
    }

    private static String name(String value, String label) {
        if (value == null || !NAME.matcher(value).matches()) {
            throw ConnectorFields.bad("'" + label + "' may only contain letters, digits, _ and -");
        }
        return value;
    }

    /** The SELECT a view is read with: names quoted by the BigQuery dialect, a fixed row cap. */
    static String select(Target t, long rows) {
        BigQueryDialect d = BigQueryDialect.INSTANCE;
        return d.limitRows("select * from " + d.quote(t.project()) + "." + d.table(t.dataset(), t.table()), rows);
    }

    @Override
    public String sourceName(ApiFetcher.Call call) {
        Target t = target(call);
        return "BigQuery " + t.project() + "." + t.dataset() + "." + t.table();
    }

    @Override
    public int fetch(ApiFetcher.Call call, int maxPages, ApiFetcher.PageHandler handler) {
        Target t = target(call);
        long maxRows = maxPages == 1 ? PREVIEW_ROWS : ConnectorFields.number(call.request(), "maxRows", 1_000_000);
        Duration timeout = timeout(call.connection());
        Instant deadline = Instant.now().plus(timeout);
        String token = accounts.token(call.secrets().get("serviceAccountKey"), SCOPE, timeout);
        String base = http.endpoints().bigquery() + "/bigquery/v2/projects/";
        JsonNode table = get(URI.create(base + encode(t.project()) + "/datasets/" + encode(t.dataset())
                + "/tables/" + encode(t.table()) + "?fields=type,schema"), token, timeout);
        boolean plain = "TABLE".equals(table.path("type").asString(""));
        JsonNode page;
        String next;
        List<JsonNode> fields = new ArrayList<>();
        String jobPath = null;
        if (plain) {
            table.path("schema").path("fields").forEach(fields::add);
            String dataPath = base + encode(t.project()) + "/datasets/" + encode(t.dataset()) + "/tables/"
                    + encode(t.table()) + "/data?formatOptions.useInt64Timestamp=true&maxResults="
                    + Math.min(PAGE_ROWS, maxRows);
            page = get(URI.create(dataPath), token, timeout);
            jobPath = dataPath;
        } else {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("query", select(t, maxRows));
            body.put("useLegacySql", false);
            body.put("maxResults", Math.min(PAGE_ROWS, maxRows));
            body.put("timeoutMs", 10_000);
            body.put("maximumBytesBilled", String.valueOf(ConnectorFields.number(call.connection(), "maxGbBilled", 10)
                    * 1_000_000_000L));
            body.put("formatOptions", Map.of("useInt64Timestamp", true));
            body.put("labels", Map.of("source", "easybi"));
            String location = ConnectorFields.string(call.connection(), "location");
            if (location != null) {
                body.put("location", location);
            }
            String own = ConnectorFields.string(call.connection(), "projectId");
            page = post(URI.create(base + encode(project(own)) + "/queries"), token, JSON.writeValueAsString(body),
                    timeout);
            String jobId = page.path("jobReference").path("jobId").asString("");
            String jobLocation = page.path("jobReference").path("location").asString(location == null ? ""
                    : location);
            jobPath = base + encode(project(own)) + "/queries/" + encode(jobId) + "?timeoutMs=10000"
                    + "&formatOptions.useInt64Timestamp=true&maxResults=" + Math.min(PAGE_ROWS, maxRows)
                    + (jobLocation.isEmpty() ? "" : "&location=" + encode(jobLocation));
            while (!page.path("jobComplete").asBoolean(true)) {
                checkDeadline(deadline);
                page = get(URI.create(jobPath), token, timeout);
            }
            page.path("schema").path("fields").forEach(fields::add);
        }
        int pages = 0;
        long read = 0;
        while (true) {
            List<Map<String, String>> records = BigQueryValues.records(fields, page.path("rows"),
                    maxRows - read);
            read += records.size();
            pages++;
            if (!handler.page(records) || pages >= maxPages || read >= maxRows) {
                break;
            }
            next = page.path("pageToken").asString(null);
            if (next == null || next.isEmpty()) {
                break;
            }
            checkDeadline(deadline);
            page = get(URI.create(jobPath + "&pageToken=" + encode(next)), token, timeout);
        }
        return pages;
    }

    private JsonNode get(URI uri, String token, Duration timeout) {
        return answer(http.get(uri, headers(token), timeout));
    }

    private JsonNode post(URI uri, String token, String body, Duration timeout) {
        Map<String, String> headers = new LinkedHashMap<>(headers(token));
        headers.put("Content-Type", "application/json");
        return answer(http.post(uri, headers, body, timeout));
    }

    private static Map<String, String> headers(String token) {
        return Map.of("Authorization", "Bearer " + token, "Accept", "application/json");
    }

    /** The JSON answer, or 502 with BigQuery's own error message (which never contains credentials). */
    static JsonNode answer(GoogleHttp.Response response) {
        JsonNode body = GoogleServiceAccount.json(response);
        if (response.status() == 200 && body != null) {
            return body;
        }
        String message = body == null ? null : body.path("error").path("message").asString(null);
        throw new ApiException(HttpStatus.BAD_GATEWAY, switch (response.status()) {
            case 401, 403 -> "BigQuery refused the service account (HTTP " + response.status() + ")";
            case 404 -> "BigQuery: not found";
            default -> "BigQuery answered HTTP " + response.status();
        } + (message == null ? "" : ": " + RemoteReader.cut(message)));
    }

    @Override
    public TestResult test(Map<String, Object> config, Map<String, String> secrets) {
        Instant start = Instant.now();
        try {
            validate(config);
            String project = ConnectorFields.string(config, "projectId");
            String token = accounts.token(secrets.get("serviceAccountKey"), SCOPE, timeout(config));
            JsonNode body = get(URI.create(http.endpoints().bigquery() + "/bigquery/v2/projects/" + encode(project)
                    + "/datasets?maxResults=50"), token, timeout(config));
            int datasets = body.path("datasets").size();
            return new TestResult(true, millis(start), "BigQuery API v2", "Connected; " + datasets
                    + (datasets == 50 ? "+" : "") + " dataset(s) visible in " + project);
        } catch (ApiException e) {
            return new TestResult(false, millis(start), null, e.getMessage());
        }
    }

    private static void checkDeadline(Instant deadline) {
        if (Instant.now().isAfter(deadline)) {
            throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "BigQuery did not finish in time; raise the "
                    + "connection's timeout or lower Max rows");
        }
    }

    private static Duration timeout(Map<String, Object> config) {
        return Duration.ofSeconds(ConnectorFields.number(config, "timeoutSeconds", 300));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static long millis(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }
}
