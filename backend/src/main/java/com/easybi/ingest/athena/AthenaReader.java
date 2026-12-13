package com.easybi.ingest.athena;

import com.easybi.common.ApiException;
import com.easybi.connector.ConnectorFields;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.TestResult;
import com.easybi.connector.dialect.TrinoDialect;
import com.easybi.ingest.ApiFetcher;
import com.easybi.ingest.RemoteReader;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.athena.AthenaClient;
import software.amazon.awssdk.services.athena.model.ColumnInfo;
import software.amazon.awssdk.services.athena.model.Datum;
import software.amazon.awssdk.services.athena.model.GetQueryResultsResponse;
import software.amazon.awssdk.services.athena.model.QueryExecutionState;
import software.amazon.awssdk.services.athena.model.QueryExecutionStatus;
import software.amazon.awssdk.services.athena.model.Row;

/**
 * Reads one Athena table or view: one SELECT that EasyBI writes from the quoted names (Trino dialect, fixed row
 * cap), started in the connection's workgroup, polled until it finishes, then read page by page. No SQL typed by a
 * person is sent. Athena writes the result to S3 (the workgroup's or the connection's result location); that is the
 * only thing a read creates. A read that runs past the timeout is stopped.
 */
@Component
public class AthenaReader implements RemoteReader {

    static final int PAGE_ROWS = 1000;
    static final int PREVIEW_ROWS = 1000;
    private static final Pattern REGION = Pattern.compile("[a-z]{2}(-[a-z]+)+-\\d{1,2}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,255}");
    private static final Pattern WORKGROUP = Pattern.compile("[A-Za-z0-9._-]{1,128}");
    private static final Pattern OUTPUT = Pattern.compile("s3://[a-z0-9][a-z0-9.-]{1,61}[a-z0-9](/[^\\s]*)?");

    private final BiFunction<Map<String, Object>, Map<String, String>, AthenaClient> clients;
    private final Duration poll;

    @Autowired
    public AthenaReader(AthenaClients clients) {
        this(clients::open, Duration.ofMillis(750));
    }

    AthenaReader(BiFunction<Map<String, Object>, Map<String, String>, AthenaClient> clients, Duration poll) {
        this.clients = clients;
        this.poll = poll;
    }

    @Override
    public SourceKind kind() {
        return SourceKind.ATHENA;
    }

    @Override
    public void validate(Map<String, Object> config) {
        region(config);
        workgroup(config);
        String output = ConnectorFields.string(config, "outputLocation");
        if (output != null && !OUTPUT.matcher(output).matches()) {
            throw ConnectorFields.bad("'Query result location' must be an s3://bucket/prefix/ location");
        }
        name(ConnectorFields.string(config, "catalog") == null ? "AwsDataCatalog"
                : ConnectorFields.string(config, "catalog"), "Data catalog");
    }

    static String region(Map<String, Object> config) {
        String region = ConnectorFields.string(config, "region");
        if (region == null || !REGION.matcher(region).matches()) {
            throw ConnectorFields.bad("'Region' must be an AWS region such as eu-west-1");
        }
        return region;
    }

    private static String workgroup(Map<String, Object> config) {
        String workgroup = ConnectorFields.string(config, "workgroup");
        String value = workgroup == null ? "primary" : workgroup;
        if (!WORKGROUP.matcher(value).matches()) {
            throw ConnectorFields.bad("'Workgroup' may only contain letters, digits, ., _ and -");
        }
        return value;
    }

    private static String name(String value, String label) {
        if (value == null || !NAME.matcher(value).matches()) {
            throw ConnectorFields.bad("'" + label + "' may only contain letters, digits, _ and -");
        }
        return value;
    }

    /** The SELECT a table is read with: names quoted by the Trino dialect, a fixed row cap. */
    static String select(String database, String table, long rows) {
        TrinoDialect d = TrinoDialect.INSTANCE;
        return d.limitRows("select * from " + d.table(database, table), rows);
    }

    @Override
    public String sourceName(ApiFetcher.Call call) {
        return "Athena " + name(ConnectorFields.string(call.request(), "database"), "Database") + "."
                + name(ConnectorFields.string(call.request(), "table"), "Table or view");
    }

    @Override
    public int fetch(ApiFetcher.Call call, int maxPages, ApiFetcher.PageHandler handler) {
        Map<String, Object> config = call.connection();
        validate(config);
        String database = name(ConnectorFields.string(call.request(), "database"), "Database");
        String table = name(ConnectorFields.string(call.request(), "table"), "Table or view");
        long maxRows = maxPages == 1 ? PREVIEW_ROWS : ConnectorFields.number(call.request(), "maxRows", 1_000_000);
        Instant deadline = Instant.now().plusSeconds(ConnectorFields.number(config, "timeoutSeconds", 300));
        try (AthenaClient athena = clients.apply(config, call.secrets())) {
            String id = athena.startQueryExecution(b -> {
                b.queryString(select(database, table, maxRows)).workGroup(workgroup(config))
                        .queryExecutionContext(c -> c.catalog(ConnectorFields.string(config, "catalog") == null
                                ? "AwsDataCatalog" : ConnectorFields.string(config, "catalog")).database(database));
                String output = ConnectorFields.string(config, "outputLocation");
                if (output != null) {
                    b.resultConfiguration(r -> r.outputLocation(output));
                }
            }).queryExecutionId();
            waitFor(athena, id, deadline);
            return read(athena, id, maxPages, maxRows, handler);
        } catch (SdkException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Athena: " + RemoteReader.cut(message(e)));
        }
    }

    private void waitFor(AthenaClient athena, String id, Instant deadline) {
        while (true) {
            QueryExecutionStatus status = athena.getQueryExecution(b -> b.queryExecutionId(id)).queryExecution()
                    .status();
            QueryExecutionState state = status.state();
            if (state == QueryExecutionState.SUCCEEDED) {
                return;
            }
            if (state == QueryExecutionState.FAILED || state == QueryExecutionState.CANCELLED) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Athena: the query " + state.toString().toLowerCase()
                        + (status.stateChangeReason() == null ? ""
                        : ": " + RemoteReader.cut(status.stateChangeReason())));
            }
            if (Instant.now().isAfter(deadline)) {
                athena.stopQueryExecution(b -> b.queryExecutionId(id));
                throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "Athena did not finish in time; the query was "
                        + "stopped. Raise the connection's timeout or lower Max rows");
            }
            try {
                Thread.sleep(poll.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                athena.stopQueryExecution(b -> b.queryExecutionId(id));
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted");
            }
        }
    }

    /** Result pages as records; the first row of the first page repeats the column names and is skipped. */
    private static int read(AthenaClient athena, String id, int maxPages, long maxRows,
                            ApiFetcher.PageHandler handler) {
        String token = null;
        List<String> names = null;
        int pages = 0;
        long read = 0;
        do {
            String next = token;
            GetQueryResultsResponse page = athena.getQueryResults(b -> b.queryExecutionId(id)
                    .maxResults(PAGE_ROWS).nextToken(next));
            List<ColumnInfo> columns = page.resultSet().resultSetMetadata().columnInfo();
            if (names == null) {
                names = columns.stream().map(ColumnInfo::name).toList();
            }
            List<Row> rows = page.resultSet().rows();
            List<Map<String, String>> records = new ArrayList<>();
            for (int r = pages == 0 ? 1 : 0; r < rows.size() && read + records.size() < maxRows; r++) {
                List<Datum> data = rows.get(r).data();
                Map<String, String> record = new LinkedHashMap<>();
                for (int i = 0; i < names.size(); i++) {
                    String raw = i < data.size() ? data.get(i).varCharValue() : null;
                    record.put(names.get(i), value(raw, columns.get(i).type()));
                }
                records.add(record);
            }
            read += records.size();
            pages++;
            if (!handler.page(records)) {
                break;
            }
            token = page.nextToken();
        } while (token != null && pages < maxPages && read < maxRows);
        return pages;
    }

    /** Athena's text of a value; timestamps as ISO ({@code 2026-05-14 10:30:00.000} becomes {@code ...T10:30}). */
    static String value(String raw, String type) {
        if (raw == null) {
            return null;
        }
        if (type != null && type.startsWith("timestamp") && raw.length() > 10 && raw.charAt(10) == ' ') {
            String iso = raw.substring(0, 10) + 'T' + raw.substring(11);
            int zone = iso.indexOf(' ');
            return zone > 0 ? iso.substring(0, zone) : iso;
        }
        return raw;
    }

    @Override
    public TestResult test(Map<String, Object> config, Map<String, String> secrets) {
        Instant start = Instant.now();
        try {
            validate(config);
            try (AthenaClient athena = clients.apply(config, secrets)) {
                String workgroup = workgroup(config);
                String state = athena.getWorkGroup(b -> b.workGroup(workgroup)).workGroup().stateAsString();
                return new TestResult(true, millis(start), "Amazon Athena", "Connected; workgroup " + workgroup
                        + " is " + state);
            }
        } catch (ApiException e) {
            return new TestResult(false, millis(start), null, e.getMessage());
        } catch (SdkException e) {
            return new TestResult(false, millis(start), null, "Athena: " + RemoteReader.cut(message(e)));
        }
    }

    /** The SDK's message without request ids; AWS error messages never contain the secret key. */
    static String message(SdkException e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        int details = message.indexOf(" (Service:");
        return details > 0 ? message.substring(0, details) : message;
    }

    private static long millis(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }
}
