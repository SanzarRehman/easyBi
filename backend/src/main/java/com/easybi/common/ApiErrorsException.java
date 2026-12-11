package com.easybi.common;

import java.util.List;
import java.util.function.UnaryOperator;
import org.springframework.http.HttpStatus;

/**
 * An {@link ApiException} that also carries machine-readable {@link ApiError}s. The problem response keeps the
 * usual {@code detail} (the first error's message) and adds an {@code errors} array.
 */
public class ApiErrorsException extends ApiException {

    private final transient List<ApiError> errors;

    public ApiErrorsException(HttpStatus status, List<ApiError> errors) {
        super(status, errors.getFirst().message());
        this.errors = List.copyOf(errors);
    }

    public ApiErrorsException(HttpStatus status, ApiError error) {
        this(status, List.of(error));
    }

    public ApiErrorsException(HttpStatus status, String code, String message) {
        this(status, ApiError.of(code, message));
    }

    public List<ApiError> errors() {
        return errors;
    }

    /** The same problem with every error that has no path yet placed at {@code path}. */
    public ApiErrorsException withPath(String path) {
        return map(e -> e.withPath(path));
    }

    /** The same problem with every error that names no field yet attributed to {@code field}. */
    public ApiErrorsException withField(String field) {
        return map(e -> e.withField(field));
    }

    private ApiErrorsException map(UnaryOperator<ApiError> change) {
        ApiErrorsException copy = new ApiErrorsException(status(), errors.stream().map(change).toList());
        copy.setStackTrace(getStackTrace());
        return copy;
    }
}
