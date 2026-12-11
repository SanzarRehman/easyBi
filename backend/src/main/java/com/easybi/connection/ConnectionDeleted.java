package com.easybi.connection;

/** Published after a connection is deleted, so features holding per-connection state can drop it. */
public record ConnectionDeleted(long connectionId, String key) {
}
