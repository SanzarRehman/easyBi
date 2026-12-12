package com.easybi.ai.ask;

import com.easybi.ai.PromptData;
import com.easybi.knowledge.KnowledgeModel.ColumnKnowledge;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prepared knowledge in the Ask prompts, compactly: a table's kind, grain and whether it was empty when profiled;
 * a column's meaning, role, unit and code meanings. Drafts nobody reviewed are marked. Code meanings name values,
 * so they are left out for masked columns and for callers whose row policies limit the table.
 */
final class KnowledgeData {

    static final int COLUMN_TEXT = 110;
    static final int MAX_VALUES = 10;
    private static final Set<ColumnRole> PLAIN = Set.of(ColumnRole.TECHNICAL, ColumnRole.VERSION);

    private KnowledgeData() {
    }

    static void table(Map<String, Object> table, TableKnowledge k) {
        if (k == null) {
            return;
        }
        if (k.kind() != null) {
            table.put("kind", k.kind().name());
        }
        if (k.grain() != null) {
            table.put("grain", PromptData.cap(k.grain(), 150));
        }
        if (Boolean.TRUE.equals(k.emptyWhenProfiled())) {
            table.put("emptyWhenProfiled", true);
        }
        if ("AI".equals(k.source()) && !k.reviewed()) {
            table.put("draftDescriptions", true);
        }
    }

    /** Adds what is known about a column; technical columns get their role only. */
    static void column(Map<String, Object> column, ColumnKnowledge k, boolean masked, boolean rowLimited) {
        if (k == null) {
            return;
        }
        if (k.role() != null && k.role() != ColumnRole.OTHER) {
            column.put("role", k.role().name());
        }
        if (k.role() != null && PLAIN.contains(k.role())) {
            return;
        }
        if (k.description() != null) {
            column.put("about", PromptData.cap(k.description(), COLUMN_TEXT));
        }
        if (k.unit() != null) {
            column.put("unit", k.unit());
        }
        if (!masked && !rowLimited && !k.values().isEmpty()) {
            List<String> values = new ArrayList<>();
            for (ValueMeaning v : k.values().stream().limit(MAX_VALUES).toList()) {
                values.add(PromptData.cap(v.value(), 40) + " = " + PromptData.cap(v.meaning(), 60));
            }
            column.put("values", values);
        }
    }
}
