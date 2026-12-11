package com.easybi.identity.oidc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Reads values out of token claims by dotted path ({@code realm_access.roles}, {@code address.region}). */
public final class ClaimPaths {

    private ClaimPaths() {
    }

    /**
     * All string values at the path: a single value becomes a one-element list, a list is flattened, anything
     * missing gives an empty list. Keys containing dots can be reached because an exact key match wins first.
     */
    public static List<String> values(Map<String, ?> claims, String path) {
        if (claims == null || path == null || path.isBlank()) {
            return List.of();
        }
        Object node = resolve(claims, path);
        List<String> values = new ArrayList<>();
        collect(node, values);
        return values;
    }

    private static Object resolve(Map<String, ?> claims, String path) {
        if (claims.containsKey(path)) {
            return claims.get(path);
        }
        int dot = path.indexOf('.');
        while (dot > 0) {
            String head = path.substring(0, dot);
            if (claims.get(head) instanceof Map<?, ?> child) {
                @SuppressWarnings("unchecked")
                Map<String, ?> nested = (Map<String, ?>) child;
                Object found = resolve(nested, path.substring(dot + 1));
                if (found != null) {
                    return found;
                }
            }
            dot = path.indexOf('.', dot + 1);
        }
        return null;
    }

    private static void collect(Object node, List<String> into) {
        if (node == null) {
            return;
        }
        if (node instanceof Collection<?> collection) {
            collection.forEach(item -> collect(item, into));
        } else if (node.getClass().isArray() && node instanceof Object[] array) {
            for (Object item : array) {
                collect(item, into);
            }
        } else if (!(node instanceof Map<?, ?>)) {
            String value = node.toString();
            if (!value.isBlank()) {
                into.add(value);
            }
        }
    }
}
