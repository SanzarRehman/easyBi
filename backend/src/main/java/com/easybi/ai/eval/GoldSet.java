package com.easybi.ai.eval;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopDirection;
import java.util.List;

/**
 * A versioned set of questions with the answer expected at the level of the structured query definition. Columns
 * are written {@code table.column}; the schema may be put in front, and is then compared only when an eval run asks
 * for strict schemas. The expectations hold whatever names the model gives the dataset fields.
 *
 * @param id     unique id, also the file name without {@code .json} (e.g. {@code bpa_final_1.v1})
 * @param schema the source schema the questions are about
 */
public record GoldSet(String id, int version, String name, String description, String schema,
                      List<Question> questions) {

    public GoldSet {
        questions = questions == null ? List.of() : List.copyOf(questions);
    }

    public enum Difficulty { EASY, MEDIUM, HARD }

    /**
     * @param categories what the question exercises: single-table, filter, time-grain, join, multi-hop, modifier,
     *                   top-n, having, calculated, ...
     * @param result     optional checks on the executed result
     */
    public record Question(String id, String question, Difficulty difficulty, List<String> categories,
                           Expected expected, ExpectedResult result) {
        public Question {
            categories = categories == null ? List.of() : List.copyOf(categories);
        }
    }

    /**
     * The expected structured definition. {@code tables}: every table the answer needs (tables only used to link
     * them may be added by the answer). Empty lists mean "none expected"; a null {@code topN} means no top N.
     */
    public record Expected(List<String> tables, List<Dimension> dimensions, List<Measure> measures,
                           List<Filter> filters, List<Having> having, TopN topN, List<Calculated> calculated) {
        public Expected {
            tables = tables == null ? List.of() : List.copyOf(tables);
            dimensions = dimensions == null ? List.of() : List.copyOf(dimensions);
            measures = measures == null ? List.of() : List.copyOf(measures);
            filters = filters == null ? List.of() : List.copyOf(filters);
            having = having == null ? List.of() : List.copyOf(having);
            calculated = calculated == null ? List.of() : List.copyOf(calculated);
        }
    }

    public record Dimension(String column, TimeGrain timeGrain) {
    }

    /** {@code column} null: counting rows. {@code modifier} null: a plain aggregate. */
    public record Measure(String column, Aggregation aggregation, ModifierType modifier) {
    }

    /** {@code values} null: any values are accepted (only the column and operator are checked). */
    public record Filter(String column, Operator operator, List<String> values) {
    }

    /** A condition on an aggregated value; {@code column} null means the row count. */
    public record Having(String column, Aggregation aggregation, Operator operator, List<String> values) {
    }

    /** {@code perGroup}: top N within each group (partitionBy) rather than overall. */
    public record TopN(Integer n, TopDirection direction, Boolean perGroup) {
    }

    /** A formula the answer needs: the columns it reads and whether it aggregates (a ratio of sums, ...). */
    public record Calculated(List<String> columns, Boolean aggregate) {
        public Calculated {
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    /**
     * Checks on the result, when the question was executed. {@code scalar}: some number in the first row equals it
     * (within {@code tolerance}, default 0.01); {@code containsValues}: each appears in some cell.
     */
    public record ExpectedResult(Integer rowCount, Integer minRows, Integer maxRows, Double scalar,
                                 Double tolerance, List<String> containsValues) {
        public ExpectedResult {
            containsValues = containsValues == null ? List.of() : List.copyOf(containsValues);
        }
    }
}
