package com.easybi.metadataio;

import com.easybi.common.ApiException;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** A generated metadata file and what it holds ({@code counts}: rows per sheet or objects per section). */
public record ExportFile(String fileName, String contentType, byte[] bytes, Map<String, Integer> counts) {

    public static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final String CSV = "text/csv; charset=UTF-8";
    public static final String JSON = "application/json";

    /** Fails with 400 when an export would write more rows than easybi.metadata.max-export-rows. */
    public static void checkSize(int rows, int max) {
        if (rows > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The export would have " + rows + " rows; at most " + max
                    + " are written at once (easybi.metadata.max-export-rows). Narrow it down, for example by "
                    + "schema.");
        }
    }
}
