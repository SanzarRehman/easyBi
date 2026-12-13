package com.easybi.ingest.google;

import com.easybi.common.ApiException;
import com.easybi.connector.TestResult;
import com.easybi.ingest.ApiFetcher;
import com.easybi.ingest.google.GoogleStub.Answer;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Google Sheets against a local stub of docs.google.com, the Sheets API and the token endpoint. */
class SheetsReaderTest {

    private static final String ID = "1AbCdEfGhIjKlMnOpQrStUvWxYz0123456789";
    private static final String URL = "https://docs.google.com/spreadsheets/d/" + ID + "/edit#gid=7";

    private GoogleStub stub;
    private SheetsReader reader;

    @BeforeEach
    void start() throws Exception {
        stub = new GoogleStub();
        GoogleHttp http = stub.http();
        reader = new SheetsReader(http, new GoogleServiceAccount(http));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private static Map<String, Object> link() {
        return new HashMap<>(Map.of("spreadsheetUrl", URL, "access", "LINK", "timeoutSeconds", 5L));
    }

    private List<Map<String, String>> readAll(ApiFetcher.Call call) {
        List<Map<String, String>> all = new ArrayList<>();
        reader.fetch(call, 100, page -> all.addAll(page));
        return all;
    }

    @Test
    void onlyDocsGoogleComUrlsOrBareIdsAreAccepted() {
        assertThat(SheetsReader.ref(Map.of("spreadsheetUrl", URL))).isEqualTo(new SheetsReader.SheetRef(ID, 7L));
        assertThat(SheetsReader.ref(Map.of("spreadsheetUrl", "https://docs.google.com/spreadsheets/d/" + ID
                + "/edit?usp=sharing&gid=12"))).isEqualTo(new SheetsReader.SheetRef(ID, 12L));
        assertThat(SheetsReader.ref(Map.of("spreadsheetUrl", ID))).isEqualTo(new SheetsReader.SheetRef(ID, null));
        for (String bad : List.of("http://docs.google.com/spreadsheets/d/" + ID,
                "https://docs.google.com.evil.example/spreadsheets/d/" + ID,
                "https://user@docs.google.com/spreadsheets/d/" + ID,
                "https://docs.google.com:8443/spreadsheets/d/" + ID,
                "https://docs.google.com/document/d/" + ID,
                "https://127.0.0.1/spreadsheets/d/" + ID, "file:///etc/passwd", "short", "")) {
            assertThatThrownBy(() -> reader.validate(Map.of("spreadsheetUrl", bad))).as(bad)
                    .isInstanceOf(ApiException.class).hasMessageContaining("Spreadsheet URL");
        }
    }

    @Test
    void aLinkSharedSheetIsReadFromItsCsvExport() {
        stub.on("/spreadsheets/d/" + ID + "/export", Answer.of(200, "text/csv",
                "﻿id,name,,name\r\n1,Ann,x,A\r\n,,,\r\n2,\"Bob, Jr\",,B\r\n"));
        ApiFetcher.Call call = new ApiFetcher.Call(link(), Map.of(), Map.of());
        List<Map<String, String>> rows = readAll(call);
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst().keySet()).containsExactly("id", "name", "column_3", "name_2");
        assertThat(rows.get(1)).containsEntry("name", "Bob, Jr").containsEntry("column_3", null);
        assertThat(stub.requests.getFirst().target()).isEqualTo("/spreadsheets/d/" + ID
                + "/export?format=csv&gid=7");
        assertThat(reader.sourceName(call)).isEqualTo("Google Sheets tab gid 7");

        ApiFetcher.Call noHeader = new ApiFetcher.Call(link(), Map.of(), Map.of("gid", 3L, "hasHeader", false,
                "sheet", "Orders"));
        assertThat(readAll(noHeader)).hasSize(3).first().satisfies(r -> assertThat(r).containsEntry("column_1", "id"));
        assertThat(stub.requests.getLast().target()).endsWith("&gid=3");
        assertThat(reader.sourceName(noHeader)).isEqualTo("Google Sheets tab Orders");
    }

    @Test
    void aPrivateSheetOrAMissingTabIsExplained() {
        stub.on("/spreadsheets/d/" + ID + "/export", Answer.of(200, "text/html; charset=utf-8",
                "<!doctype html><title>Sign in</title>"));
        TestResult result = reader.test(link(), Map.of());
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("not shared with 'anyone with the link'");

        stub.on("/spreadsheets/d/" + ID + "/export", Answer.of(400, "text/html", "<html>bad gid</html>"));
        assertThatThrownBy(() -> readAll(new ApiFetcher.Call(link(), Map.of(), Map.of())))
                .hasMessageContaining("tab was not found");

        stub.on("/spreadsheets/d/" + ID + "/export", Answer.of(200, "text/csv", "a,b\n1,2\n"));
        assertThat(reader.test(link(), Map.of())).satisfies(r -> {
            assertThat(r.ok()).isTrue();
            assertThat(r.message()).contains("2 rows");
        });
    }

    @Test
    void redirectsAreFollowedOnlyToGoogleHosts() {
        stub.on("/spreadsheets/d/" + ID + "/export", Answer.redirect("/files/sheet.csv"));
        stub.on("/files/sheet.csv", Answer.of(200, "text/csv", "a\n1\n"));
        assertThat(readAll(new ApiFetcher.Call(link(), Map.of(), Map.of()))).hasSize(1);

        stub.on("/spreadsheets/d/" + ID + "/export", Answer.redirect("http://169.254.169.254/latest/meta-data"));
        assertThatThrownBy(() -> readAll(new ApiFetcher.Call(link(), Map.of(), Map.of())))
                .hasMessageContaining("redirected to a host EasyBI does not read from");
        assertThat(stub.requestsTo("/latest")).isEmpty();

        GoogleHttp http = stub.http();
        assertThat(http.redirectAllowed(URI.create("https://doc-0s-1c-sheets.googleusercontent.com/export/x")))
                .isTrue();
        assertThat(http.redirectAllowed(URI.create("http://doc.googleusercontent.com/x"))).isFalse();
        assertThat(http.redirectAllowed(URI.create("https://googleusercontent.com.evil.example/x"))).isFalse();
        assertThat(http.redirectAllowed(URI.create("https://a@x.googleusercontent.com/x"))).isFalse();
        assertThatThrownBy(() -> http.get(URI.create("https://example.com/"), Map.of(), Duration.ofSeconds(1)))
                .hasMessageContaining("Only Google's own hosts");
    }

    @Test
    void aServiceAccountReadsTheSheetsApiWithASignedToken() throws Exception {
        stub.on("/token", Answer.json("{\"access_token\":\"tok-1\",\"expires_in\":3600}"));
        stub.on("/v4/spreadsheets/" + ID + "?", Answer.json("{\"sheets\":[{\"properties\":{\"sheetId\":0,"
                + "\"title\":\"Summary\"}},{\"properties\":{\"sheetId\":7,\"title\":\"Bob's data\"}}]}"));
        stub.on("/v4/spreadsheets/" + ID + "/values/", Answer.json("{\"values\":[[\"id\",\"amount\",\"when\"],"
                + "[1,12.50,\"2026-01-02\"],[2,1000]]}"));
        Map<String, Object> config = new HashMap<>(link());
        config.put("access", "SERVICE_ACCOUNT");
        ApiFetcher.Call call = new ApiFetcher.Call(config, Map.of("serviceAccountKey", TestKeys.serviceAccountJson()),
                Map.of());
        List<Map<String, String>> rows = readAll(call);
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst()).containsEntry("id", "1").containsEntry("amount", "12.5")
                .containsEntry("when", "2026-01-02");
        assertThat(rows.get(1)).containsEntry("amount", "1000").containsEntry("when", null);
        GoogleStub.Request values = stub.requestsTo("/v4/spreadsheets/" + ID + "/values/").getFirst();
        assertThat(values.target()).startsWith("/v4/spreadsheets/" + ID + "/values/%27Bob%27%27s%20data%27?");
        assertThat(values.header("Authorization")).isEqualTo("Bearer tok-1");

        readAll(call);
        assertThat(stub.requestsTo("/token")).as("token cached").hasSize(1);
        GoogleStub.Request token = stub.requestsTo("/token").getFirst();
        assertThat(token.method()).isEqualTo("POST");
        Map<String, String> form = new HashMap<>();
        for (String pair : token.body().split("&")) {
            String[] kv = pair.split("=", 2);
            form.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        assertThat(form).containsEntry("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
        String[] jwt = form.get("assertion").split("\\.");
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(TestKeys.PAIR.getPublic());
        signature.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(signature.verify(Base64.getUrlDecoder().decode(jwt[2]))).isTrue();
        JsonMapper json = JsonMapper.builder().build();
        JsonNode header = json.readTree(Base64.getUrlDecoder().decode(jwt[0]));
        JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(jwt[1]));
        assertThat(header.path("alg").asString()).isEqualTo("RS256");
        assertThat(header.path("kid").asString()).isEqualTo("kid-1");
        assertThat(claims.path("iss").asString()).isEqualTo("reader@test-project.iam.example");
        assertThat(claims.path("scope").asString()).isEqualTo(SheetsReader.SCOPE);
        assertThat(claims.path("aud").asString()).as("never the key file's token_uri")
                .isEqualTo(stub.base() + "/token");
        assertThat(claims.path("exp").asLong() - claims.path("iat").asLong()).isEqualTo(3600);

        TestResult test = reader.test(config, Map.of("serviceAccountKey", TestKeys.serviceAccountJson()));
        assertThat(test.ok()).isTrue();
        assertThat(test.message()).contains("Bob's data");
    }

    @Test
    void serviceAccountErrorsNeverEchoTheKey() {
        String key = TestKeys.serviceAccountJson();
        assertThatThrownBy(() -> GoogleServiceAccount.parse("{\"type\":\"authorized_user\"}"))
                .hasMessageContaining("service account");
        assertThatThrownBy(() -> GoogleServiceAccount.parse("not json")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> GoogleServiceAccount.parse(key.replace("\"private_key\":\"-----BEGIN PRIVATE KEY"
                + "-----\\n", "\"private_key\":\"-----BEGIN PRIVATE KEY-----\\n!!")))
                .hasMessageContaining("not a valid RSA key").hasMessageNotContaining("BEGIN");
        assertThat(GoogleServiceAccount.parse(key).toString()).doesNotContain("PRIVATE");

        stub.on("/token", Answer.of(400, "application/json", "{\"error\":\"invalid_grant\","
                + "\"error_description\":\"Invalid JWT Signature.\"}"));
        stub.on("/v4/spreadsheets/" + ID, Answer.json("{}"));
        Map<String, Object> config = new HashMap<>(link());
        config.put("access", "SERVICE_ACCOUNT");
        TestResult result = reader.test(config, Map.of("serviceAccountKey", key));
        assertThat(result.ok()).isFalse();
        assertThat(result.message()).isEqualTo("Google refused the service account (HTTP 400: Invalid JWT "
                + "Signature.)");

        stub.on("/token", Answer.json("{\"access_token\":\"tok-2\"}"));
        stub.on("/v4/spreadsheets/" + ID, Answer.of(403, "application/json",
                "{\"error\":{\"message\":\"The caller does not have permission\"}}"));
        assertThat(reader.test(config, Map.of("serviceAccountKey", key)).message())
                .contains("share it with the service account").contains("does not have permission");
    }
}
