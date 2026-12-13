package com.easybi.ingest;

import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.TestResult;
import java.util.Map;

/**
 * An imported source read over the network into records (REST APIs, Google Sheets, BigQuery, Athena): each table is
 * one request (the connection's settings plus the table's), read page by page into flat records of text values
 * keyed by column source name, in column order.
 */
public interface RemoteReader {

    SourceKind kind();

    /** Fetches pages until the source ends, {@code maxPages} is reached or the handler stops. Returns pages read. */
    int fetch(ApiFetcher.Call call, int maxPages, ApiFetcher.PageHandler handler);

    /** Shown as the table's source (never contains secrets). */
    String sourceName(ApiFetcher.Call call);

    /** Checks the connection settings and secrets with one small request (never throws). */
    TestResult test(Map<String, Object> config, Map<String, String> secrets);

    /** Refuses settings that can never work (400), before they are saved. */
    default void validate(Map<String, Object> config) {
    }

    /** A source's error message, one line, at most 300 characters. */
    static String cut(String message) {
        String line = message == null ? "" : message.replaceAll("[\\r\\n]+", " ").strip();
        return line.length() <= 300 ? line : line.substring(0, 300) + "…";
    }
}
