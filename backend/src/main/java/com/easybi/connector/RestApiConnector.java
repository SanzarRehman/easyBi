package com.easybi.connector;

import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * JSON web APIs. The connection holds the base URL, authentication and shared headers; each table holds one request
 * (path, parameters, where the records are, pagination) and can be refreshed on a schedule. Nested objects become
 * columns ({@code a.b} as {@code a_b}); arrays become JSON text.
 */
@Component
public class RestApiConnector implements ImportConnector {

    public static final String ID = "REST_API";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Web API (JSON)";
    }

    @Override
    public String description() {
        return "Load records from a REST/JSON API, with paging and scheduled refresh.";
    }

    @Override
    public ConnectorCategory category() {
        return ConnectorCategory.ONLINE;
    }

    @Override
    public Set<ConnectorCapability> capabilities() {
        return Set.of(ConnectorCapability.IMPORT, ConnectorCapability.REFRESH_SCHEDULE);
    }

    @Override
    public SourceKind sourceKind() {
        return SourceKind.REST_API;
    }

    @Override
    public List<FieldDescriptor> fields() {
        return List.of(
                FieldDescriptor.text("baseUrl", "Base URL", true, null, "https://api.example.com/v1"),
                FieldDescriptor.select("authType", "Authentication", "NONE", FieldDescriptor.options(
                        "NONE", "None", "BEARER", "Bearer token", "BASIC", "User name and password",
                        "API_KEY", "API key"), null),
                FieldDescriptor.password("token", "Token", true, null).when("authType", "BEARER"),
                FieldDescriptor.text("username", "Username", true, null, null).when("authType", "BASIC"),
                FieldDescriptor.password("password", "Password", true, null).when("authType", "BASIC"),
                FieldDescriptor.text("apiKeyName", "Key name", true, "X-API-Key",
                        "Header or query parameter that carries the key").when("authType", "API_KEY"),
                FieldDescriptor.select("apiKeyPlacement", "Send key in", "HEADER", FieldDescriptor.options(
                        "HEADER", "Header", "QUERY", "Query parameter"), null).when("authType", "API_KEY"),
                FieldDescriptor.password("apiKey", "API key", true, null).when("authType", "API_KEY"),
                FieldDescriptor.keyValue("headers", "Headers",
                        "Extra request headers (not secret: they are shown to administrators)").inAdvanced(),
                FieldDescriptor.number("timeoutSeconds", "Timeout (seconds)", false, 30L, 1, 300, null).inAdvanced(),
                FieldDescriptor.number("maxPages", "Max pages", false, 100L, 1, 10_000,
                        "Stop after this many pages.").inAdvanced());
    }

    @Override
    public List<FieldDescriptor> tableFields() {
        return List.of(
                FieldDescriptor.text("path", "Path", false, null, "Appended to the base URL, e.g. /orders"),
                FieldDescriptor.select("method", "Method", "GET", FieldDescriptor.options("GET", "GET", "POST",
                        "POST"), null),
                FieldDescriptor.textarea("body", "JSON body", "Sent with POST").when("method", "POST"),
                FieldDescriptor.keyValue("queryParams", "Query parameters", null),
                FieldDescriptor.text("recordsPath", "Records", false, "$",
                        "JSONPath to the list of records, e.g. $.data.items[*]"),
                FieldDescriptor.select("pagination", "Pagination", "NONE", FieldDescriptor.options(
                        "NONE", "None", "PAGE_NUMBER", "Page number", "OFFSET_LIMIT", "Offset and limit",
                        "CURSOR", "Cursor", "LINK_HEADER", "Link header (rel=next)"), null),
                FieldDescriptor.text("pageParam", "Page parameter", true, "page", null)
                        .when("pagination", "PAGE_NUMBER"),
                FieldDescriptor.number("startPage", "First page", false, 1L, 0, 1_000_000, null)
                        .when("pagination", "PAGE_NUMBER"),
                FieldDescriptor.text("pageSizeParam", "Page size parameter", false, null, null)
                        .when("pagination", "PAGE_NUMBER"),
                FieldDescriptor.text("offsetParam", "Offset parameter", true, "offset", null)
                        .when("pagination", "OFFSET_LIMIT"),
                FieldDescriptor.text("limitParam", "Limit parameter", true, "limit", null)
                        .when("pagination", "OFFSET_LIMIT"),
                FieldDescriptor.number("pageSize", "Page size", false, 100L, 1, 10_000, null)
                        .when("pagination", "PAGE_NUMBER", "OFFSET_LIMIT"),
                FieldDescriptor.text("cursorPath", "Next cursor", true, null,
                        "JSONPath to the next cursor in the response, e.g. $.meta.next").when("pagination", "CURSOR"),
                FieldDescriptor.text("cursorParam", "Cursor parameter", true, "cursor", null)
                        .when("pagination", "CURSOR"));
    }
}
