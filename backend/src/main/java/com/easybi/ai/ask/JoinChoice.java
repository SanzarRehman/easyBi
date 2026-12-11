package com.easybi.ai.ask;

import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import java.util.List;

/**
 * A join path the user chose when Ask asked back: the relationships along it (sorted ids, so the direction the path
 * was found in does not matter) and the path in words. It only ever comes from a stored clarification, never from
 * the client, and the join planner uses it only when it is still one of the verified paths it finds itself.
 */
public record JoinChoice(List<Long> relationshipIds, String description) {

    public JoinChoice {
        relationshipIds = relationshipIds == null ? List.of() : relationshipIds.stream().sorted().toList();
    }

    static JoinChoice of(JoinPath path) {
        return new JoinChoice(path.hops().stream().map(Hop::relationshipId).toList(), JoinPlanner.describe(path));
    }

    /** True when the path runs along exactly the chosen relationships. */
    boolean matches(JoinPath path) {
        return !relationshipIds.isEmpty()
                && relationshipIds.equals(path.hops().stream().map(Hop::relationshipId).sorted().toList());
    }
}
