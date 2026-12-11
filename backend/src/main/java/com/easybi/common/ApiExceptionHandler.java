package com.easybi.common;

import com.easybi.catalog.scan.ScanService.ScanAlreadyRunningException;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.InvalidFormatException;

/**
 * Turns exceptions into RFC 9457 problem responses. Only messages written for users are passed through; anything
 * unexpected is logged in full and answered with a generic message.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ProblemDetail api(ApiException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
        if (e instanceof ApiErrorsException detailed) {
            problem.setProperty("errors", detailed.errors());
        }
        return problem;
    }

    @ExceptionHandler(ScanAlreadyRunningException.class)
    ProblemDetail scanRunning(ScanAlreadyRunningException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalid(MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ProblemDetail unreadable(Exception e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, unreadableDetail(e));
    }

    /**
     * Names the property and, for enumerations, the allowed values when a JSON value has the wrong form, so API
     * clients (the web app, the AI agent) can correct the request. Only short scalar input is echoed back.
     */
    static String unreadableDetail(Exception e) {
        Throwable cause = e;
        while (cause != null && !(cause instanceof InvalidFormatException)) {
            cause = cause.getCause();
        }
        if (!(cause instanceof InvalidFormatException invalid) || invalid.getPath().isEmpty()) {
            return "The request is not valid";
        }
        String property = invalid.getPath().stream().map(JacksonException.Reference::getPropertyName)
                .filter(Objects::nonNull).reduce((a, b) -> b).orElse("value");
        String value = String.valueOf(invalid.getValue());
        StringBuilder detail = new StringBuilder("The request is not valid: ");
        detail.append(value.length() <= 50 ? "'" + value + "' is not a valid value" : "a value is not valid")
                .append(" for '").append(property).append("'");
        Class<?> target = invalid.getTargetType();
        if (target != null && target.isEnum()) {
            detail.append(". Allowed: ").append(Arrays.stream(target.getEnumConstants()).map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }
        return detail.toString();
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail tooLarge(MaxUploadSizeExceededException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE,
                "The file is larger than the upload limit (spring.servlet.multipart.max-file-size)");
    }

    @ExceptionHandler({MultipartException.class, MissingServletRequestPartException.class})
    ProblemDetail multipart(Exception e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Send the file as multipart/form-data "
                + "in the part 'file'");
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail denied(AccessDeniedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "You do not have permission to do this");
    }

    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail unauthenticated(AuthenticationException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Sign in required");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        if (e instanceof ErrorResponse standard) {
            // Spring's own client errors (404 no such route, 405 wrong method, ...) keep their status.
            return standard.getBody();
        }
        log.error("Unhandled error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong. The error has been logged.");
    }
}
