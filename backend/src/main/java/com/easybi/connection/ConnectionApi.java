package com.easybi.connection;

import com.easybi.catalog.CatalogViews.ScanJobView;
import com.easybi.connection.DataConnection.Origin;
import com.easybi.connection.DataConnection.Status;
import com.easybi.connector.ConnectorCapability;
import com.easybi.connector.ConnectorCategory;
import com.easybi.connector.FieldDescriptor;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Request and response shapes of {@code /api/connections}. Secrets are accepted, never returned. */
public final class ConnectionApi {

    private ConnectionApi() {
    }

    /**
     * A connector type for the "Get data" screen. {@code available} is false (with a reason) when the server cannot
     * use the type right now, e.g. imports without a managed data store.
     */
    public record TypeView(String type, String displayName, String description, ConnectorCategory category,
                           Set<ConnectorCapability> capabilities, boolean available, String unavailableReason,
                           List<FieldDescriptor> fields, List<FieldDescriptor> tableFields) {
    }

    /**
     * Create: {@code key} is optional (derived from the name; [a-z][a-z0-9_]{0,39}; never changes). {@code config}
     * holds non-secret settings, {@code secrets} the secret ones (password, token, apiKey).
     */
    public record CreateRequest(String name, String key, String type, Map<String, Object> config,
                                Map<String, Object> secrets) {
    }

    /**
     * Update: every part is optional. {@code config}, when given, replaces all non-secret settings. A secret left out
     * (or blank) keeps its stored value; {@code clearSecrets} removes stored ones. {@code status} ACTIVE or DISABLED.
     */
    public record UpdateRequest(String name, Map<String, Object> config, Map<String, Object> secrets,
                                List<String> clearSecrets, Status status) {
    }

    /**
     * Test unsaved settings. With {@code connectionId}, secrets left out are taken from that stored connection (for
     * testing an edit without retyping the password).
     */
    public record TestRequest(String type, Map<String, Object> config, Map<String, Object> secrets,
                              Long connectionId) {
    }

    public record ScanRequest(String type) {
    }

    /**
     * A connection as administrators see it. {@code secretsSet} says, per secret setting of the type, whether a value
     * is stored (e.g. {@code {"password": true}}). {@code editable} is false for the source configured on the server
     * (origin PROPERTIES): only its name and status can change. {@code tableCount} counts active catalog tables;
     * {@code datasetCount} the datasets built on them.
     */
    public record ConnectionView(long id, String key, String name, String type, String typeDisplayName,
                                 ConnectorCategory category, Set<ConnectorCapability> capabilities, Status status,
                                 Origin origin, boolean editable, Map<String, Object> config,
                                 Map<String, Boolean> secretsSet, long tableCount, long datasetCount,
                                 ScanJobView lastScan, OffsetDateTime lastTestedAt, Boolean lastTestOk,
                                 String lastError, String createdBy, OffsetDateTime createdAt, String updatedBy,
                                 OffsetDateTime updatedAt) {
    }
}
