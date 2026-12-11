package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.ingest.ImportApi.ColumnRequest;
import com.easybi.ingest.ImportApi.ColumnView;
import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Names, type detection, value conversion and column resolution of imports. */
class ValuesAndNamesTest {

    private static Values.Detected detect(Values.Parsing parsing, String... values) {
        Values.Detector d = new Values.Detector(parsing);
        Arrays.stream(values).forEach(d::accept);
        return d.result();
    }

    private static Values.Detected detect(String... values) {
        return detect(Values.Parsing.DEFAULT, values);
    }

    @Test
    void namesAreSanitizedAndUnique() {
        assertThat(Names.sanitize("Order Date")).isEqualTo("order_date");
        assertThat(Names.sanitize("  Umsatz (€) ")).isEqualTo("umsatz");
        assertThat(Names.sanitize("Café Größe")).isEqualTo("cafe_gro_e");
        assertThat(Names.sanitize("2024 sales")).isEqualTo("c_2024_sales");
        assertThat(Names.sanitize("???")).isNull();
        assertThat(Names.sanitize(null)).isNull();
        assertThat(Names.sanitize("x".repeat(80))).hasSize(63);
        assertThat(Names.columns(Arrays.asList("Name", "name", null, "", "NAME")))
                .containsExactly("name", "name_2", "column_3", "column_4", "name_3");
        assertThat(Names.unique("a".repeat(63), new java.util.HashSet<>(List.of("a".repeat(63)))))
                .hasSize(63).endsWith("_2");
        assertThat(Names.table("orders_2024")).isEqualTo("orders_2024");
        assertThatThrownBy(() -> Names.table("Orders")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Names.table("x; drop table y")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Names.table(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void typesAreDetectedFromSamples() {
        assertThat(detect("1", "-20", "", "300").type()).isEqualTo(ColumnType.INTEGER);
        assertThat(detect("1", "-20", "", "300").nullable()).isTrue();
        assertThat(detect("1.5", "2", "1e3").type()).isEqualTo(ColumnType.NUMBER);
        assertThat(detect("007", "12").type()).as("leading zeros are codes").isEqualTo(ColumnType.TEXT);
        assertThat(detect("yes", "no", "TRUE").type()).isEqualTo(ColumnType.BOOLEAN);
        assertThat(detect("1", "0").type()).as("0/1 stays a number").isEqualTo(ColumnType.INTEGER);
        assertThat(detect("2024-01-31", "2024-02-29")).isEqualTo(
                new Values.Detected(ColumnType.DATE, "uuuu-MM-dd", false));
        assertThat(detect("31.01.2024", "01.02.2024").format()).isEqualTo("dd.MM.uuuu");
        assertThat(detect("2024-01-31 10:15:00").type()).isEqualTo(ColumnType.TIMESTAMP);
        assertThat(detect("2024-01-31T10:15:00Z").format()).isEqualTo(Values.ISO);
        assertThat(detect("2024-02-30").type()).as("invalid dates are text").isEqualTo(ColumnType.TEXT);
        assertThat(detect("", null).type()).isEqualTo(ColumnType.TEXT);
        assertThat(detect(new Values.Parsing(',', List.of()), "1,5", "2").type()).isEqualTo(ColumnType.NUMBER);
        assertThat(detect(new Values.Parsing('.', List.of("MM/dd/yyyy")), "01/31/2024").format())
                .isEqualTo("MM/dd/uuuu");
    }

    @Test
    void valuesAreConvertedToCopyText() {
        Values.Parsing p = Values.Parsing.DEFAULT;
        assertThat(Values.convert(spec(ColumnType.INTEGER, null), " 0042 ", p)).isEqualTo("42");
        assertThat(Values.convert(spec(ColumnType.NUMBER, null), "1e3", p)).isEqualTo("1000");
        assertThat(Values.convert(spec(ColumnType.NUMBER, null), "1,25", new Values.Parsing(',', null)))
                .isEqualTo("1.25");
        assertThat(Values.convert(spec(ColumnType.BOOLEAN, null), "Y", p)).isEqualTo("true");
        assertThat(Values.convert(spec(ColumnType.DATE, "dd.MM.uuuu"), "31.01.2024", p)).isEqualTo("2024-01-31");
        assertThat(Values.convert(spec(ColumnType.DATE, null), "2024-01-31", p)).isEqualTo("2024-01-31");
        assertThat(Values.convert(spec(ColumnType.TIMESTAMP, null), "2024-01-31", p))
                .as("a date is midnight").isEqualTo("2024-01-31 00:00");
        assertThat(Values.convert(spec(ColumnType.TIMESTAMP, Values.ISO), "2024-01-31T10:00:00+02:00", p))
                .isEqualTo("2024-01-31 08:00");
        assertThat(Values.convert(spec(ColumnType.TEXT, null), "a\0b ", p)).isEqualTo("ab ");
        assertThat(Values.convert(spec(ColumnType.INTEGER, null), "  ", p)).isNull();
        assertThat(Values.convert(spec(ColumnType.INTEGER, null), null, p)).isNull();
        assertThatThrownBy(() -> Values.convert(spec(ColumnType.INTEGER, null), "1.5", p))
                .isInstanceOf(Values.InvalidValue.class).hasMessage("'1.5' is not a whole number");
        assertThatThrownBy(() -> Values.convert(spec(ColumnType.DATE, null), "x".repeat(100), p))
                .hasMessageContaining("…' is not a date");
        assertThatThrownBy(() -> Values.convert(spec(ColumnType.BOOLEAN, null), "maybe", p))
                .hasMessageContaining("true or false");
        assertThatThrownBy(() -> Values.convert(spec(ColumnType.TIMESTAMP, null), "noon", p))
                .hasMessageContaining("a date and time");
        assertThatThrownBy(() -> Values.convert(spec(ColumnType.NUMBER, null), "1.2.3", p))
                .hasMessageContaining("a number");
    }

    private static ColumnSpec spec(ColumnType type, String format) {
        return new ColumnSpec("x", "x", type, format);
    }

    @Test
    void overridesRenameRetypeAndSkipColumns() {
        List<ColumnView> inferred = List.of(new ColumnView("id", "ID", ColumnType.INTEGER, null, false),
                new ColumnView("day", "Day", ColumnType.TEXT, null, true),
                new ColumnView("note", "Note", ColumnType.TEXT, null, true));
        List<ColumnSpec> resolved = Inference.resolve(inferred, List.of(
                new ColumnRequest("Day", "order_day", ColumnType.DATE, "dd.MM.yyyy", null),
                new ColumnRequest("Note", null, null, null, true)));
        assertThat(resolved).containsExactly(new ColumnSpec("ID", "id", ColumnType.INTEGER, null),
                new ColumnSpec("Day", "order_day", ColumnType.DATE, "dd.MM.uuuu"));
        assertThat(Inference.resolve(inferred, null)).hasSize(3);
        assertThatThrownBy(() -> Inference.resolve(inferred, List.of(new ColumnRequest("Nope", "x", null, null,
                null)))).hasMessageContaining("Unknown column 'Nope'");
        assertThatThrownBy(() -> Inference.resolve(inferred, List.of(new ColumnRequest("Day", "id", null, null,
                null)))).hasMessageContaining("used twice");
        assertThatThrownBy(() -> Inference.resolve(inferred, List.of(new ColumnRequest("Day", "Bad Name", null,
                null, null)))).hasMessageContaining("must start with a letter");
        assertThatThrownBy(() -> Inference.resolve(inferred, List.of(new ColumnRequest("Day", null,
                ColumnType.DATE, "qqqq-'", null)))).hasMessageContaining("not valid");
        assertThatThrownBy(() -> Inference.resolve(List.of(inferred.getFirst()), List.of(
                new ColumnRequest("ID", null, null, null, true)))).hasMessageContaining("At least one column");
    }

    @Test
    void repeatedHeadersMapToTheirOwnPositions() {
        List<ColumnSpec> columns = List.of(new ColumnSpec("a", "a", ColumnType.TEXT, null),
                new ColumnSpec("a", "a_2", ColumnType.TEXT, null), new ColumnSpec("z", "z", ColumnType.TEXT, null));
        assertThat(Inference.positions(List.of("a", "b", "a"), columns)).containsExactly(0, 2, -1);
    }

    @Test
    void sampleOfRecordsCollectsEveryKey() {
        Inference.Sample s = Inference.sample(List.of(Map.of("id", "1"), Map.of("id", "2", "name", "x")),
                Values.Parsing.DEFAULT, 1);
        assertThat(s.columns()).extracting(ColumnView::name).containsExactly("id", "name");
        assertThat(s.columns().get(1).nullable()).isTrue();
        assertThat(s.rows()).hasSize(1);
    }

    @Test
    void copyRowsConvertsAndReportsTheBadRow() throws IOException {
        RowSource source = handler -> {
            handler.header(List.of("n", "d"));
            handler.row(Arrays.asList("1", "2024-01-01"));
            handler.row(Arrays.asList("x", null));
        };
        List<ColumnSpec> columns = List.of(new ColumnSpec("n", "n", ColumnType.INTEGER, null),
                new ColumnSpec("d", "d", ColumnType.DATE, null));
        List<List<String>> rows = new ArrayList<>();
        ImportService.copyRows(source, columns, Values.Parsing.DEFAULT, true, rows::add);
        assertThat(rows).containsExactly(List.of("1", "2024-01-01"), Arrays.asList(null, null));
        assertThatThrownBy(() -> ImportService.copyRows(source, columns, Values.Parsing.DEFAULT, false, r -> { }))
                .hasMessage("Row 2, column n: 'x' is not a whole number");
        assertThatThrownBy(() -> ImportService.copyRows(source, List.of(new ColumnSpec("q", "q", ColumnType.TEXT,
                null)), Values.Parsing.DEFAULT, false, r -> { })).hasMessageContaining("no column 'q'");
        assertThatThrownBy(() -> ImportService.copyRows(source, columns, Values.Parsing.DEFAULT, true, r -> {
            throw new IOException("disk");
        })).isInstanceOf(IOException.class);
    }

    @Test
    void copyLinesQuoteEveryValueAndLeaveNullsEmpty() throws IOException {
        StringWriter w = new StringWriter();
        StoreLoader.writeRow(w, Arrays.asList("a\"b", "", null, "x,y\nz"), 5);
        assertThat(w).hasToString("\"a\"\"b\",\"\",,\"x,y\nz\",\n");
        assertThat(StoreLoader.literal("it's\0")).isEqualTo("'it''s'");
    }

    @Test
    void runErrorsMaskSecretsAndAreShort() {
        assertThat(ImportRunner.message(new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY,
                "token s3cr3t rejected"), List.of("s3cr3t"))).isEqualTo("token **** rejected");
        assertThat(ImportRunner.message(new IllegalStateException("jdbc:postgresql://x password=y"), List.of()))
                .isEqualTo("The load failed (IllegalStateException)");
        assertThat(ImportRunner.message(new Values.InvalidValue("x".repeat(3000)), null)).hasSize(1000);
    }

    @Test
    void propertiesHaveSafeDefaults() {
        IngestProperties p = new IngestProperties(null, null, null, null);
        assertThat(p.files().maxUploadMb()).isEqualTo(100);
        assertThat(p.files().tempDir()).endsWith("easybi-uploads");
        assertThat(p.imports().maxRows()).isEqualTo(5_000_000L);
        assertThat(p.imports().previewRows()).isEqualTo(50);
        assertThat(p.api().allowPrivateNetworks()).isFalse();
        assertThat(p.api().maxResponseMb()).isEqualTo(20);
        assertThat(p.refresh().pollMillis()).isEqualTo(60_000L);
        assertThat(new IngestProperties.Api(" a.example , *.corp.example,", null, null, null, null)
                .allowedHostList()).containsExactly("a.example", "*.corp.example");
        assertThat(UploadStore.displayName("C:\\Users\\me\\Sales 2024.csv")).isEqualTo("Sales 2024.csv");
        assertThat(UploadStore.displayName("../../etc/passwd")).isEqualTo("passwd");
        assertThat(UploadStore.displayName(null)).isEqualTo("upload");
    }
}
