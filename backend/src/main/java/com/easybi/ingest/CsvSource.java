package com.easybi.ingest;

import com.easybi.connector.ConnectorFields;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * A delimited text file, streamed. A byte order mark decides the encoding (else the {@code encoding} setting);
 * {@code delimiter} "auto" picks the candidate (comma, semicolon, tab, pipe) found the same number of times on the
 * first lines. Blank lines are skipped; short rows are padded, extra cells dropped.
 */
public final class CsvSource implements RowSource {

    static final List<Character> CANDIDATES = List.of(',', ';', '\t', '|');
    private static final int SNIFF_CHARS = 64 * 1024;

    private final Path file;
    private final Map<String, Object> options;
    private final int maxColumns;
    private Character detectedDelimiter;
    private Charset detectedCharset;

    public CsvSource(Path file, Map<String, Object> options, int maxColumns) {
        this.file = file;
        this.options = options;
        this.maxColumns = maxColumns;
    }

    /** The delimiter used (after detection), once read. */
    public Character delimiter() {
        return detectedDelimiter;
    }

    public Charset charset() {
        return detectedCharset;
    }

    @Override
    public void read(RowHandler handler) throws IOException {
        try (InputStream raw = Files.newInputStream(file);
             BufferedReader reader = reader(raw)) {
            for (long skip = ConnectorFields.number(options, "skipRows", 0); skip > 0; skip--) {
                if (reader.readLine() == null) {
                    break;
                }
            }
            char delimiter = delimiter(reader);
            detectedDelimiter = delimiter;
            String quote = ConnectorFields.string(options, "quoteChar");
            CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter)
                    .setQuote(quote == null || quote.isEmpty() ? '"' : quote.charAt(0))
                    .setIgnoreEmptyLines(true).setIgnoreSurroundingSpaces(false).get();
            boolean hasHeader = ConnectorFields.bool(options, "hasHeader", true);
            try (CSVParser parser = CSVParser.parse(reader, format)) {
                List<String> header = null;
                for (CSVRecord record : parser) {
                    List<String> values = Arrays.asList(record.values());
                    if (header == null) {
                        if (values.size() > maxColumns) {
                            throw ConnectorFields.bad("The file has more than " + maxColumns + " columns");
                        }
                        header = hasHeader ? values : numbered(values.size());
                        handler.header(header);
                        if (hasHeader) {
                            continue;
                        }
                    }
                    if (!handler.row(fit(values, header.size()))) {
                        return;
                    }
                }
                if (header == null) {
                    throw ConnectorFields.bad("The file is empty");
                }
            } catch (IllegalStateException | java.io.UncheckedIOException e) {
                throw ConnectorFields.bad("The file could not be read as CSV: " + e.getMessage());
            }
        }
    }

    private BufferedReader reader(InputStream raw) throws IOException {
        PushbackInputStream in = new PushbackInputStream(raw, 3);
        byte[] bom = new byte[3];
        int n = in.readNBytes(bom, 0, 3);
        Charset charset;
        int skip = 0;
        if (n >= 3 && (bom[0] & 0xFF) == 0xEF && (bom[1] & 0xFF) == 0xBB && (bom[2] & 0xFF) == 0xBF) {
            charset = StandardCharsets.UTF_8;
            skip = 3;
        } else if (n >= 2 && (bom[0] & 0xFF) == 0xFE && (bom[1] & 0xFF) == 0xFF) {
            charset = StandardCharsets.UTF_16BE;
            skip = 2;
        } else if (n >= 2 && (bom[0] & 0xFF) == 0xFF && (bom[1] & 0xFF) == 0xFE) {
            charset = StandardCharsets.UTF_16LE;
            skip = 2;
        } else {
            charset = configuredCharset();
        }
        if (n > skip) {
            in.unread(bom, skip, n - skip);
        }
        detectedCharset = charset;
        return new BufferedReader(new InputStreamReader(in, charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)),
                SNIFF_CHARS * 2);
    }

    private Charset configuredCharset() {
        String name = ConnectorFields.string(options, "encoding");
        try {
            return name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw ConnectorFields.bad("Unknown encoding '" + name + "'");
        }
    }

    private char delimiter(BufferedReader reader) throws IOException {
        String configured = ConnectorFields.string(options, "delimiter");
        if (configured != null && !configured.equals("auto") && !configured.isEmpty()) {
            return configured.equals("\\t") || configured.equalsIgnoreCase("tab") ? '\t' : configured.charAt(0);
        }
        reader.mark(SNIFF_CHARS + 1);
        char[] buffer = new char[SNIFF_CHARS];
        int read = reader.read(buffer, 0, SNIFF_CHARS);
        reader.reset();
        return read <= 0 ? ',' : sniff(new String(buffer, 0, read));
    }

    /** The candidate found on every one of the first lines, equally often; else the most frequent one. */
    static char sniff(String sample) {
        String[] lines = sample.split("\\r?\\n");
        int usable = Math.min(lines.length - (lines.length > 1 ? 1 : 0), 20); // the last line may be cut off
        char best = ',';
        int bestScore = -1;
        for (char c : CANDIDATES) {
            int min = Integer.MAX_VALUE;
            int max = 0;
            int total = 0;
            int counted = 0;
            for (int i = 0; i < Math.max(usable, 1) && i < lines.length; i++) {
                if (lines[i].isBlank()) {
                    continue;
                }
                int count = countOutsideQuotes(lines[i], c);
                min = Math.min(min, count);
                max = Math.max(max, count);
                total += count;
                counted++;
            }
            if (counted == 0 || total == 0) {
                continue;
            }
            int score = (min == max ? 1_000_000 : 0) + total;
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private static int countOutsideQuotes(String line, char c) {
        int count = 0;
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                quoted = !quoted;
            } else if (ch == c && !quoted) {
                count++;
            }
        }
        return count;
    }

    static List<String> numbered(int count) {
        List<String> names = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            names.add("column_" + i);
        }
        return names;
    }

    static List<String> fit(List<String> values, int size) {
        List<String> row = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String v = i < values.size() ? values.get(i) : null;
            row.add(v == null || v.isEmpty() ? null : v);
        }
        return row;
    }
}
