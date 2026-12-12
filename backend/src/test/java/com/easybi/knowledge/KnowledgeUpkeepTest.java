package com.easybi.knowledge;

import com.easybi.knowledge.KnowledgeUpkeep.Change;
import com.easybi.knowledge.KnowledgeUpkeep.State;
import com.easybi.knowledge.KnowledgeUpkeep.TableRow;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeUpkeepTest {

    private static TableRow table(long id, String status, long firstSeen, String... columns) {
        return new TableRow(id, "t" + id, status, firstSeen, List.of(columns));
    }

    @Test
    void findsNewChangedRemovedAndReturningTables() {
        List<TableRow> tables = List.of(
                table(1, "ACTIVE", 7, "id"),                 // new in scan 7
                table(2, "ACTIVE", 3, "id", "name", "extra"), // a column added, one removed
                table(3, "REMOVED", 3, "id"),                // removed
                table(4, "ACTIVE", 3, "id"),                 // back after removal
                table(5, "ACTIVE", 3, "id"),                 // unchanged
                table(6, "ACTIVE", 3, "id"),                 // no state, not new: baseline
                table(7, "REMOVED", 3, "id"));               // removed earlier, still removed
        Map<Long, State> states = Map.of(
                2L, new State(List.of("id", "name", "old"), true),
                3L, new State(List.of("id"), true),
                4L, new State(List.of("id"), false),
                5L, new State(List.of("id"), true),
                7L, new State(List.of("id"), false));
        Change change = KnowledgeUpkeep.compare(tables, states, 7);
        assertThat(change.newTables()).extracting(m -> m.get("id")).containsExactly(1L, 4L);
        assertThat(change.newTables().get(1)).containsEntry("returned", true);
        assertThat(change.changedTables()).singleElement().satisfies(m -> {
            assertThat(m).containsEntry("id", 2L);
            assertThat(m.get("addedColumns")).isEqualTo(List.of("extra"));
            assertThat(m.get("removedColumns")).isEqualTo(List.of("old"));
        });
        assertThat(change.removedTables()).extracting(m -> m.get("name")).containsExactly("t3");
        assertThat(change.isEmpty()).isFalse();
        assertThat(KnowledgeUpkeep.compare(List.of(table(5, "ACTIVE", 3, "id")), states, 7).isEmpty()).isTrue();
    }
}
