package com.easybi.export;

import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Operator;
import java.util.List;
import java.util.stream.Collectors;

/** Filters as short text for exports and emails: "Region = North", "Amount between 10 and 20". */
public final class FilterText {

    private static final int MAX_VALUES = 10;

    private FilterText() {
    }

    public static String describe(Filter f) {
        return describe(f.field(), f.operator(), f.values());
    }

    public static String describe(String label, Operator operator, List<Object> values) {
        List<Object> v = values == null ? List.of() : values;
        String name = label == null ? "?" : label;
        if (operator == null) {
            return name;
        }
        return switch (operator) {
            case EQ -> name + " = " + list(v);
            case NEQ -> name + " ≠ " + list(v);
            case IN -> name + " is " + list(v);
            case NOT_IN -> name + " is not " + list(v);
            case GT -> name + " > " + list(v);
            case GTE -> name + " ≥ " + list(v);
            case LT -> name + " < " + list(v);
            case LTE -> name + " ≤ " + list(v);
            case BETWEEN -> v.size() == 2 ? name + " between " + v.get(0) + " and " + v.get(1)
                    : name + " between " + list(v);
            case CONTAINS -> name + " contains " + list(v);
            case STARTS_WITH -> name + " starts with " + list(v);
            case IS_NULL -> name + " is empty";
            case IS_NOT_NULL -> name + " is not empty";
            case RELATIVE_DATE -> name + " in " + list(v);
        };
    }

    private static String list(List<Object> values) {
        String shown = values.stream().limit(MAX_VALUES).map(String::valueOf).collect(Collectors.joining(", "));
        return values.size() > MAX_VALUES ? shown + " and " + (values.size() - MAX_VALUES) + " more" : shown;
    }
}
