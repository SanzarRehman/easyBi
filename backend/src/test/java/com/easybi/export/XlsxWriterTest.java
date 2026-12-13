package com.easybi.export;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.export.XlsxBook.Column;
import com.easybi.export.XlsxBook.Sheet;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class XlsxWriterTest {

    private static List<Object> row(Object... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    @Test
    void writesTypedCellsWithAStyledFrozenHeaderAndNotes() {
        List<Column> columns = List.of(new Column("Region", DataKind.TEXT, false),
                new Column("Revenue", DataKind.NUMBER, false), new Column("Day", DataKind.DATE, false),
                new Column("At", DataKind.TIMESTAMP, false), new Column("Card", DataKind.NUMBER, true),
                new Column("Active", DataKind.BOOLEAN, false), new Column("Count", DataKind.TEXT, false));
        List<List<Object>> rows = List.of(
                row("North", new BigDecimal("1234.50"), "2024-03-01", "2024-03-01 10:30:00", "****4444", true, 7L),
                row("=cmd()", 12L, "2024-03-01 00:00:00", "2024-03-02", "****1111", false, "x"),
                row(null, "not a number", "soon", "later", null, null, null));
        byte[] bytes = XlsxWriter.write(new XlsxBook(List.of(new Sheet("Data", columns, rows,
                List.of("Only the first 3 rows are included.")))));

        try (XSSFWorkbook book = XlsxTestSupport.read(bytes)) {
            XSSFSheet sheet = book.getSheet("Data");
            XSSFRow header = sheet.getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Region");
            assertThat(header.getCell(0).getCellStyle().getFont().getBold()).isTrue();
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            assertThat(sheet.getCTWorksheet().getAutoFilter().getRef()).isEqualTo("A1:G4");

            XSSFRow first = sheet.getRow(1);
            assertThat(first.getCell(1).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(first.getCell(1).getNumericCellValue()).isEqualTo(1234.5);
            assertThat(first.getCell(1).getCellStyle().getDataFormatString()).isEqualTo("#,##0.00##");
            assertThat(DateUtil.isCellDateFormatted(first.getCell(2))).isTrue();
            assertThat(first.getCell(2).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.of(2024, 3, 1));
            assertThat(first.getCell(3).getLocalDateTimeCellValue()).isEqualTo(LocalDateTime.of(2024, 3, 1, 10, 30));
            assertThat(first.getCell(3).getCellStyle().getDataFormatString()).isEqualTo("yyyy-mm-dd hh:mm:ss");
            assertThat(first.getCell(4).getCellType()).as("masked values stay text").isEqualTo(CellType.STRING);
            assertThat(first.getCell(4).getStringCellValue()).isEqualTo("****4444");
            assertThat(first.getCell(5).getBooleanCellValue()).isTrue();
            assertThat(first.getCell(6).getNumericCellValue()).as("numbers in text columns").isEqualTo(7);

            XSSFRow second = sheet.getRow(2);
            assertThat(second.getCell(0).getCellType()).as("never a formula").isEqualTo(CellType.STRING);
            assertThat(second.getCell(0).getStringCellValue()).isEqualTo("=cmd()");
            assertThat(second.getCell(1).getCellStyle().getDataFormatString()).isEqualTo("#,##0");
            assertThat(second.getCell(2).getCellStyle().getDataFormatString()).isEqualTo("yyyy-mm-dd");
            assertThat(second.getCell(3).getCellStyle().getDataFormatString()).as("midnight is a date")
                    .isEqualTo("yyyy-mm-dd");

            XSSFRow third = sheet.getRow(3);
            assertThat(third.getCell(0)).isNull();
            assertThat(third.getCell(1).getStringCellValue()).isEqualTo("not a number");
            assertThat(third.getCell(2).getStringCellValue()).isEqualTo("soon");
            assertThat(third.getCell(3).getStringCellValue()).isEqualTo("later");

            assertThat(sheet.getRow(4) == null).as("a blank row before the notes").isTrue();
            assertThat(sheet.getRow(5).getCell(0).getStringCellValue()).startsWith("Only the first 3");
            assertThat(sheet.getRow(5).getCell(0).getCellStyle().getFont().getItalic()).isTrue();
            assertThat(sheet.getColumnWidth(0)).isGreaterThanOrEqualTo(8 * 256);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void aSheetWithoutColumnsHoldsOnlyItsNotes() throws Exception {
        byte[] bytes = XlsxWriter.write(new XlsxBook(List.of(new Sheet("Error", null, null,
                List.of("This visual could not be exported: no access")))));
        try (XSSFWorkbook book = XlsxTestSupport.read(bytes)) {
            XSSFSheet sheet = book.getSheet("Error");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).contains("no access");
            assertThat(sheet.getLastRowNum()).isZero();
        }
    }

    @Test
    void parsesTheEngineDateFormats() {
        assertThat(XlsxWriter.timestamp("2024-03-01")).isEqualTo(LocalDateTime.of(2024, 3, 1, 0, 0));
        assertThat(XlsxWriter.timestamp("2024-03-01 10:15")).isEqualTo(LocalDateTime.of(2024, 3, 1, 10, 15));
        assertThat(XlsxWriter.timestamp("2024-03-01T10:15:30.123")).isEqualTo(
                LocalDateTime.of(2024, 3, 1, 10, 15, 30, 123_000_000));
        assertThat(XlsxWriter.timestamp("2024-03-01 10:15:30+02")).isEqualTo(LocalDateTime.of(2024, 3, 1, 10, 15, 30));
        assertThat(XlsxWriter.timestamp("2024-03-01T10:15:30+02:00")).isEqualTo(
                LocalDateTime.of(2024, 3, 1, 10, 15, 30));
        assertThat(XlsxWriter.timestamp(LocalDate.of(2024, 1, 2))).isEqualTo(LocalDateTime.of(2024, 1, 2, 0, 0));
        assertThat(XlsxWriter.timestamp("Q1 2024")).isNull();
        assertThat(XlsxWriter.timestamp("2024-13-45+02")).isNull();
    }

    @Test
    void numbersTextAndWidths() {
        assertThat(XlsxWriter.number(1.5d)).isEqualByComparingTo("1.5");
        assertThat(XlsxWriter.number(3)).isEqualByComparingTo("3");
        assertThat(XlsxWriter.number(" 42.10 ")).isEqualByComparingTo("42.1");
        assertThat(XlsxWriter.number("abc")).isNull();
        String huge = "x".repeat(XlsxWriter.MAX_CELL_CHARS + 10);
        assertThat(XlsxWriter.text(huge)).hasSize(XlsxWriter.MAX_CELL_CHARS).endsWith("…");
        Column text = new Column("Name", DataKind.TEXT, false);
        assertThat(XlsxWriter.width(text, 0, List.of())).isEqualTo(8);
        assertThat(XlsxWriter.width(text, 0, List.of(row("a".repeat(30))))).isEqualTo(31);
        assertThat(XlsxWriter.width(text, 0, List.of(row("a".repeat(300))))).isEqualTo(60);
        assertThat(XlsxWriter.width(new Column("D", DataKind.DATE, false), 0, List.of(row("2024-01-01"))))
                .isEqualTo(20);
        assertThat(XlsxWriter.width(text, 3, List.of(row("a")))).as("short rows").isEqualTo(8);
    }
}
