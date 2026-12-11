package com.easybi.metadataio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.easybi.metadataio.io.TabularWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Uploads and downloads for metadata import and export tests. */
final class MetadataHttp {

    private MetadataHttp() {
    }

    /** Posts a multipart import; {@code query} is appended to the URI as is (for example "mode=APPLY"). */
    static MvcTestResult upload(MockMvcTester mvc, MockHttpSession session, String uri, String query,
                                String fileName, byte[] content) {
        return mvc.post().uri(uri + (query == null || query.isEmpty() ? "" : "?" + query)).multipart()
                .file(new MockMultipartFile("file", fileName, "application/octet-stream", content))
                .session(session).with(csrf()).exchange();
    }

    static byte[] download(MockMvcTester mvc, MockHttpSession session, String uri) {
        MvcTestResult result = mvc.get().uri(uri).session(session).exchange();
        assertThat(result).hasStatusOk();
        assertThat(result.getResponse().getHeader("Content-Disposition")).startsWith("attachment");
        return result.getResponse().getContentAsByteArray();
    }

    static byte[] csv(List<String> headers, List<List<String>> rows) {
        return TabularWriter.csv(headers, rows);
    }

    static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** A row of cells; nulls are blank cells. */
    static List<String> row(String... values) {
        return new ArrayList<>(Arrays.asList(values));
    }
}
