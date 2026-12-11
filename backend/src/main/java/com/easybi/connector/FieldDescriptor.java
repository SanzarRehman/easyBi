package com.easybi.connector;

import java.util.List;

/**
 * One setting of a connector type, described for the "Get data" form.
 *
 * @param name         key in {@code config} (or {@code secrets} when {@code secret})
 * @param label        form label
 * @param kind         {@code text}, {@code number}, {@code password}, {@code select}, {@code boolean}, {@code file},
 *                     {@code list} (array of strings), {@code keyvalue} (object of string values) or {@code textarea}
 * @param required     must be given (secrets: on create; on update an omitted secret keeps its stored value)
 * @param defaultValue used when the setting is left out (null: none)
 * @param help         one line of help text
 * @param options      allowed values of a {@code select}
 * @param secret       stored encrypted, write-only: never returned, logged or audited
 * @param showWhen     show (and validate) only when another setting has one of the given values (null: always)
 * @param advanced     belongs in an "Advanced" section
 * @param min          smallest allowed number ({@code number} only, else null)
 * @param max          largest allowed number ({@code number} only, else null)
 */
public record FieldDescriptor(String name, String label, String kind, boolean required, Object defaultValue,
                              String help, List<Option> options, boolean secret, Condition showWhen,
                              boolean advanced, Long min, Long max) {

    public static final String TEXT = "text";
    public static final String NUMBER = "number";
    public static final String PASSWORD = "password";
    public static final String SELECT = "select";
    public static final String BOOLEAN = "boolean";
    public static final String FILE = "file";
    public static final String LIST = "list";
    public static final String KEYVALUE = "keyvalue";
    public static final String TEXTAREA = "textarea";

    public FieldDescriptor {
        options = options == null ? List.of() : List.copyOf(options);
    }

    public record Option(String value, String label) {
    }

    /** Shown when setting {@code field} has one of {@code equals}. */
    public record Condition(String field, List<String> equals) {
        public Condition {
            equals = List.copyOf(equals);
        }
    }

    // ---- builders ------------------------------------------------------------------------------------------------

    public static FieldDescriptor text(String name, String label, boolean required, String defaultValue,
                                       String help) {
        return new FieldDescriptor(name, label, TEXT, required, defaultValue, help, null, false, null, false, null,
                null);
    }

    public static FieldDescriptor textarea(String name, String label, String help) {
        return new FieldDescriptor(name, label, TEXTAREA, false, null, help, null, false, null, false, null, null);
    }

    public static FieldDescriptor number(String name, String label, boolean required, Long defaultValue, long min,
                                         long max, String help) {
        return new FieldDescriptor(name, label, NUMBER, required, defaultValue, help, null, false, null, false, min,
                max);
    }

    public static FieldDescriptor password(String name, String label, boolean required, String help) {
        return new FieldDescriptor(name, label, PASSWORD, required, null, help, null, true, null, false, null, null);
    }

    public static FieldDescriptor select(String name, String label, String defaultValue, List<Option> options,
                                         String help) {
        return new FieldDescriptor(name, label, SELECT, true, defaultValue, help, options, false, null, false, null,
                null);
    }

    public static FieldDescriptor bool(String name, String label, boolean defaultValue, String help) {
        return new FieldDescriptor(name, label, BOOLEAN, false, defaultValue, help, null, false, null, false, null,
                null);
    }

    public static FieldDescriptor list(String name, String label, String help) {
        return new FieldDescriptor(name, label, LIST, false, null, help, null, false, null, false, null, null);
    }

    public static FieldDescriptor keyValue(String name, String label, String help) {
        return new FieldDescriptor(name, label, KEYVALUE, false, null, help, null, false, null, false, null, null);
    }

    public static FieldDescriptor file(String name, String label, String help) {
        return new FieldDescriptor(name, label, FILE, true, null, help, null, false, null, false, null, null);
    }

    public FieldDescriptor inAdvanced() {
        return new FieldDescriptor(name, label, kind, required, defaultValue, help, options, secret, showWhen, true,
                min, max);
    }

    public FieldDescriptor when(String field, String... values) {
        return new FieldDescriptor(name, label, kind, required, defaultValue, help, options, secret,
                new Condition(field, List.of(values)), advanced, min, max);
    }

    public static List<Option> options(String... valueLabelPairs) {
        List<Option> result = new java.util.ArrayList<>();
        for (int i = 0; i < valueLabelPairs.length; i += 2) {
            result.add(new Option(valueLabelPairs[i], valueLabelPairs[i + 1]));
        }
        return List.copyOf(result);
    }
}
