package com.easybi.dataset;

import com.easybi.common.ApiException;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.Relationship;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetApi.FieldSuggestion;
import com.easybi.dataset.DatasetApi.JoinSuggestion;
import com.easybi.dataset.DatasetApi.Suggestions;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.FieldSuggester.Suggestion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Helps build a dataset fast, by hand or by the AI: for a base table, the tables its foreign keys connect it to (in
 * both directions) and proposed fields for each, ready to send back as a dataset request.
 */
@Service
public class DatasetSuggestionService {

    static final int MAX_JOINS = 100;
    static final int MAX_FIELDS_PER_TABLE = 300;

    private final CatalogLookup catalog;

    public DatasetSuggestionService(CatalogLookup catalog) {
        this.catalog = catalog;
    }

    public Suggestions suggest(long tableId) {
        TableInfo table = catalog.table(tableId).filter(TableInfo::active)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
        String baseAlias = FieldSuggester.alias(table.name());
        Set<String> taken = new HashSet<>();
        List<FieldSuggestion> baseFields = fields(table, Set.of(), null, taken);
        Set<String> aliases = new HashSet<>(Set.of(baseAlias));
        Map<Long, TableInfo> infos = new HashMap<>();
        List<JoinSuggestion> joins = new ArrayList<>();
        for (Relationship r : catalog.relationships(tableId)) {
            if (joins.size() >= MAX_JOINS) {
                break;
            }
            TableInfo other = infos.computeIfAbsent(r.otherTableId(), id -> catalog.table(id).orElseThrow());
            String alias = uniqueAlias(FieldSuggester.alias(other.name()), aliases);
            Set<String> joinColumns = new HashSet<>();
            r.joinColumns().forEach(c -> joinColumns.add(c.childColumn()));
            joins.add(new JoinSuggestion(other.id(), other.schema(), other.name(), alias, r.direction(),
                    r.constraintName(), r.joinColumns(), r.cardinality(), JoinType.LEFT,
                    fields(other, joinColumns, alias, new HashSet<>(taken))));
        }
        return new Suggestions(table.id(), table.schema(), table.name(), table.objectType(), table.rowEstimate(),
                baseAlias, baseFields, joins);
    }

    /** Proposed fields of one table; names that clash with {@code taken} get the alias as prefix. */
    private static List<FieldSuggestion> fields(TableInfo table, Set<String> skip, String alias, Set<String> taken) {
        List<FieldSuggestion> fields = new ArrayList<>();
        for (ColumnInfo column : table.columns()) {
            if (skip.contains(column.name()) || fields.size() >= MAX_FIELDS_PER_TABLE) {
                continue;
            }
            String name = FieldSuggester.fieldName(column.name());
            String label = FieldSuggester.label(column.name());
            if (taken.contains(name) && alias != null) {
                name = FieldSuggester.fieldName(alias + "_" + name);
                label = FieldSuggester.label(alias) + " " + label;
            }
            taken.add(name);
            Suggestion s = FieldSuggester.suggest(column.name(), column.dataType(), table.keyColumns());
            fields.add(new FieldSuggestion(name, column.name(), label, s.role(), s.aggregation(), s.format(),
                    DataKind.of(column.dataType()), column.dataType()));
        }
        return fields;
    }

    private static String uniqueAlias(String alias, Set<String> taken) {
        String candidate = alias;
        int n = 2;
        while (taken.contains(candidate)) {
            candidate = (alias.length() > 36 ? alias.substring(0, 36) : alias) + "_" + n++;
        }
        taken.add(candidate);
        return candidate;
    }
}
