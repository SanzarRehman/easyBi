package com.easybi.export;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Excel sheet names: at most 31 characters, none of {@code : \ / ? * [ ]}, not blank, not starting or ending with an
 * apostrophe, unique within a workbook regardless of case. Collisions get " (2)", " (3)", ...
 */
public final class SheetNames {

    static final int MAX = 31;

    private final Set<String> taken = new HashSet<>();

    /** A safe name for {@code wanted} not used before in this workbook. */
    public String next(String wanted) {
        String base = clean(wanted);
        String name = base;
        for (int n = 2; !taken.add(name.toLowerCase(Locale.ROOT)); n++) {
            String suffix = " (" + n + ")";
            name = base.substring(0, Math.min(base.length(), MAX - suffix.length())).strip() + suffix;
        }
        return name;
    }

    static String clean(String wanted) {
        String name = wanted == null ? "" : wanted.replaceAll("[:\\\\/?*\\[\\]\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ").strip();
        while (name.startsWith("'")) {
            name = name.substring(1).strip();
        }
        if (name.length() > MAX) {
            name = name.substring(0, MAX).strip();
        }
        while (name.endsWith("'")) {
            name = name.substring(0, name.length() - 1).strip();
        }
        return name.isEmpty() ? "Sheet" : name;
    }
}
