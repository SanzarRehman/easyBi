package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CSV and Excel reading, and the upload store. */
class FileSourceTest {

    @TempDir
    Path dir;

    /** Everything a source pushes: the header first, then the rows. */
    private static List<List<String>> read(RowSource source) throws IOException {
        List<List<String>> out = new ArrayList<>();
        source.read(new RowSource.RowHandler() {
            @Override
            public void header(List<String> sourceNames) {
                out.add(sourceNames);
            }

            @Override
            public boolean row(List<String> values) {
                out.add(values);
                return true;
            }
        });
        return out;
    }

    private Path file(String name, byte[] content) throws IOException {
        Path p = dir.resolve(name);
        Files.write(p, content);
        return p;
    }

    private Path csv(String text, Charset charset) throws IOException {
        return file("data.csv", text.getBytes(charset));
    }

    private static Map<String, Object> options(Object... pairs) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }

    @Test
    void csvDetectsTheDelimiterAndHandlesQuotes() throws IOException {
        CsvSource source = new CsvSource(csv("name;amount;note\n\"Smith; J\";1,5;\"say \"\"hi\"\"\"\nLee;2;\n",
                StandardCharsets.UTF_8), Map.of(), 100);
        assertThat(read(source)).containsExactly(List.of("name", "amount", "note"),
                List.of("Smith; J", "1,5", "say \"hi\""), java.util.Arrays.asList("Lee", "2", null));
        assertThat(source.delimiter()).isEqualTo(';');
        assertThat(source.charset()).isEqualTo(StandardCharsets.UTF_8);
        assertThat(CsvSource.sniff("a\tb\tc\n1\t2\t3\n")).isEqualTo('\t');
        assertThat(CsvSource.sniff("a|b\n1|2\n")).isEqualTo('|');
        assertThat(CsvSource.sniff("single\n")).isEqualTo(',');
    }

    @Test
    void csvHonoursBomEncodingSkipRowsAndHeaderOptions() throws IOException {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = "id,name\n1,Zoë\n".getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, withBom, 0, 3);
        System.arraycopy(body, 0, withBom, 3, body.length);
        assertThat(read(new CsvSource(file("bom.csv", withBom), Map.of(), 10)))
                .containsExactly(List.of("id", "name"), List.of("1", "Zoë"));

        CsvSource utf16 = new CsvSource(file("u16.csv", "﻿a,b\n1,2\n".getBytes(StandardCharsets.UTF_16LE)),
                Map.of(), 10);
        assertThat(read(utf16)).containsExactly(List.of("a", "b"), List.of("1", "2"));
        assertThat(utf16.charset()).isEqualTo(StandardCharsets.UTF_16LE);

        Path latin = csv("x,y\nMüller,1\n", Charset.forName("windows-1252"));
        assertThat(read(new CsvSource(latin, options("encoding", "windows-1252"), 10)).get(1))
                .containsExactly("Müller", "1");

        Path skipped = csv("Report of 2024\n\na|b\n1|2\n3\n", StandardCharsets.UTF_8);
        assertThat(read(new CsvSource(skipped, options("skipRows", 2L, "delimiter", "|", "hasHeader", false), 10)))
                .containsExactly(List.of("column_1", "column_2"), List.of("a", "b"), List.of("1", "2"),
                        java.util.Arrays.asList("3", null));
        assertThat(read(new CsvSource(csv("a\tb\n1\t2\n", StandardCharsets.UTF_8), options("delimiter", "\\t"),
                10))).containsExactly(List.of("a", "b"), List.of("1", "2"));
        assertThat(read(new CsvSource(csv("a,b\n'x,y',2\n", StandardCharsets.UTF_8), options("quoteChar", "'"),
                10)).get(1)).containsExactly("x,y", "2");
    }

    @Test
    void csvRejectsBadInput() throws IOException {
        assertThatThrownBy(() -> read(new CsvSource(csv("", StandardCharsets.UTF_8), Map.of(), 10)))
                .isInstanceOf(ApiException.class).hasMessage("The file is empty");
        assertThatThrownBy(() -> read(new CsvSource(csv("a,b,c\n", StandardCharsets.UTF_8), Map.of(), 2)))
                .hasMessageContaining("more than 2 columns");
        assertThatThrownBy(() -> read(new CsvSource(csv("a\n", StandardCharsets.UTF_8),
                options("encoding", "no-such-charset"), 2))).hasMessageContaining("Unknown encoding");
        assertThatThrownBy(() -> read(new CsvSource(csv("a,b\n\"open,1\n", StandardCharsets.UTF_8), Map.of(), 9)))
                .hasMessageContaining("could not be read as CSV");
    }

    @Test
    void sampleStopsEarlyAndKeepsPreviewRows() throws IOException {
        StringBuilder text = new StringBuilder("n,d\n");
        for (int i = 1; i <= 500; i++) {
            text.append(i).append(",2024-01-").append(String.format("%02d", i % 28 + 1)).append('\n');
        }
        text.append("oops,x\n");
        Inference.Sample s = Inference.sample(new CsvSource(csv(text.toString(), StandardCharsets.UTF_8), Map.of(),
                10), Values.Parsing.DEFAULT, 500, 5);
        assertThat(s.rows()).hasSize(5);
        assertThat(s.columns()).extracting(ImportApi.ColumnView::type)
                .as("the bad last row is past the sample").containsExactly(ColumnType.INTEGER, ColumnType.DATE);
    }

    private Path workbook() throws IOException {
        Path p = dir.resolve("book.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(p)) {
            CellStyle date = wb.createCellStyle();
            date.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd.mm.yyyy"));
            CellStyle stamp = wb.createCellStyle();
            stamp.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd hh:mm"));
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("#,##0.00 €"));
            wb.createSheet("Notes").createRow(0).createCell(0).setCellValue("ignore me");
            Sheet s = wb.createSheet("Sales");
            s.createRow(0).createCell(0).setCellValue("Sales report");
            Row h = s.createRow(2);
            h.createCell(1).setCellValue("Day");
            h.createCell(2).setCellValue("Amount");
            h.createCell(3).setCellValue("Paid");
            h.createCell(4).setCellValue("At");
            Row r = s.createRow(3);
            r.createCell(1).setCellValue(LocalDate.of(2024, 1, 31));
            r.getCell(1).setCellStyle(date);
            r.createCell(2).setCellValue(1234.5);
            r.getCell(2).setCellStyle(money);
            r.createCell(3).setCellValue(true);
            r.createCell(4).setCellValue(LocalDateTime.of(2024, 1, 31, 9, 30));
            r.getCell(4).setCellStyle(stamp);
            Row r2 = s.createRow(4);
            r2.createCell(1).setCellFormula("DATE(2024,2,1)");
            r2.createCell(2).setCellValue(3);
            Row r3 = s.createRow(6);
            r3.createCell(2).setCellValue("x");
            wb.write(out);
        }
        return p;
    }

    @Test
    void excelReadsASheetRangeAsIsoTextAndPlainNumbers() throws IOException {
        Path book = workbook();
        assertThat(ExcelSource.sheets(book)).containsExactly("Notes", "Sales");
        List<List<String>> rows = read(new ExcelSource(book, options("sheet", "Sales", "range", "B3:E6"), 50));
        assertThat(rows.get(0)).containsExactly("Day", "Amount", "Paid", "At");
        assertThat(rows.get(1)).containsExactly("2024-01-31", "1234.5", "TRUE", "2024-01-31 09:30");
        assertThat(rows.get(2).get(1)).isEqualTo("3");
        assertThat(rows).as("row 7 is outside the range").hasSize(3);

        List<List<String>> noHeader = read(new ExcelSource(book, options("sheet", "Sales", "range", "C4:C5",
                "hasHeader", false), 50));
        assertThat(noHeader).containsExactly(List.of("column_c"), List.of("1234.5"), List.of("3"));
        assertThat(read(new ExcelSource(book, Map.of(), 50))).containsExactly(List.of("ignore me"));
    }

    @Test
    void excelRejectsBadInput() throws IOException {
        Path book = workbook();
        assertThatThrownBy(() -> read(new ExcelSource(book, options("sheet", "Missing"), 50)))
                .hasMessageContaining("no sheet named 'Missing'");
        assertThatThrownBy(() -> read(new ExcelSource(book, options("sheet", "Sales", "range", "B3:E6"), 2)))
                .hasMessageContaining("more than 2 columns");
        assertThatThrownBy(() -> read(new ExcelSource(book, options("sheet", "Sales", "range", "Z90"), 50)))
                .hasMessageContaining("empty");
        assertThatThrownBy(() -> ExcelSource.range("3B")).hasMessageContaining("B3:H200");
        assertThatThrownBy(() -> ExcelSource.range("C3:B4")).hasMessageContaining("top-left");
        assertThat(ExcelSource.range("b3:h")).isEqualTo(new ExcelSource.Range(2, 1, -1, 7));
        Path notZip = file("fake.xlsx", "hello".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> ExcelSource.sheets(notZip)).hasMessageContaining("not a valid .xlsx");
        assertThat(ExcelSource.IsoFormatter.plain(1e20)).isEqualTo("100000000000000000000");
        assertThat(ExcelSource.IsoFormatter.plain(Double.NaN)).isNull();
    }

    private UploadStore store(Path temp) {
        Clock clock = Clock.fixed(Instant.parse("2026-05-14T10:00:00Z"), ZoneOffset.UTC);
        return new UploadStore(new IngestProperties(new IngestProperties.Files(1, temp.toString(), 1), null, null,
                null), new AppClock(clock, "UTC"));
    }

    @Test
    void uploadsBelongToTheirConnectionAndUserAndAreDeleted() throws IOException {
        Path temp = dir.resolve("uploads");
        Files.createDirectories(temp);
        Files.writeString(temp.resolve("old.upload"), "leftover");
        UploadStore store = store(temp);
        assertThat(temp.resolve("old.upload")).doesNotExist();

        UploadStore.Upload u = store.save(5, 7, new MockMultipartFile("file", "dir/a.csv", "text/csv",
                "a,b\n".getBytes(StandardCharsets.UTF_8)), false);
        assertThat(u.fileName()).isEqualTo("a.csv");
        assertThat(u.path()).exists().hasParent(temp.toAbsolutePath().normalize());
        assertThat(store.require(u.id(), 5, 7)).isEqualTo(u);
        assertThatThrownBy(() -> store.require(u.id(), 5, 8)).isInstanceOf(ApiException.class)
                .hasMessageContaining("no longer exists");
        assertThatThrownBy(() -> store.require(u.id(), 6, 7)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> store.require("../../etc/passwd", 5, 7)).isInstanceOf(ApiException.class);

        store.connectionDeleted(new com.easybi.connection.ConnectionDeleted(5, "k"));
        assertThat(u.path()).doesNotExist();
        assertThat(store.size()).isZero();

        UploadStore.Upload v = store.save(5, 7, new MockMultipartFile("file", "b.csv", null, new byte[] {1}),
                false);
        store.destroy();
        assertThat(v.path()).doesNotExist();
    }

    @Test
    void uploadsAreCheckedForSizeAndWorkbookFormat() throws IOException {
        UploadStore store = store(dir.resolve("u2"));
        assertThatThrownBy(() -> store.save(1, 1, new MockMultipartFile("file", new byte[0]), false))
                .hasMessage("The file is empty");
        assertThatThrownBy(() -> store.save(1, 1, new MockMultipartFile("file", "big.csv", null,
                new byte[1024 * 1024 + 1]), false)).hasMessageContaining("upload limit of 1 MB");
        byte[] ole = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0};
        assertThatThrownBy(() -> store.save(1, 1, new MockMultipartFile("file", "old.xls", null, ole), true))
                .hasMessageContaining(".xls workbooks are not supported");
        assertThatThrownBy(() -> store.save(1, 1, new MockMultipartFile("file", "x.xlsx", null,
                "text".getBytes(StandardCharsets.UTF_8)), true)).hasMessageContaining("not an .xlsx");
        assertThat(store.save(1, 1, new MockMultipartFile("file", "ok.xlsx", null, Files.readAllBytes(workbook())),
                true).fileName()).isEqualTo("ok.xlsx");
        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void oldUploadsExpire() throws IOException {
        Path temp = dir.resolve("u3");
        MutableTestClock clock = new MutableTestClock(Instant.parse("2026-05-14T10:00:00Z"));
        UploadStore store = new UploadStore(new IngestProperties(new IngestProperties.Files(1, temp.toString(), 1),
                null, null, null), new AppClock(clock, "UTC"));
        UploadStore.Upload u = store.save(1, 1, new MockMultipartFile("file", "a.csv", null, new byte[] {1}), false);
        store.expire();
        assertThat(u.path()).exists();
        clock.now = clock.now.plusSeconds(120);
        store.expire();
        assertThat(u.path()).doesNotExist();
    }

    private static final class MutableTestClock extends Clock {
        Instant now;

        MutableTestClock(Instant now) {
            this.now = now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
