package com.easybi.connection;

import com.easybi.connector.TestResult;
import java.util.Map;

/** Tests and validates connections of imported network sources other than REST APIs (Sheets, BigQuery, Athena). */
public interface RemoteTester {

    boolean supports(String type);

    /** One small request with the settings and secrets (never throws). */
    TestResult test(String type, Map<String, Object> config, Map<String, String> secrets);

    /** Refuses settings that can never work (400), before they are saved. */
    void validate(String type, Map<String, Object> config);
}
