package com.easybi.metadataio.io;

import com.easybi.common.ApiException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;

/**
 * Reads metadata files: every sheet of an .xlsx workbook, or one CSV file, as {@link Table}s. Header names are
 * matched case-insensitively ("Term Key" and "term_key" are the same). Rows whose cells are all blank are skipped.
 * A cell written by {@link TabularWriter} with a leading apostrophe (to stop spreadsheet formulas) is read back
 * without it.
 */
public final class TabularReader {

    static {
        // A compressed entry may not expand more than 100 times, nor beyond 1 GB.
        ZipSecureFile.setMinInflateRatio(0.01);
        ZipSecureFile.setMaxEntrySize(1L << 30);
    }

    private TabularReader() {
    }

    /** Every sheet of the workbook by lower-case name, in workbook order. */
    public static Map<String, Table> xlsx(byte[] bytes, int maxRows) {
        Map<String, Table> tables = new LinkedHashMap<>();
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        int total = 0;
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            for (Sheet sheet : workbook) {
                List<String> headers = new ArrayList<>();
                List<Table.Row> rows = new ArrayList<>();
                for (org.apache.poi.ss.usermodel.Row row : sheet) {
                    List<String> cells = new ArrayList<>();
                    for (int c = 0; c < Math.max(row.getLastCellNum(), 0); c++) {
                        cells.add(text(row.getCell(c), formatter));
                    }
                    if (headers.isEmpty()) {
                        if (cells.stream().anyMatch(v -> !v.isBlank())) {
                            cells.forEach(h -> headers.add(header(h)));
                        }
                        continue;
                    }
                    Table.Row data = row(headers, cells, rows.size() + 1);
                    if (data != null) {
                        rows.add(data);
                        total = checkRows(total + 1, maxRows);
                    }
                }
                tables.put(sheet.getSheetName().toLowerCase(Locale.ROOT), new Table(sheet.getSheetName(), headers,
                        rows));
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException api) {
                throw api;
            }
            throw bad("The file is not a valid .xlsx workbook");
        }
        return tables;
    }

    /** A UTF-8 CSV file (comma separated, double quotes, a header row; a byte-order mark is allowed). */
    public static Table csv(byte[] bytes, String name, int maxRows) {
        CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).get();
        try (Reader reader = new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8);
             CSVParser parser = CSVParser.parse(reader, format)) {
            List<String> headers = new ArrayList<>();
            List<Table.Row> rows = new ArrayList<>();
            for (CSVRecord record : parser) {
                List<String> cells = new ArrayList<>();
                record.forEach(cells::add);
                if (headers.isEmpty()) {
                    if (!cells.isEmpty()) {
                        cells.set(0, cells.getFirst().replace("﻿", ""));
                    }
                    cells.forEach(h -> headers.add(header(h)));
                    continue;
                }
                Table.Row data = row(headers, cells, rows.size() + 1);
                if (data != null) {
                    rows.add(data);
                    checkRows(rows.size(), maxRows);
                }
            }
            if (headers.isEmpty()) {
                throw bad("The file is empty");
            }
            return new Table(name, headers, rows);
        } catch (IOException | java.io.UncheckedIOException | IllegalStateException e) {
            throw bad("The file is not a valid CSV file");
        }
    }

    /** Fails with 400 naming the headers a table lacks. */
    public static void require(Table table, String... headers) {
        List<String> missing = new ArrayList<>();
        for (String h : headers) {
            if (!table.has(h)) {
                missing.add(h);
            }
        }
        if (!missing.isEmpty()) {
            throw bad("'" + table.name() + "' lacks the column(s) " + String.join(", ", missing));
        }
    }

    private static Table.Row row(List<String> headers, List<String> cells, int number) {
        if (cells.stream().allMatch(String::isBlank)) {
            return null;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            values.put(headers.get(i), i < cells.size() ? unescape(cells.get(i)) : "");
        }
        return new Table.Row(number, values);
    }

    private static int checkRows(int count, int maxRows) {
        if (count > maxRows) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file has more than " + maxRows + " rows; import it "
                    + "in parts (easybi.metadata.max-import-rows)");
        }
        return count;
    }

    static String header(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    /** "'=SUM(A1)" back to "=SUM(A1)": the apostrophe {@link TabularWriter} adds before formula characters. */
    static String unescape(String value) {
        if (value != null && value.length() > 1 && value.charAt(0) == '\''
                && TabularWriter.FORMULA_START.indexOf(value.charAt(1)) >= 0) {
            return value.substring(1);
        }
        return value == null ? "" : value;
    }

    private static String text(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType()
                : cell.getCellType();
        return switch (type) {
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue()).toUpperCase(Locale.ROOT);
            case NUMERIC -> cell.getCellType() == CellType.FORMULA
                    ? new java.math.BigDecimal(String.valueOf(cell.getNumericCellValue())).stripTrailingZeros()
                    .toPlainString() : formatter.formatCellValue(cell);
            default -> "";
        };
    }

    static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
