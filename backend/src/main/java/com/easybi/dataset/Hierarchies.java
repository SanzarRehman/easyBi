package com.easybi.dataset;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Hierarchy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * Checks the hierarchies (drill paths) of a dataset: at most {@link #MAX_HIERARCHIES}, each with a unique name of at
 * most {@link #MAX_NAME} characters and 2 to {@link #MAX_LEVELS} distinct levels, every level a dimension of the
 * dataset (a column field or a calculated field with role DIMENSION).
 */
public final class Hierarchies {

    static final int MAX_HIERARCHIES = 20;
    static final int MAX_LEVELS = 6;
    static final int MAX_NAME = 60;

    private Hierarchies() {
    }

    /** The requested hierarchies, trimmed and checked: a 400 for the first problem. */
    public static List<Hierarchy> validate(List<Hierarchy> requested, List<DatasetField> fields,
                                           List<CalculatedField> calculated) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        if (requested.size() > MAX_HIERARCHIES) {
            throw bad("A dataset can have at most " + MAX_HIERARCHIES + " hierarchies");
        }
        Set<String> dimensions = dimensions(fields, calculated);
        Set<String> all = new HashSet<>();
        fields.forEach(f -> all.add(f.name()));
        calculated.forEach(c -> all.add(c.name()));
        Set<String> names = new HashSet<>();
        List<Hierarchy> result = new ArrayList<>();
        for (Hierarchy h : requested) {
            String name = h == null || h.name() == null ? "" : h.name().trim();
            if (name.isEmpty() || name.length() > MAX_NAME) {
                throw bad("Every hierarchy needs a name of at most " + MAX_NAME + " characters");
            }
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw bad("Two hierarchies are named '" + name + "'");
            }
            if (h.levels().size() < 2 || h.levels().size() > MAX_LEVELS) {
                throw bad("Hierarchy '" + name + "' needs 2 to " + MAX_LEVELS + " levels");
            }
            Set<String> seen = new HashSet<>();
            for (String level : h.levels()) {
                if (level == null || !all.contains(level)) {
                    throw bad("Hierarchy '" + name + "' uses '" + level + "', which is not a field of this dataset");
                }
                if (!dimensions.contains(level)) {
                    throw bad("Hierarchy '" + name + "' uses '" + level + "', which is a measure: levels must be "
                            + "dimensions");
                }
                if (!seen.add(level)) {
                    throw bad("Hierarchy '" + name + "' lists '" + level + "' twice");
                }
            }
            result.add(new Hierarchy(name, h.levels()));
        }
        return List.copyOf(result);
    }

    /**
     * The dataset's current hierarchies after a change to its fields: those that still check are kept, the others are
     * dropped with a warning (an edit that removed a field should not fail because a hierarchy used it).
     */
    public static List<Hierarchy> keep(List<Hierarchy> current, List<DatasetField> fields,
                                       List<CalculatedField> calculated, List<String> warnings) {
        List<Hierarchy> kept = new ArrayList<>();
        for (Hierarchy h : current == null ? List.<Hierarchy>of() : current) {
            try {
                kept.add(validate(List.of(h), fields, calculated).getFirst());
            } catch (ApiException e) {
                warnings.add("Hierarchy '" + h.name() + "' was removed: " + e.getMessage());
            }
        }
        return List.copyOf(kept);
    }

    private static Set<String> dimensions(List<DatasetField> fields, List<CalculatedField> calculated) {
        Set<String> dimensions = new HashSet<>();
        fields.stream().filter(f -> f.role() == FieldRole.DIMENSION).forEach(f -> dimensions.add(f.name()));
        calculated.stream().filter(c -> c.role() == FieldRole.DIMENSION).forEach(c -> dimensions.add(c.name()));
        return dimensions;
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
