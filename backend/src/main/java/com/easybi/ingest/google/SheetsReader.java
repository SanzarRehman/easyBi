package com.easybi.ingest.google;

import com.easybi.common.ApiException;
import com.easybi.connector.ConnectorFields;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.TestResult;
import com.easybi.ingest.ApiFetcher;
import com.easybi.ingest.RemoteReader;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Reads one tab of a Google spreadsheet: the CSV export for sheets shared by link, the Sheets API v4 values for a
 * service account. Only {@code docs.google.com} and {@code sheets.googleapis.com} are called (see
 * {@link GoogleHttp}); the spreadsheet is named by its id, which is taken from the URL and checked, so a setting can
 * never become another URL.
 */
@Component
public class SheetsReader implements RemoteReader {

    static final String SCOPE = "https://www.googleapis.com/auth/spreadsheets.readonly";
    static final int PAGE_ROWS = 5000;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{20,128}");
    private static final Pattern PATH = Pattern.compile("/spreadsheets/d/([A-Za-z0-9_-]{20,128})(/.*)?");
    private static final Pattern GID = Pattern.compile("(?:^|[?#&])gid=(\\d{1,10})");

    private final GoogleHttp http;
    private final GoogleServiceAccount accounts;

    public SheetsReader(GoogleHttp http, GoogleServiceAccount accounts) {
        this.http = http;
        this.accounts = accounts;
    }

    /** The spreadsheet id and the tab id (gid) named in the URL, if any. */
    record SheetRef(String id, Long gid) {
    }

    @Override
    public SourceKind kind() {
        return SourceKind.GOOGLE_SHEETS;
    }

    @Override
    public void validate(Map<String, Object> config) {
        ref(config);
    }

    /** Accepts a bare spreadsheet id or an https URL on docs.google.com; 400 otherwise. */
    static SheetRef ref(Map<String, Object> config) {
        String value = ConnectorFields.string(config, "spreadsheetUrl");
        String text = value == null ? "" : value.trim();
        if (ID.matcher(text).matches()) {
            return new SheetRef(text, null);
        }
        URI uri;
        try {
            uri = URI.create(text);
        } catch (IllegalArgumentException e) {
            throw invalidUrl();
        }
        Matcher path = uri.getRawPath() == null ? null : PATH.matcher(uri.getRawPath());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"docs.google.com".equalsIgnoreCase(uri.getHost())
                || uri.getPort() != -1 || uri.getRawUserInfo() != null || path == null || !path.matches()) {
            throw invalidUrl();
        }
        String rest = (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())
                + (uri.getRawFragment() == null ? "" : "#" + uri.getRawFragment());
        Matcher gid = GID.matcher(rest);
        return new SheetRef(path.group(1), gid.find() ? Long.parseLong(gid.group(1)) : null);
    }

    private static ApiException invalidUrl() {
        return ConnectorFields.bad("'Spreadsheet URL' must be a https://docs.google.com/spreadsheets/d/… URL or a "
                + "spreadsheet id");
    }

    @Override
    public String sourceName(ApiFetcher.Call call) {
        String sheet = ConnectorFields.string(call.request(), "sheet");
        if (sheet != null && !sheet.isBlank()) {
            return "Google Sheets tab " + ConnectorFields.shorten(sheet);
        }
        return "Google Sheets tab gid " + gid(call);
    }

    @Override
    public int fetch(ApiFetcher.Call call, int maxPages, ApiFetcher.PageHandler handler) {
        List<List<String>> rows = rows(call);
        boolean header = ConnectorFields.bool(call.request(), "hasHeader", true);
        if (rows.isEmpty()) {
            handler.page(List.of());
            return 1;
        }
        int width = rows.stream().mapToInt(List::size).max().orElse(0);
        List<String> names = Headers.unique(header ? rows.getFirst() : List.of(), width);
        int pages = 0;
        for (int start = header ? 1 : 0; start < rows.size() && pages < maxPages; start += PAGE_ROWS) {
            List<Map<String, String>> records = Headers.records(names, rows.subList(start,
                    Math.min(rows.size(), start + PAGE_ROWS)));
            pages++;
            if (!handler.page(records)) {
                break;
            }
        }
        if (pages == 0) {
            handler.page(List.of());
            pages = 1;
        }
        return pages;
    }

    /** Every row of the tab as text (cells may be missing at the end of a row). */
    List<List<String>> rows(ApiFetcher.Call call) {
        SheetRef ref = ref(call.connection());
        Duration timeout = timeout(call.connection());
        if (serviceAccount(call.connection())) {
            String token = accounts.token(call.secrets().get("serviceAccountKey"), SCOPE, timeout);
            String sheet = ConnectorFields.string(call.request(), "sheet");
            if (sheet == null || sheet.isBlank()) {
                sheet = title(ref, token, gidOrNull(call), timeout);
            }
            return values(ref, token, sheet, timeout);
        }
        return csv(ref, gid(call), timeout);
    }

    private List<List<String>> csv(SheetRef ref, long gid, Duration timeout) {
        URI uri = URI.create(http.endpoints().docs() + "/spreadsheets/d/" + ref.id() + "/export?format=csv&gid="
                + gid);
        GoogleHttp.Response response = http.get(uri, Map.of("Accept", "text/csv"), timeout);
        String body = response.text();
        if (response.status() != 200 || response.contentType().toLowerCase().contains("text/html")
                || body.stripLeading().startsWith("<")) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, response.status() == 404 || response.status() == 400
                    ? "The spreadsheet or tab was not found; check the URL and the tab id"
                    : "The sheet is not shared with 'anyone with the link' (or the URL is wrong); share it or use a "
                    + "service account");
        }
        List<List<String>> rows = new ArrayList<>();
        try {
            for (CSVRecord record : CSVFormat.RFC4180.parse(new StringReader(body.startsWith("﻿")
                    ? body.substring(1) : body))) {
                rows.add(record.toList());
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The sheet's CSV export could not be read");
        }
        return rows;
    }

    private String title(SheetRef ref, String token, Long gid, Duration timeout) {
        URI uri = URI.create(http.endpoints().sheets() + "/v4/spreadsheets/" + ref.id()
                + "?fields=sheets.properties(sheetId,title)");
        JsonNode body = api(uri, token, timeout);
        JsonNode first = null;
        for (JsonNode sheet : body.path("sheets")) {
            JsonNode props = sheet.path("properties");
            if (first == null) {
                first = props;
            }
            if (gid != null && props.path("sheetId").asLong(-1) == gid) {
                return props.path("title").asString();
            }
        }
        if (first == null || gid != null) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, gid == null ? "The spreadsheet has no tabs"
                    : "The spreadsheet has no tab with id " + gid);
        }
        return first.path("title").asString();
    }

    private List<List<String>> values(SheetRef ref, String token, String sheet, Duration timeout) {
        String range = URLEncoder.encode("'" + sheet.replace("'", "''") + "'", StandardCharsets.UTF_8)
                .replace("+", "%20");
        URI uri = URI.create(http.endpoints().sheets() + "/v4/spreadsheets/" + ref.id() + "/values/" + range
                + "?majorDimension=ROWS&valueRenderOption=UNFORMATTED_VALUE&dateTimeRenderOption=FORMATTED_STRING");
        JsonNode body = api(uri, token, timeout);
        List<List<String>> rows = new ArrayList<>();
        for (JsonNode row : body.path("values")) {
            List<String> cells = new ArrayList<>();
            for (JsonNode cell : row) {
                cells.add(cell.isNull() ? null : cell.isNumber() ? cell.decimalValue().toPlainString()
                        : cell.asString());
            }
            rows.add(cells);
        }
        return rows;
    }

    private JsonNode api(URI uri, String token, Duration timeout) {
        GoogleHttp.Response response = http.get(uri, Map.of("Authorization", "Bearer " + token, "Accept",
                "application/json"), timeout);
        JsonNode body = GoogleServiceAccount.json(response);
        if (response.status() != 200 || body == null) {
            String message = body == null ? null : body.path("error").path("message").asString(null);
            throw new ApiException(HttpStatus.BAD_GATEWAY, switch (response.status()) {
                case 403 -> "The service account may not read this spreadsheet; share it with the service account";
                case 404 -> "The spreadsheet was not found";
                default -> "Google Sheets answered HTTP " + response.status();
            } + (message == null ? "" : " (" + RemoteReader.cut(message) + ")"));
        }
        return body;
    }

    @Override
    public TestResult test(Map<String, Object> config, Map<String, String> secrets) {
        Instant start = Instant.now();
        try {
            ApiFetcher.Call call = new ApiFetcher.Call(config, secrets, Map.of());
            if (serviceAccount(config)) {
                SheetRef ref = ref(config);
                String token = accounts.token(secrets.get("serviceAccountKey"), SCOPE, timeout(config));
                String title = title(ref, token, ref.gid(), timeout(config));
                return new TestResult(true, millis(start), "Google Sheets API v4", "Connected; first tab: "
                        + ConnectorFields.shorten(title));
            }
            int rows = rows(call).size();
            return new TestResult(true, millis(start), "Google Sheets", "Read the sheet (" + rows + " rows)");
        } catch (ApiException e) {
            return new TestResult(false, millis(start), null, e.getMessage());
        }
    }

    private static boolean serviceAccount(Map<String, Object> config) {
        return "SERVICE_ACCOUNT".equals(ConnectorFields.string(config, "access"));
    }

    private static Long gidOrNull(ApiFetcher.Call call) {
        Object gid = call.request().get("gid");
        return gid instanceof Number n ? n.longValue() : ref(call.connection()).gid();
    }

    private static long gid(ApiFetcher.Call call) {
        Long gid = gidOrNull(call);
        return gid == null ? 0 : gid;
    }

    private static Duration timeout(Map<String, Object> config) {
        return Duration.ofSeconds(ConnectorFields.number(config, "timeoutSeconds", 60));
    }

    private static long millis(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }
}
