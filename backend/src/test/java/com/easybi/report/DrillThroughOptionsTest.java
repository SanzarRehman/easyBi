package com.easybi.report;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Drill-through settings in a report's visual options: how they read and what a save accepts. */
class DrillThroughOptionsTest {

    private static final Dataset DATASET = new Dataset(1, 1, "Sales", null, Status.PUBLISHED, 1, List.of(),
            List.of(new DatasetField("status", "o", "status", "Status", null, FieldRole.DIMENSION, Aggregation.NONE,
                    FieldFormat.TEXT, "text")), "a", null, "a", null, null, null,
            List.of(new CalculatedField("bucket", "Bucket", null, "[status]", FieldRole.DIMENSION, Aggregation.NONE,
                    FieldFormat.TEXT)));

    private static VisualSpec visual(Object drillThrough) {
        Map<String, Object> options = new HashMap<>();
        options.put("title", "x");
        if (drillThrough != null) {
            options.put(DrillThroughOptions.KEY, drillThrough);
        }
        return new VisualSpec(VisualType.TABLE, options);
    }

    @Test
    void settingsReadWithKeepAllFiltersOnByDefault() {
        assertThat(DrillThroughOptions.read(visual(Map.of("fields", List.of("status")))))
                .isEqualTo(new DrillThroughOptions.Settings(List.of("status"), true));
        assertThat(DrillThroughOptions.read(visual(Map.of("fields", List.of("status", "bucket"),
                "keepAllFilters", false)))).isEqualTo(new DrillThroughOptions.Settings(List.of("status", "bucket"),
                false));
        assertThat(DrillThroughOptions.read(visual(null))).isNull();
        assertThat(DrillThroughOptions.read(null)).isNull();
        assertThat(DrillThroughOptions.read(new VisualSpec(VisualType.TABLE, null))).isNull();
        assertThat(DrillThroughOptions.read(visual("yes"))).isNull();
        assertThat(DrillThroughOptions.read(visual(Map.of("fields", List.of())))).isNull();
        assertThat(DrillThroughOptions.read(visual(Map.of("fields", List.of(1))))).isNull();
    }

    @Test
    void aSaveChecksTheFieldsAgainstTheDataset() {
        assertThatCode(() -> DrillThroughOptions.validate(visual(null), DATASET)).doesNotThrowAnyException();
        assertThatCode(() -> DrillThroughOptions.validate(null, DATASET)).doesNotThrowAnyException();
        assertThatCode(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of("status", "bucket"),
                "keepAllFilters", true)), DATASET)).doesNotThrowAnyException();
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual("x"), DATASET))
                .isInstanceOf(ApiException.class).hasMessageContaining("1 to 10 fields");
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of())), DATASET))
                .hasMessageContaining("1 to 10 fields");
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of("a", "b", "c", "d",
                "e", "f", "g", "h", "i", "j", "k"))), DATASET)).hasMessageContaining("1 to 10 fields");
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of("nope"))), DATASET))
                .hasMessageContaining("'nope' is not a field");
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of(3))), DATASET))
                .hasMessageContaining("'3' is not a field");
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of("status", "status"))),
                DATASET)).hasMessageContaining("twice");
        assertThatThrownBy(() -> DrillThroughOptions.validate(visual(Map.of("fields", List.of("status"),
                "keepAllFilters", "no")), DATASET)).hasMessageContaining("true or false");
    }
}
