package com.easybi.metadataio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.easybi.common.ApiException;
import com.easybi.metadataio.ImportApi.Action;
import com.easybi.metadataio.ImportApi.Counts;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.ImportApi.PlanRow;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.TabularReader;
import com.easybi.metadataio.io.TabularWriter;
import com.easybi.metadataio.io.TabularWriter.SheetData;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** File reading and writing, limits, formats and small helpers of metadata import and export. */
class MetadataUnitTest {

    @Test
    void workbooksRoundTripWithHeadersNormalisedAndFormulaTextEscaped() {
        byte[] file = TabularWriter.xlsx(List.of(
                new SheetData("Terms", List.of("Key", "Display Name", "data-type"), List.of(
                        Arrays.asList("a", "=1+1", null),
                        Arrays.asList(null, null, null),
                        Arrays.asList("b", "x".repeat(40_000), "text"))),
                new SheetData("Empty", List.of("a"), List.of())));
        Map<String, Table> sheets = TabularReader.xlsx(file, 10);
        Table terms = sheets.get("terms");
        assertThat(terms.name()).isEqualTo("Terms");
        assertThat(terms.headers()).containsExactly("key", "display_name", "data_type");
        assertThat(terms.rows()).hasSize(2);
        assertThat(terms.rows().get(0).get("display_name")).isEqualTo("=1+1");
        assertThat(terms.rows().get(0).get("data_type")).isNull();
        assertThat(terms.rows().get(0).optional("missing")).isEmpty();
        assertThat(terms.rows().get(1).get("display_name")).hasSize(32_000);
        assertThat(terms.has("key")).isTrue();
        assertThat(sheets.get("empty").rows()).isEmpty();

        assertThatThrownBy(() -> TabularReader.xlsx(file, 1)).isInstanceOf(ApiException.class)
                .hasMessageContaining("more than 1 rows");
        assertThatThrownBy(() -> TabularReader.xlsx(new byte[] {1, 2, 3}, 10)).hasMessageContaining(".xlsx");
        assertThatThrownBy(() -> TabularReader.require(terms, "key", "nope", "other"))
                .hasMessageContaining("'Terms' lacks the column(s) nope, other");
    }

    @Test
    void csvFilesEscapeFormulasAndReadBackWithABom() {
        byte[] file = TabularWriter.csv(List.of("a", "b"), List.of(Arrays.asList("=cmd", "-1"),
                Arrays.asList("plain, with comma", null), Arrays.asList("@x", "\ttab")));
        String text = new String(file, StandardCharsets.UTF_8);
        assertThat(text).contains("'=cmd").contains("'-1").contains("\"plain, with comma\"");
        byte[] withBom = ("﻿" + text).getBytes(StandardCharsets.UTF_8);
        Table table = TabularReader.csv(withBom, "csv", 10);
        assertThat(table.headers()).containsExactly("a", "b");
        assertThat(table.rows().get(0).get("a")).isEqualTo("=cmd");
        assertThat(table.rows().get(0).get("b")).isEqualTo("-1");
        assertThat(table.rows().get(1).get("b")).isNull();
        assertThat(table.rows().get(2).get("a")).isEqualTo("@x");
        assertThatThrownBy(() -> TabularReader.csv(new byte[0], "csv", 10)).hasMessageContaining("empty");
        assertThatThrownBy(() -> TabularReader.csv(withBom, "csv", 2)).hasMessageContaining("more than 2 rows");
        assertThatThrownBy(() -> TabularReader.csv("a,b\n\"unterminated".getBytes(StandardCharsets.UTF_8), "csv",
                10)).hasMessageContaining("not a valid CSV");
    }

    @Test
    void countsPropertiesFormatsAndKeys() {
        List<PlanRow> rows = List.of(row(Action.CREATE), row(Action.UPDATE), row(Action.UNCHANGED),
                row(Action.CONFLICT), row(Action.ERROR), row(Action.CREATE));
        Counts counts = Counts.of(rows);
        assertThat(counts).isEqualTo(new Counts(6, 2, 1, 1, 1, 1));
        assertThat(counts.clean()).isFalse();
        assertThat(Counts.of(List.of(row(Action.CREATE))).clean()).isTrue();

        MetadataProperties defaults = new MetadataProperties(null, 0, -1);
        assertThat(defaults.maxImportMb()).isEqualTo(20);
        assertThat(defaults.maxImportRows()).isEqualTo(10_000);
        assertThat(defaults.maxExportRows()).isEqualTo(100_000);
        assertThat(new MetadataProperties(500, 5, 6).maxImportBytes()).isEqualTo(100L * 1024 * 1024);

        assertThat(MetadataExportController.format(" CSV ", Set.of(Format.CSV))).isEqualTo(Format.CSV);
        assertThatThrownBy(() -> MetadataExportController.format("json", Set.of(Format.CSV, Format.XLSX)))
                .hasMessageContaining("[csv, xlsx]");
        assertThat(MetadataImportController.fromName("A.XLSX", Set.of(Format.XLSX, Format.CSV)))
                .isEqualTo(Format.XLSX);
        assertThat(MetadataImportController.fromName("bundle", Set.of(Format.JSON))).isEqualTo(Format.JSON);
        assertThatThrownBy(() -> MetadataImportController.fromName("x.txt", Set.of(Format.XLSX, Format.CSV)))
                .hasMessageContaining(".xlsx or .csv");

        assertThat(ContentKeys.check("sales.orders_2-x", "A key")).isEqualTo("sales.orders_2-x");
        assertThatThrownBy(() -> ContentKeys.check(null, "A key")).hasMessageContaining("A key needs a key");
        assertThatThrownBy(() -> ContentKeys.check("x".repeat(90), "A key")).hasMessageContaining("…");
        assertThatThrownBy(() -> ExportFile.checkSize(11, 10)).hasMessageContaining("11 rows");
        ExportFile.checkSize(10, 10);
        assertThat(ImportEngine.sha256("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    private static PlanRow row(Action action) {
        return new PlanRow("s", 1, "T", "r", action, null, List.of());
    }
}
