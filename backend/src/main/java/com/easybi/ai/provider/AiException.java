package com.easybi.ai.provider;

import com.easybi.common.ApiException;
import org.springframework.http.HttpStatus;

/**
 * An AI failure with a user-safe message and a short {@code reason} code for the audit trail. The message never
 * contains the API key or text from the provider's response.
 */
public class AiException extends ApiException {

    private final String reason;
    private final int providerStatus;

    public AiException(HttpStatus status, String reason, String message) {
        this(status, reason, message, 0);
    }

    private AiException(HttpStatus status, String reason, String message, int providerStatus) {
        super(status, message);
        this.reason = reason;
        this.providerStatus = providerStatus;
    }

    public String reason() {
        return reason;
    }

    /** The HTTP status the provider answered with, or 0 when the failure was not an HTTP error answer. */
    public int providerStatus() {
        return providerStatus;
    }

    /** The same failure, remembering the provider's HTTP status (for logs and hints, never for the caller). */
    AiException withProviderStatus(int httpStatus) {
        return new AiException(status(), reason, getMessage(), httpStatus);
    }

    /** The provider ran the request but reported an error; {@code code} must already be safe to show. */
    public static AiException providerFailed(String code) {
        return new AiException(HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR", "The AI provider failed: " + code);
    }

    public static AiException notConfigured() {
        return new AiException(HttpStatus.SERVICE_UNAVAILABLE, "NOT_CONFIGURED", "AI assistant is not configured");
    }

    public static AiException credentials() {
        return new AiException(HttpStatus.BAD_GATEWAY, "PROVIDER_AUTH", "AI provider rejected the credentials");
    }

    public static AiException providerRateLimited() {
        return new AiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_RATE_LIMIT",
                "AI provider is rate limiting, try again");
    }

    public static AiException timeout() {
        return new AiException(HttpStatus.GATEWAY_TIMEOUT, "TIMEOUT", "The AI provider took too long to answer");
    }

    public static AiException unreachable() {
        return new AiException(HttpStatus.BAD_GATEWAY, "PROVIDER_UNREACHABLE", "The AI provider could not be reached");
    }

    public static AiException providerFailed() {
        return new AiException(HttpStatus.BAD_GATEWAY, "PROVIDER_ERROR", "The AI provider failed to answer; try again");
    }

    public static AiException requestRejected() {
        return new AiException(HttpStatus.BAD_GATEWAY, "PROVIDER_REJECTED",
                "The AI provider rejected the request; check the configured model and AI settings");
    }

    public static AiException declined() {
        return new AiException(HttpStatus.UNPROCESSABLE_ENTITY, "DECLINED", "The AI provider declined to answer");
    }

    public static AiException unreadable() {
        return new AiException(HttpStatus.BAD_GATEWAY, "INVALID_OUTPUT",
                "The AI assistant returned an answer EasyBi could not understand; try rephrasing the request");
    }

    public static AiException unsupported(String message) {
        return new AiException(HttpStatus.NOT_IMPLEMENTED, "UNSUPPORTED", message);
    }
}
