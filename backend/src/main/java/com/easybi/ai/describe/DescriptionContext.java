package com.easybi.ai.describe;

import com.easybi.profile.ColumnProfiler.TopValue;
import java.util.List;
import java.util.Map;

/**
 * What the description prompt knows about a table beyond its own structure: sample values, profile statistics, the
 * tables it joins to (verified or not yet reviewed) and what those are, descriptions of same-named columns already
 * reviewed elsewhere in the schema, and glossary terms mapped to the table or its columns.
 *
 * @param samples           a few values per column, read with the job owner's security (only when sample values
 *                          are switched on)
 * @param profiles          per column statistics; values (min, max, top values) only when sample values are on
 * @param emptyWhenProfiled true when the last profile read no rows, null when not profiled
 * @param knownColumns      column name to a reviewed description of the same name elsewhere in the schema
 */
public record DescriptionContext(Map<String, List<String>> samples, Map<String, ProfileFacts> profiles,
                                 Boolean emptyWhenProfiled, List<Link> links, Map<String, String> knownColumns,
                                 List<Term> terms) {

    public static final DescriptionContext NONE = new DescriptionContext(Map.of(), Map.of(), null, List.of(), Map.of(),
            List.of());

    public static DescriptionContext samplesOnly(Map<String, List<String>> samples) {
        return new DescriptionContext(samples, Map.of(), null, List.of(), Map.of(), List.of());
    }

    /** Profile statistics of one column; null fields were not measured or are withheld. */
    public record ProfileFacts(Double nullPct, Long distinct, String min, String max, List<TopValue> topValues) {
    }

    /**
     * A join to another table: {@code on} is "this.columns = other.columns"; {@code verified} false means it is a
     * candidate nobody has reviewed yet.
     */
    public record Link(String table, String on, boolean verified, String kind, String description) {
    }

    /** An approved glossary term mapped to the table ({@code column} null) or one of its columns. */
    public record Term(String name, String definition, String column) {
    }
}
