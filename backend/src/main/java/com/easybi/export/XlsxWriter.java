package com.easybi.export;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.export.XlsxBook.Column;
import com.easybi.export.XlsxBook.Sheet;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.util.List;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFCell;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;

/**
 * Writes an {@link XlsxBook} as an .xlsx file with Apache POI's streaming writer (only a window of rows is kept in
 * memory). Cells are typed: numbers as numbers, dates and timestamps as Excel dates (text that does not parse stays
 * text), booleans as booleans; masked columns are always text. Headers are bold on violet, frozen and filterable;
 * column widths follow the content (the first rows of it).
 */
public final class XlsxWriter {

    /** Excel's limit on the characters of one cell. */
    static final int MAX_CELL_CHARS = 32_767;
    private static final int WIDTH_SAMPLE_ROWS = 200;
    private static final int MIN_WIDTH = 8;
    private static final int MAX_WIDTH = 60;
    private static final byte[] VIOLET = {(byte) 0x6D, (byte) 0x28, (byte) 0xD9};

    private static final DateTimeFormatter TIMESTAMP = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd")
            .optionalStart().appendLiteral('T').optionalEnd()
            .optionalStart().appendLiteral(' ').optionalEnd()
            .optionalStart().appendPattern("HH:mm")
            .optionalStart().appendPattern(":ss").optionalEnd()
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
            .optionalEnd()
            .parseDefaulting(ChronoField.HOUR_OF_DAY, 0)
            .toFormatter();

    private XlsxWriter() {
    }

    public static byte[] write(XlsxBook book) {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100)) {
            workbook.setCompressTempFiles(true);
            Styles styles = new Styles(workbook);
            for (Sheet sheet : book.sheets()) {
                writeSheet(workbook.createSheet(sheet.name()), sheet, styles);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("The Excel file could not be written", e);
        }
    }

    private static void writeSheet(SXSSFSheet sheet, Sheet data, Styles styles) {
        int r = 0;
        List<Column> columns = data.columns();
        if (!columns.isEmpty()) {
            Row header = sheet.createRow(r++);
            for (int c = 0; c < columns.size(); c++) {
                SXSSFCell cell = (SXSSFCell) header.createCell(c);
                cell.setCellValue(text(columns.get(c).label()));
                cell.setCellStyle(styles.header);
                sheet.setColumnWidth(c, width(columns.get(c), c, data.rows()) * 256);
            }
            sheet.createFreezePane(0, 1);
            for (List<Object> values : data.rows()) {
                Row row = sheet.createRow(r++);
                for (int c = 0; c < columns.size() && c < values.size(); c++) {
                    if (values.get(c) != null) {
                        write((SXSSFCell) row.createCell(c), columns.get(c), values.get(c), styles);
                    }
                }
            }
            if (!data.rows().isEmpty()) {
                sheet.setAutoFilter(new CellRangeAddress(0, r - 1, 0, columns.size() - 1));
            }
        } else {
            sheet.setColumnWidth(0, MAX_WIDTH * 2 * 256);
        }
        if (!data.notes().isEmpty()) {
            if (r > 0) {
                r++;
            }
            for (String note : data.notes()) {
                SXSSFCell cell = (SXSSFCell) sheet.createRow(r++).createCell(0);
                cell.setCellValue(text(note));
                cell.setCellStyle(styles.note);
            }
        }
    }

    /** Writes one value as the column's kind; anything that does not fit is written as text. */
    static void write(SXSSFCell cell, Column column, Object value, Styles styles) {
        if (column.masked()) {
            cell.setCellValue(text(String.valueOf(value)));
            return;
        }
        if (value instanceof Boolean b) {
            cell.setCellValue(b);
            return;
        }
        switch (column.kind()) {
            case NUMBER -> {
                BigDecimal number = number(value);
                if (number == null) {
                    cell.setCellValue(text(String.valueOf(value)));
                } else {
                    cell.setCellValue(number.doubleValue());
                    cell.setCellStyle(integral(number) ? styles.integer : styles.decimal);
                }
            }
            case DATE, TIMESTAMP -> {
                LocalDateTime at = timestamp(value);
                if (at == null) {
                    cell.setCellValue(text(String.valueOf(value)));
                } else if (column.kind() == DataKind.DATE || at.toLocalTime().toSecondOfDay() == 0
                        && at.getNano() == 0) {
                    cell.setCellValue(at.toLocalDate());
                    cell.setCellStyle(styles.date);
                } else {
                    cell.setCellValue(at);
                    cell.setCellStyle(styles.timestamp);
                }
            }
            default -> {
                if (value instanceof Number n) {
                    BigDecimal number = number(n);
                    cell.setCellValue(number.doubleValue());
                    cell.setCellStyle(integral(number) ? styles.integer : styles.decimal);
                } else {
                    cell.setCellValue(text(String.valueOf(value)));
                }
            }
        }
    }

    static BigDecimal number(Object value) {
        if (value instanceof BigDecimal d) {
            return d;
        }
        if (value instanceof Number n) {
            return n instanceof Double || n instanceof Float ? BigDecimal.valueOf(n.doubleValue())
                    : new BigDecimal(n.toString());
        }
        try {
            return new BigDecimal(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** A date or timestamp from the query engine's text ("2024-03-01", "2024-03-01 10:00:00", ISO with offset). */
    static LocalDateTime timestamp(Object value) {
        String text = String.valueOf(value).trim();
        if (value instanceof LocalDate d) {
            return d.atStartOfDay();
        }
        try {
            return LocalDateTime.parse(text, TIMESTAMP);
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(text.replace(' ', 'T')).toLocalDateTime();
            } catch (DateTimeParseException again) {
                String trimmed = text.length() > 3 && text.matches(".*[+-]\\d{2}$") ? text + ":00" : null;
                if (trimmed != null) {
                    try {
                        return OffsetDateTime.parse(trimmed.replace(' ', 'T')).toLocalDateTime();
                    } catch (DateTimeParseException ignored) {
                        return null;
                    }
                }
                return null;
            }
        }
    }

    private static boolean integral(BigDecimal number) {
        return number.signum() == 0 || number.scale() <= 0 || number.stripTrailingZeros().scale() <= 0;
    }

    static String text(String value) {
        return value.length() <= MAX_CELL_CHARS ? value : value.substring(0, MAX_CELL_CHARS - 1) + "…";
    }

    /** Characters wide: the longest of the header and the first rows' values, within limits. */
    static int width(Column column, int index, List<List<Object>> rows) {
        int width = column.label() == null ? 0 : column.label().length() + 2;
        int n = Math.min(rows.size(), WIDTH_SAMPLE_ROWS);
        for (int i = 0; i < n; i++) {
            List<Object> row = rows.get(i);
            Object v = index < row.size() ? row.get(index) : null;
            int length = v == null ? 0 : column.kind().temporal() && !column.masked() ? 19 : String.valueOf(v).length();
            width = Math.max(width, length + 1);
        }
        return Math.clamp(width, MIN_WIDTH, MAX_WIDTH);
    }

    /** The few cell styles of a workbook (Excel limits their number, so they are shared). */
    static final class Styles {
        final CellStyle header;
        final CellStyle note;
        final CellStyle integer;
        final CellStyle decimal;
        final CellStyle date;
        final CellStyle timestamp;

        Styles(SXSSFWorkbook workbook) {
            Font bold = workbook.createFont();
            bold.setBold(true);
            bold.setColor(IndexedColors.WHITE.getIndex());
            XSSFCellStyle h = (XSSFCellStyle) workbook.createCellStyle();
            h.setFont(bold);
            h.setFillForegroundColor(new XSSFColor(VIOLET, null));
            h.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header = h;
            Font italic = workbook.createFont();
            italic.setItalic(true);
            note = workbook.createCellStyle();
            note.setFont(italic);
            short dataFormat;
            integer = workbook.createCellStyle();
            dataFormat = workbook.createDataFormat().getFormat("#,##0");
            integer.setDataFormat(dataFormat);
            decimal = workbook.createCellStyle();
            decimal.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00##"));
            date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
            timestamp = workbook.createCellStyle();
            timestamp.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
        }
    }
}
