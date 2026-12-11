package com.easybi.common;

import java.util.List;
import org.springframework.http.HttpStatus;

/** One page of a list: {@code page} counts from 0, {@code total} is the number of items on all pages. */
public record PageResult<T>(List<T> items, int page, int size, long total) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageResult {
        items = List.copyOf(items);
    }

    /** Checks paging parameters: page from 0, size 1..{@link #MAX_SIZE}. */
    public static void check(int page, int size) {
        if (page < 0 || page > 10_000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "page must be between 0 and 10000");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "size must be between 1 and " + MAX_SIZE);
        }
    }

    /** A LIKE pattern for a case-insensitive "contains" search, or null for no search. */
    public static String like(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        if (query.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        return "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
