package com.easybi.ingest;

import com.easybi.connector.AthenaConnector;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.CsvConnector;
import com.easybi.connector.GoogleSheetsConnector;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.PostgresConnector;
import com.easybi.connector.RestApiConnector;
import com.easybi.connector.TestResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Which reader reads which import type, and which types the connection tester hands to them. */
class RemoteReadersTest {

    private record Fake(SourceKind kind) implements RemoteReader {
        @Override
        public int fetch(ApiFetcher.Call call, int maxPages, ApiFetcher.PageHandler handler) {
            return 0;
        }

        @Override
        public String sourceName(ApiFetcher.Call call) {
            return kind.name();
        }

        @Override
        public TestResult test(Map<String, Object> config, Map<String, String> secrets) {
            return new TestResult(true, 1, kind.name(), "ok");
        }

        @Override
        public void validate(Map<String, Object> config) {
            if (config.containsKey("bad")) {
                throw new IllegalArgumentException("bad " + kind);
            }
        }
    }

    private final RemoteReaders readers = new RemoteReaders(List.of(new Fake(SourceKind.REST_API),
            new Fake(SourceKind.GOOGLE_SHEETS), new Fake(SourceKind.ATHENA)), new ConnectorRegistry(List.of(
            new RestApiConnector(), new GoogleSheetsConnector(), new AthenaConnector(), new CsvConnector(),
            new PostgresConnector())));

    @Test
    void readersAreFoundByTypeOrKind() {
        assertThat(readers.forType("GOOGLE_SHEETS")).map(RemoteReader::kind).contains(SourceKind.GOOGLE_SHEETS);
        assertThat(readers.forType("CSV")).isEmpty();
        assertThat(readers.forType("POSTGRESQL")).isEmpty();
        assertThat(readers.forType("NOPE")).isEmpty();
        assertThat(readers.forKind(SourceKind.ATHENA)).isPresent();
        assertThat(readers.forKind(SourceKind.BIGQUERY)).isEmpty();
        assertThat(readers.kinds()).containsExactlyInAnyOrder(SourceKind.REST_API, SourceKind.GOOGLE_SHEETS,
                SourceKind.ATHENA);
    }

    @Test
    void theRestApiKeepsItsOwnTesterAndOthersAreTestedHere() {
        assertThat(readers.supports("REST_API")).isFalse();
        assertThat(readers.supports("ATHENA")).isTrue();
        assertThat(readers.supports("CSV")).isFalse();
        assertThat(readers.test("ATHENA", Map.of(), Map.of()).serverVersion()).isEqualTo("ATHENA");
        readers.validate("CSV", Map.of("bad", true));
        assertThatThrownBy(() -> readers.validate("GOOGLE_SHEETS", Map.of("bad", true)))
                .hasMessage("bad GOOGLE_SHEETS");
        assertThat(RemoteReader.cut("a\r\nb")).isEqualTo("a b");
        assertThat(RemoteReader.cut("x".repeat(400))).hasSize(301);
    }
}
