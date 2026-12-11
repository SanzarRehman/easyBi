package com.easybi.connection;

import com.easybi.connector.TestResult;
import java.util.Map;

/** Tests a REST API connection: one request to its base URL with its authentication (never throws). */
public interface ApiTester {

    TestResult test(Map<String, Object> config, Map<String, String> secrets);
}
