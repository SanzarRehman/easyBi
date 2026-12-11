package com.easybi.ingest;

import com.easybi.connector.ConnectorFields;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

/**
 * One sheet of an .xlsx workbook, read with POI's streaming (SAX) reader, so a large sheet never sits in memory.
 * Date cells come out as ISO dates, numbers as plain decimals. Zip bombs are refused by POI's inflate-ratio and
 * entry-size checks; the number of columns is capped and the importer caps rows.
 */
public final class ExcelSource implements RowSource {

    private static final Pattern RANGE = Pattern.compile("([A-Za-z]{1,3})(\\d{1,7})(?::([A-Za-z]{1,3})(\\d{1,7})?)?");

    static {
        // A compressed entry may not expand more than 100 times, nor beyond 1 GB.
        ZipSecureFile.setMinInflateRatio(0.01);
        ZipSecureFile.setMaxEntrySize(1L << 30);
    }

    private final Path file;
    private final Map<String, Object> options;
    private final int maxColumns;

    public ExcelSource(Path file, Map<String, Object> options, int maxColumns) {
        this.file = file;
        this.options = options;
        this.maxColumns = maxColumns;
    }

    /** Sheet names in workbook order. */
    public static List<String> sheets(Path file) throws IOException {
        try (OPCPackage pkg = open(file)) {
            XSSFReader reader = new XSSFReader(pkg);
            XSSFReader.SheetIterator it = (XSSFReader.SheetIterator) reader.getSheetsData();
            List<String> names = new ArrayList<>();
            while (it.hasNext()) {
                try (InputStream ignored = it.next()) {
                    names.add(it.getSheetName());
                }
            }
            return names;
        } catch (OpenXML4JException e) {
            throw ConnectorFields.bad("The file is not a valid .xlsx workbook");
        }
    }

    @Override
    public void read(RowHandler handler) throws IOException {
        String wanted = ConnectorFields.string(options, "sheet");
        Range range = range(ConnectorFields.string(options, "range"));
        boolean hasHeader = ConnectorFields.bool(options, "hasHeader", true);
        try (OPCPackage pkg = open(file)) {
            XSSFReader reader = new XSSFReader(pkg);
            StylesTable styles = reader.getStylesTable();
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            XSSFReader.SheetIterator it = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (it.hasNext()) {
                try (InputStream sheet = it.next()) {
                    if (wanted == null || wanted.equals(it.getSheetName())) {
                        parse(sheet, styles, strings, new Collector(handler, range, hasHeader, maxColumns));
                        return;
                    }
                }
            }
            throw ConnectorFields.bad("The workbook has no sheet named '" + wanted + "'");
        } catch (OpenXML4JException | SAXException e) {
            throw ConnectorFields.bad("The file is not a valid .xlsx workbook");
        }
    }

    private static void parse(InputStream sheet, StylesTable styles, ReadOnlySharedStringsTable strings,
                              Collector collector) throws IOException, SAXException {
        try {
            XMLReader xml = XMLHelper.newXMLReader();
            xml.setContentHandler(new XSSFSheetXMLHandler(styles, null, strings, collector, new IsoFormatter(),
                    false));
            xml.parse(new InputSource(sheet));
        } catch (Stop stop) {
            // the handler has seen enough
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
        collector.finish();
    }

    private static OPCPackage open(Path file) throws IOException {
        try {
            return OPCPackage.open(file.toFile(), PackageAccess.READ);
        } catch (InvalidFormatException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException e) {
            throw ConnectorFields.bad("The file is not a valid .xlsx workbook");
        }
    }

    /** 0-based bounds; {@code lastRow}/{@code lastCol} -1 for open-ended. */
    record Range(int firstRow, int firstCol, int lastRow, int lastCol) {
        static final Range ALL = new Range(0, 0, -1, -1);
    }

    static Range range(String text) {
        if (text == null || text.isBlank()) {
            return Range.ALL;
        }
        Matcher m = RANGE.matcher(text.trim());
        if (!m.matches()) {
            throw ConnectorFields.bad("The range must look like B3:H200, B3:H or B3");
        }
        int firstCol = CellReference.convertColStringToIndex(m.group(1).toUpperCase());
        int firstRow = Integer.parseInt(m.group(2)) - 1;
        int lastCol = m.group(3) == null ? -1 : CellReference.convertColStringToIndex(m.group(3).toUpperCase());
        int lastRow = m.group(4) == null ? -1 : Integer.parseInt(m.group(4)) - 1;
        if (firstRow < 0 || (lastCol >= 0 && lastCol < firstCol) || (lastRow >= 0 && lastRow < firstRow)) {
            throw ConnectorFields.bad("The range must start at its top-left cell");
        }
        return new Range(firstRow, firstCol, lastRow, lastCol);
    }

    private static final class Stop extends RuntimeException {
        Stop() {
            super(null, null, false, false);
        }
    }

    /** Turns SAX cell events into rows within the range. */
    private static final class Collector implements SheetContentsHandler {
        private final RowHandler handler;
        private final Range range;
        private final boolean hasHeader;
        private final int maxColumns;
        private TreeMap<Integer, String> cells;
        private int width = -1;
        private int nextColumn;
        private boolean headerSent;

        Collector(RowHandler handler, Range range, boolean hasHeader, int maxColumns) {
            this.handler = handler;
            this.range = range;
            this.hasHeader = hasHeader;
            this.maxColumns = maxColumns;
        }

        @Override
        public void startRow(int rowNum) {
            if (range.lastRow() >= 0 && rowNum > range.lastRow()) {
                throw new Stop();
            }
            cells = rowNum >= range.firstRow() ? new TreeMap<>() : null;
            nextColumn = 0;
        }

        @Override
        public void cell(String reference, String value, XSSFComment comment) {
            int col = reference == null ? nextColumn : new CellReference(reference).getCol();
            nextColumn = col + 1;
            if (cells == null || col < range.firstCol() || (range.lastCol() >= 0 && col > range.lastCol())) {
                return;
            }
            int offset = col - range.firstCol();
            if (offset >= maxColumns) {
                throw ConnectorFields.bad("The sheet has more than " + maxColumns + " columns");
            }
            if (value != null && !value.isEmpty()) {
                cells.put(offset, value);
            }
        }

        @Override
        public void endRow(int rowNum) {
            if (cells == null || cells.isEmpty()) {
                return;
            }
            if (!headerSent) {
                width = range.lastCol() >= 0 ? range.lastCol() - range.firstCol() + 1 : cells.lastKey() + 1;
                List<String> header = new ArrayList<>();
                for (int i = 0; i < width; i++) {
                    header.add(hasHeader ? cells.get(i) : "column_"
                            + CellReference.convertNumToColString(range.firstCol() + i).toLowerCase());
                }
                handler.header(header);
                headerSent = true;
                if (hasHeader) {
                    return;
                }
            }
            List<String> row = new ArrayList<>(width);
            for (int i = 0; i < width; i++) {
                row.add(cells.get(i));
            }
            if (!handler.row(row)) {
                throw new Stop();
            }
        }

        void finish() {
            if (!headerSent) {
                throw ConnectorFields.bad("The sheet (or range) is empty");
            }
        }
    }

    /** Dates as ISO text and numbers as plain decimals, whatever the cell's display format. */
    static final class IsoFormatter extends DataFormatter {
        @Override
        public String formatRawCellContents(double value, int formatIndex, String formatString) {
            if (DateUtil.isADateFormat(formatIndex, formatString) && DateUtil.isValidExcelDate(value)) {
                LocalDateTime t = DateUtil.getLocalDateTime(value);
                boolean timeOfDay = t.toLocalTime().toSecondOfDay() != 0 || t.getNano() != 0;
                return timeOfDay ? t.toString().replace('T', ' ') : t.toLocalDate().toString();
            }
            return plain(value);
        }

        static String plain(double value) {
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                return null;
            }
            BigDecimal d = new BigDecimal(Double.toString(value)).stripTrailingZeros();
            return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
        }
    }
}
