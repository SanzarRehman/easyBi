package com.easybi.graph.guard;

import com.easybi.dataset.DatasetApi.UnverifiedJoin;
import java.util.List;

/** Publishing a dataset whose joins are not verified, without acknowledging them: 409 listing the joins. */
public class UnverifiedJoinsException extends RuntimeException {

    private final transient List<UnverifiedJoin> joins;

    public UnverifiedJoinsException(List<UnverifiedJoin> joins) {
        super(joins.size() + (joins.size() == 1 ? " join is" : " joins are") + " not backed by a verified "
                + "relationship. Ask a data steward to approve them, or (as a data steward or administrator) publish "
                + "again with acknowledgeUnverifiedJoins: true to record them as human-defined relationships.");
        this.joins = List.copyOf(joins);
    }

    public UnverifiedJoinsException(List<UnverifiedJoin> joins, String message) {
        super(message);
        this.joins = List.copyOf(joins);
    }

    public List<UnverifiedJoin> joins() {
        return joins;
    }
}
