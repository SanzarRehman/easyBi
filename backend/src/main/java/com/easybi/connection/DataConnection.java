package com.easybi.connection;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * A stored connection. {@code config} holds normalized non-secret settings; {@code secrets} is the encrypted
 * secret settings (null when none), never decrypted outside {@link ConnectionSecrets}.
 */
public record DataConnection(long id, String key, String name, String type, Status status, Origin origin,
                             Map<String, Object> config, String secrets, String secretKeyId, String createdBy,
                             OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt,
                             OffsetDateTime lastTestedAt, Boolean lastTestOk, String lastError) {

    public enum Status { ACTIVE, DISABLED, ERROR }

    /** API: created and edited through /api/connections. PROPERTIES: the bootstrap source from easybi.source.*. */
    public enum Origin { API, PROPERTIES }

    public DataConnection {
        config = config == null ? Map.of() : Map.copyOf(config);
    }

    public boolean usable() {
        return status != Status.DISABLED;
    }

    @Override
    public String toString() {
        return "DataConnection[" + id + ", " + key + ", " + type + "]";
    }
}
