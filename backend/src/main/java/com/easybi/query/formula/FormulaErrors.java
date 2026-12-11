package com.easybi.query.formula;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import org.springframework.http.HttpStatus;

/** Errors inside a formula: a code, a message and the place in the formula. */
public final class FormulaErrors {

    private FormulaErrors() {
    }

    public static ApiErrorsException at(String code, int pos, int length, String message) {
        return at(HttpStatus.BAD_REQUEST, code, pos, length, message);
    }

    public static ApiErrorsException at(HttpStatus status, String code, int pos, int length, String message) {
        return new ApiErrorsException(status, new ApiError(code, message, null, null, pos, Math.max(length, 1)));
    }

    public static ApiErrorsException at(String code, Expr e, String message) {
        return at(code, e.pos(), e.length(), message);
    }
}
