package com.easybi.graph;

import com.easybi.graph.guard.UnverifiedJoinsException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Problem responses for the graph features, in the same RFC 9457 shape as {@code ApiExceptionHandler}. Ordered
 * first so the catch-all handler there does not answer these with 500.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GraphExceptionAdvice {

    @ExceptionHandler(GraphUnavailableException.class)
    ProblemDetail unavailable(GraphUnavailableException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        problem.setTitle("Graph unavailable");
        return problem;
    }

    @ExceptionHandler(UnverifiedJoinsException.class)
    ProblemDetail unverified(UnverifiedJoinsException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        problem.setTitle("Unverified joins");
        problem.setProperty("unverifiedJoins", e.joins());
        return problem;
    }
}
