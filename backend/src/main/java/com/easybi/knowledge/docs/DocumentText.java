package com.easybi.knowledge.docs;

import com.easybi.common.ApiException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.springframework.http.HttpStatus;

/**
 * Text of an uploaded document, in chunks that keep their page (PDF) so facts can cite it. PDFs are read with
 * PDFBox page by page, Word files (.docx) with POI paragraph by paragraph (tables as tab-separated rows), and
 * text files as UTF-8. Nothing is executed: no macros, scripts or embedded files are opened.
 */
public final class DocumentText {

    public enum Type { PDF, DOCX, TEXT }

    public record Chunk(int idx, Integer page, String text) {
    }

    public record Extracted(Type type, Integer pages, int chars, List<Chunk> chunks) {
    }

    /** Separates pieces of a page; chunks prefer to break here. */
    private static final String BREAK = "\n\n";

    private DocumentText() {
    }

    /** The type from the file name, else 400. */
    public static Type type(String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".pdf")) {
            return Type.PDF;
        }
        if (name.endsWith(".docx")) {
            return Type.DOCX;
        }
        if (name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".markdown")) {
            return Type.TEXT;
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "Upload a PDF, a Word file (.docx) or a text file (.txt, .md)");
    }

    public static Extracted extract(Type type, byte[] bytes, int chunkChars) {
        List<Page> pages = switch (type) {
            case PDF -> pdf(bytes);
            case DOCX -> List.of(new Page(null, docx(bytes)));
            case TEXT -> List.of(new Page(null, text(bytes)));
        };
        List<Chunk> chunks = chunk(pages, chunkChars);
        int chars = chunks.stream().mapToInt(c -> c.text().length()).sum();
        if (chars == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, type == Type.PDF
                    ? "The PDF has no text to read; a scanned PDF needs text recognition (OCR) first"
                    : "The document has no text");
        }
        return new Extracted(type, type == Type.PDF ? pages.size() : null, chars, chunks);
    }

    private record Page(Integer number, String text) {
    }

    private static List<Page> pdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The PDF does not allow copying its text");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<Page> pages = new ArrayList<>();
            int count = document.getNumberOfPages();
            for (int p = 1; p <= count; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                pages.add(new Page(p, normalize(stripper.getText(document))));
            }
            return pages;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The PDF could not be read (damaged or password-protected)");
        }
    }

    private static String docx(byte[] bytes) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder out = new StringBuilder();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = paragraph.getText();
                    if (!text.isBlank()) {
                        out.append(text.strip()).append(BREAK);
                    }
                } else if (element instanceof XWPFTable table) {
                    table.getRows().forEach(row -> {
                        List<String> cells = row.getTableCells().stream()
                                .map(c -> c.getText().replaceAll("\\s+", " ").strip()).toList();
                        out.append(String.join("\t", cells)).append('\n');
                    });
                    out.append('\n');
                }
            }
            return normalize(out.toString());
        } catch (IOException | RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The Word file could not be read");
        }
    }

    private static String text(byte[] bytes) {
        try {
            return normalize(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The text file is not UTF-8");
        }
    }

    /** Unix line ends, no control characters, at most one blank line in a row, no trailing spaces. */
    static String normalize(String text) {
        String clean = text.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cntrl}&&[^\n\t]]", " ")
                .replaceAll("[ \t ]+\n", "\n")
                .replaceAll("\n{3,}", BREAK);
        return clean.strip();
    }

    /**
     * Cuts the text into chunks of at most {@code max} characters. A chunk never spans pages; it breaks at a blank
     * line, else a line end, else a sentence end, else a space, as late as possible.
     */
    static List<Chunk> chunk(List<Page> pages, int max) {
        List<Chunk> chunks = new ArrayList<>();
        for (Page page : pages) {
            String rest = page.text();
            while (!rest.isBlank()) {
                int cut = rest.length() <= max ? rest.length() : cutAt(rest, max);
                String piece = rest.substring(0, cut).strip();
                if (!piece.isEmpty()) {
                    chunks.add(new Chunk(chunks.size(), page.number(), piece));
                }
                rest = rest.substring(cut);
            }
        }
        return chunks;
    }

    private static int cutAt(String text, int max) {
        int floor = max / 2;
        for (String mark : List.of(BREAK, "\n", ". ", " ")) {
            int at = text.lastIndexOf(mark, max - mark.length());
            if (at >= floor) {
                return at + mark.length();
            }
        }
        return max;
    }
}
