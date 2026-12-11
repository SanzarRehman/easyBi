package com.easybi.ai.explain;

import com.easybi.query.QueryDefinition;
import java.util.List;

/** Request and response shapes of "Explain" (insights about a result). */
public final class ExplainApi {

    private ExplainApi() {
    }

    /** Either {@code reportId} (a saved report, run as the caller) or {@code query}; {@code question} is optional. */
    public record ExplainRequest(Long reportId, QueryDefinition query, String question) {
    }

    /**
     * {@code rowCount}: rows in the result; {@code rowsSent}: rows the model saw (0 when result data is not sent).
     */
    public record ExplainResponse(String summary, List<String> highlights, List<String> caveats, int rowCount,
                                  int rowsSent, boolean dataSent) {
    }
}
