package com.easybi.common;

/**
 * One machine-readable problem with a request, for clients that correct requests automatically (the report builder,
 * the AI agent's repair loop). Returned in the {@code errors} array of a problem response.
 *
 * @param code     stable upper-case code, e.g. {@code UNKNOWN_FIELD} or {@code TYPE_MISMATCH}
 * @param message  the same text a person would read
 * @param path     where in the request the problem is, e.g. {@code measures[1].modifier.along} (null if unknown)
 * @param field    the field the problem is about: for a formula, the calculated field whose formula it is in
 * @param position 0-based character offset in that formula (null when the problem is not inside a formula)
 * @param length   length of the offending text in the formula (null when not inside a formula)
 */
public record ApiError(String code, String message, String path, String field, Integer position, Integer length) {

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, null, null, null, null);
    }

    public ApiError withPath(String newPath) {
        return path != null || newPath == null ? this : new ApiError(code, message, newPath, field, position, length);
    }

    public ApiError withField(String newField) {
        return field != null || newField == null ? this
                : new ApiError(code, message, path, newField, position, length);
    }
}
