package com.easybi.knowledge.docs;

import com.easybi.common.ApiException;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import com.easybi.knowledge.docs.DocumentText.Chunk;
import com.easybi.knowledge.docs.DocumentText.Extracted;
import com.easybi.knowledge.docs.DocumentText.Type;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentUnitTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode node(String text) {
        return json.readTree(text);
    }

    // ---- text ----------------------------------------------------------------------------------------------------

    @Test
    void typesComeFromTheFileName() {
        assertThat(DocumentText.type("a.PDF")).isEqualTo(Type.PDF);
        assertThat(DocumentText.type("a.docx")).isEqualTo(Type.DOCX);
        assertThat(DocumentText.type("notes.md")).isEqualTo(Type.TEXT);
        assertThat(DocumentText.type("x.markdown")).isEqualTo(Type.TEXT);
        assertThat(DocumentText.type("x.txt")).isEqualTo(Type.TEXT);
        assertThatThrownBy(() -> DocumentText.type("a.doc")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> DocumentText.type(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void readsPdfPagesAndKeepsThePage() throws IOException {
        Extracted text = DocumentText.extract(Type.PDF, pdf("Orders are placed by customers.", "Refunds return money."),
                6000);
        assertThat(text.pages()).isEqualTo(2);
        assertThat(text.chunks()).extracting(Chunk::page).containsExactly(1, 2);
        assertThat(text.chunks().get(1).text()).contains("Refunds return money.");
        assertThat(text.chars()).isPositive();
        assertThatThrownBy(() -> DocumentText.extract(Type.PDF, pdf(), 6000)).hasMessageContaining("OCR");
        assertThatThrownBy(() -> DocumentText.extract(Type.PDF, "not a pdf".getBytes(StandardCharsets.UTF_8), 6000))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void readsWordParagraphsAndTables() throws IOException {
        byte[] bytes;
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("Status codes of an order:");
            doc.createParagraph();
            XWPFTable table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("P");
            table.getRow(0).getCell(1).setText("paid");
            table.getRow(1).getCell(0).setText("O");
            table.getRow(1).getCell(1).setText("open");
            doc.write(out);
            bytes = out.toByteArray();
        }
        Extracted text = DocumentText.extract(Type.DOCX, bytes, 6000);
        assertThat(text.pages()).isNull();
        assertThat(text.chunks().getFirst().text()).contains("Status codes of an order:", "P\tpaid", "O\topen");
        assertThatThrownBy(() -> DocumentText.extract(Type.DOCX, new byte[] {1, 2, 3}, 6000))
                .hasMessageContaining("Word file");
    }

    @Test
    void readsUtf8TextOnly() {
        Extracted text = DocumentText.extract(Type.TEXT, "Ünïcode\r\nline\u0007two\n\n\n\nend  \n"
                .getBytes(StandardCharsets.UTF_8), 6000);
        assertThat(text.chunks().getFirst().text()).isEqualTo("Ünïcode\nline two\n\nend");
        assertThatThrownBy(() -> DocumentText.extract(Type.TEXT, new byte[] {(byte) 0xff, (byte) 0xfe, 0x41}, 6000))
                .hasMessageContaining("UTF-8");
        assertThatThrownBy(() -> DocumentText.extract(Type.TEXT, "  \n ".getBytes(StandardCharsets.UTF_8), 6000))
                .hasMessageContaining("no text");
    }

    @Test
    void chunksBreakAtParagraphsThenLinesThenSentences() {
        String text = "a".repeat(600) + "\n\n" + "b".repeat(600) + "\n" + "c".repeat(600) + ". " + "d".repeat(900);
        List<Chunk> chunks = DocumentText.extract(Type.TEXT, text.getBytes(StandardCharsets.UTF_8), 1000).chunks();
        assertThat(chunks.get(0).text()).isEqualTo("a".repeat(600));
        assertThat(chunks.get(1).text()).isEqualTo("b".repeat(600));
        assertThat(chunks.get(2).text()).endsWith("c.");
        assertThat(chunks).extracting(Chunk::idx).containsExactly(0, 1, 2, 3);
        List<Chunk> hard = DocumentText.extract(Type.TEXT, "x".repeat(2500).getBytes(StandardCharsets.UTF_8), 1000)
                .chunks();
        assertThat(hard).extracting(c -> c.text().length()).containsExactly(1000, 1000, 500);
    }

    private static byte[] pdf(String... pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String line : pages) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(72, 700);
                    content.showText(line);
                    content.endText();
                }
            }
            if (pages.length == 0) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    // ---- facts ---------------------------------------------------------------------------------------------------

    @Test
    void cleansEachKindAndGivesItsKey() {
        FactModel.Clean term = FactModel.clean(FactKind.TERM, node("""
                {"name": "  Net   revenue ", "definition": "Money\\u0007 kept.", "synonyms": ["NR", "", 3],
                 "extra": "dropped"}"""));
        assertThat(term.key()).isEqualTo("term:net revenue");
        assertThat(term.payload().get("name").asString()).isEqualTo("Net revenue");
        assertThat(term.payload().get("definition").asString()).isEqualTo("Money kept.");
        assertThat(term.payload().get("synonyms")).hasSize(2);
        assertThat(term.payload().has("extra")).isFalse();

        FactModel.Clean metric = FactModel.clean(FactKind.METRIC, node("""
                {"name": "Revenue", "table": "Orders", "expression": "SUM([amount])", "unit": "USD"}"""));
        assertThat(metric.table()).isEqualTo("Orders");
        assertThat(metric.payload().has("filter")).isFalse();

        FactModel.Clean column = FactModel.clean(FactKind.COLUMN, node("""
                {"table": "orders", "column": "Status", "description": "State",
                 "values": [{"value": "P", "meaning": "paid"}, {"value": "", "meaning": "x"}, {"value": "Q"}]}"""));
        assertThat(column.key()).isEqualTo("column:orders.status");
        assertThat(column.payload().get("values")).hasSize(1);

        FactModel.Clean join = FactModel.clean(FactKind.JOIN, node("""
                {"fromTable": "orders", "fromColumns": ["customer_id"], "toTable": "customer", "toColumns": ["id"]}"""));
        FactModel.Clean reverse = FactModel.clean(FactKind.JOIN, node("""
                {"fromTable": "customer", "fromColumns": ["id"], "toTable": "orders", "toColumns": ["customer_id"]}"""));
        assertThat(join.key()).isEqualTo(reverse.key());

        FactModel.Clean change = FactModel.clean(FactKind.CHANGE, node("""
                {"action": "rename", "summary": "Orders get a channel", "tables": ["orders", "channel"]}"""));
        assertThat(change.payload().get("action").asString()).isEqualTo("OTHER");
        assertThat(change.table()).isEqualTo("orders");
        assertThat(FactModel.tables(FactKind.CHANGE, change.payload())).containsExactly("orders", "channel");
        assertThat(FactModel.tables(FactKind.JOIN, join.payload())).containsExactly("orders", "customer");
        assertThat(FactModel.tables(FactKind.TERM, term.payload())).isEmpty();
        FactModel.Clean table = FactModel.clean(FactKind.TABLE, node("{\"table\": \"orders\", \"description\": \"x\"}"));
        assertThat(FactModel.tables(FactKind.TABLE, table.payload())).containsExactly("orders");
    }

    @Test
    void refusesFactsWithoutTheirRequiredFields() {
        assertThatThrownBy(() -> FactModel.clean(FactKind.TERM, node("{\"name\": \"x\"}")))
                .hasMessageContaining("definition");
        assertThatThrownBy(() -> FactModel.clean(FactKind.JOIN, node("""
                {"fromTable": "a", "fromColumns": ["x", "y"], "toTable": "b", "toColumns": ["id"]}""")))
                .hasMessageContaining("same number");
        assertThatThrownBy(() -> FactModel.clean(FactKind.TABLE, node("[]"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> FactModel.clean(null, node("{}"))).isInstanceOf(ApiException.class);
    }

    @Test
    void keepsOnlyFactsWhoseQuoteIsInTheDocument() {
        List<Chunk> chunks = List.of(new Chunk(0, 1, "Orders are placed by cus-\ntomers. Status P means “paid”."),
                new Chunk(1, 2, "Refunds return money to customers."));
        JsonNode answer = node("""
                {"facts": [
                  {"kind": "TERM", "chunk": 0, "quote": "Orders are placed by customers.", "name": "Order",
                   "definition": "A purchase."},
                  {"kind": "COLUMN", "chunk": 0, "quote": "Refunds return money", "table": "refund",
                   "column": "amount", "description": "Money returned."},
                  {"kind": "TERM", "chunk": 0, "quote": "Status P means \\"paid\\"", "name": "Paid",
                   "definition": "Settled."},
                  {"kind": "TERM", "chunk": 1, "quote": "Invented sentence that is nowhere", "name": "X",
                   "definition": "Y"},
                  {"kind": "TERM", "chunk": 0, "quote": "short", "name": "S", "definition": "T"},
                  {"kind": "WHATEVER", "chunk": 0, "quote": "Orders are placed by customers."},
                  {"kind": "TERM", "chunk": 0, "quote": "Orders are placed by customers.", "name": "No definition"}
                ]}""");
        DocumentPrompt.Parsed parsed = DocumentPrompt.parse(answer, chunks);
        assertThat(parsed.facts()).extracting(DocumentPrompt.Found::chunk).containsExactly(0, 1, 0);
        assertThat(parsed.facts().get(1).page()).isEqualTo(2);
        assertThat(parsed.dropped()).isEqualTo(4);
        assertThat(DocumentPrompt.parse(null, chunks).facts()).isEmpty();
        assertThat(DocumentPrompt.parse(node("{\"facts\": 3}"), chunks).dropped()).isZero();
    }

    @Test
    void capsFactsPerCall() {
        StringBuilder facts = new StringBuilder("{\"facts\": [");
        for (int i = 0; i < 30; i++) {
            facts.append(i == 0 ? "" : ",").append("{\"kind\": \"TERM\", \"chunk\": 0, \"quote\": \"the quote text\",")
                    .append("\"name\": \"T").append(i).append("\", \"definition\": \"d\"}");
        }
        DocumentPrompt.Parsed parsed = DocumentPrompt.parse(node(facts + "]}"),
                List.of(new Chunk(0, null, "Here is the quote text.")));
        assertThat(parsed.facts()).hasSize(DocumentPrompt.MAX_FACTS_PER_CALL);
        assertThat(parsed.dropped()).isEqualTo(5);
    }

    @Test
    void helpers() {
        assertThat(DocumentService.baseName("C:\\docs\\cr.pdf")).isEqualTo("cr.pdf");
        assertThat(DocumentService.baseName(" ")).isEqualTo("document");
        assertThat(DocumentService.sha256(new byte[0])).hasSize(64);
        assertThat(FactApplier.bare("\"bpa\".\"orders\"")).isEqualTo("orders");
        assertThat(FactModel.loose("Cus-\ntomer’s  “order”")).isEqualTo("customer s order");
    }
}
