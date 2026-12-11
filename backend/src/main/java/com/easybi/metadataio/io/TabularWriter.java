package com.easybi.metadataio.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/**
 * Writes metadata files. XLSX cells are always text (never formulas). In CSV, a value starting with a formula
 * character ({@code = + - @}, tab or carriage return) gets a leading apostrophe so spreadsheet programs do not run
 * it; {@link TabularReader} strips it again, so files round-trip.
 */
public final class TabularWriter {

    static final String FORMULA_START = "=+-@\t\r";

    /** One sheet to write: its name, header row and data rows (null cells are written blank). */
    public record SheetData(String name, List<String> headers, List<List<String>> rows) {
    }

    private TabularWriter() {
    }

    public static byte[] xlsx(List<SheetData> sheets) {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(200);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle bold = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            bold.setFont(font);
            for (SheetData data : sheets) {
                SXSSFSheet sheet = workbook.createSheet(data.name());
                var header = sheet.createRow(0);
                for (int c = 0; c < data.headers().size(); c++) {
                    var cell = header.createCell(c);
                    cell.setCellValue(data.headers().get(c));
                    cell.setCellStyle(bold);
                }
                sheet.createFreezePane(0, 1);
                int r = 1;
                for (List<String> row : data.rows()) {
                    var line = sheet.createRow(r++);
                    for (int c = 0; c < row.size(); c++) {
                        String value = row.get(c);
                        if (value != null && !value.isEmpty()) {
                            line.createCell(c).setCellValue(value.length() > 32_000 ? value.substring(0, 32_000)
                                    : value);
                        }
                    }
                }
            }
            workbook.write(out);
            workbook.dispose();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] csv(List<String> headers, List<List<String>> rows) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
             CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT)) {
            printer.printRecord(headers);
            for (List<String> row : rows) {
                printer.printRecord(row.stream().map(TabularWriter::escape).toList());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    static String escape(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return FORMULA_START.indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
    }
}
