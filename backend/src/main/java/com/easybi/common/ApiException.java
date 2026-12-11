package com.easybi.common;

import org.springframework.http.HttpStatus;

/** An error whose message is safe to show to the user, with the HTTP status to answer with. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
