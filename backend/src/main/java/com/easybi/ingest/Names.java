package com.easybi.ingest;

import com.easybi.connector.ConnectorFields;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Table and column names for imported data: lower case letters, digits and _, starting with a letter, ≤ 63. */
public final class Names {

    public static final Pattern VALID = Pattern.compile("[a-z][a-z0-9_]{0,62}");
    static final int MAX = 63;

    private Names() {
    }

    /** A valid name made from any text, or null when nothing usable is left. */
    public static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (s.isEmpty()) {
            return null;
        }
        if (!Character.isLetter(s.charAt(0))) {
            s = "c_" + s;
        }
        return s.length() <= MAX ? s : s.substring(0, MAX).replaceAll("_+$", "");
    }

    /** Column names for the source names, unique, {@code column_N} for blank ones. */
    public static List<String> columns(List<String> sourceNames) {
        List<String> names = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (int i = 0; i < sourceNames.size(); i++) {
            String base = sanitize(sourceNames.get(i));
            if (base == null) {
                base = "column_" + (i + 1);
            }
            names.add(unique(base, taken));
        }
        return names;
    }

    static String unique(String base, Set<String> taken) {
        String name = base;
        for (int n = 2; !taken.add(name); n++) {
            String suffix = "_" + n;
            name = (base.length() + suffix.length() > MAX ? base.substring(0, MAX - suffix.length()) : base) + suffix;
        }
        return name;
    }

    /** Checks a table name given by the client. */
    public static String table(String name) {
        if (name == null || !VALID.matcher(name).matches()) {
            throw ConnectorFields.bad("The table name must start with a letter and use only a-z, 0-9 and _ "
                    + "(max 63)");
        }
        return name;
    }
}
