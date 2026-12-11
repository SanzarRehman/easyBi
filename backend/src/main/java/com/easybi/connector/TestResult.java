package com.easybi.connector;

/** Outcome of a connection test. {@code message} is safe to show administrators (never contains secrets). */
public record TestResult(boolean ok, long millis, String serverVersion, String message) {
}
