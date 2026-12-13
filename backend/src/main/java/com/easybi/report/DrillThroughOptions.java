package com.easybi.report;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.report.ReportApi.VisualSpec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * Reads and checks the drill-through settings a report keeps in its visual options:
 * <pre>{@code "drillThrough": { "fields": ["category", "region"], "keepAllFilters": true }}</pre>
 * A report with this key is a drill-through target: other reports of the workspace whose dataset has fields of the
 * same names offer "Drill through" to it, passing the clicked values of those fields as filters (and, unless
 * {@code keepAllFilters} is false, the filters active where the point was clicked). Stored with the version like any
 * other visual option, so publishing, versions and bundles carry it unchanged.
 */
public final class DrillThroughOptions {

    public static final String KEY = "drillThrough";
    static final int MAX_FIELDS = 10;

    /** The target settings: its drill-through fields (never empty) and whether source filters go along. */
    public record Settings(List<String> fields, boolean keepAllFilters) {
    }

    private DrillThroughOptions() {
    }

    /** The settings of a version, or null when it is not a drill-through target (or the settings do not read). */
    public static Settings read(VisualSpec visual) {
        Object raw = visual == null || visual.options() == null ? null : visual.options().get(KEY);
        if (!(raw instanceof Map<?, ?> map) || !(map.get("fields") instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        List<String> fields = new ArrayList<>();
        for (Object f : list) {
            if (!(f instanceof String s)) {
                return null;
            }
            fields.add(s);
        }
        return new Settings(List.copyOf(fields), !Boolean.FALSE.equals(map.get("keepAllFilters")));
    }

    /**
     * Checks the settings when a report is saved: an object with 1 to {@value #MAX_FIELDS} distinct field names of
     * the report's dataset and an optional boolean {@code keepAllFilters}. Absent settings are fine.
     */
    static void validate(VisualSpec visual, Dataset dataset) {
        if (visual == null || visual.options() == null || !visual.options().containsKey(KEY)) {
            return;
        }
        Object raw = visual.options().get(KEY);
        if (!(raw instanceof Map<?, ?> map) || !(map.get("fields") instanceof List<?> list) || list.isEmpty()
                || list.size() > MAX_FIELDS) {
            throw bad("Drill-through needs 1 to " + MAX_FIELDS + " fields");
        }
        Object keep = map.get("keepAllFilters");
        if (keep != null && !(keep instanceof Boolean)) {
            throw bad("Drill-through 'keepAllFilters' must be true or false");
        }
        Set<String> seen = new HashSet<>();
        for (Object f : list) {
            if (!(f instanceof String name)
                    || dataset.field(name).isEmpty() && dataset.calculatedField(name).isEmpty()) {
                throw bad("Drill-through field '" + f + "' is not a field of this report's dataset");
            }
            if (!seen.add(name)) {
                throw bad("Drill-through lists '" + name + "' twice");
            }
        }
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
