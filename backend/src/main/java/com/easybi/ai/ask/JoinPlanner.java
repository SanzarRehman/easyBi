package com.easybi.ai.ask;

import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.ask.AskApi.Clarification;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.JoinPathService;
import com.easybi.knowledge.JoinPreferenceService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Builds the join tree of a proposed dataset from the tables the model named, along verified relationships only
 * (the join-path service: Neo4j when available, else the platform database). The model never gives join columns:
 * every join, including bridge tables the model did not name, comes from the relationship registry.
 */
@Component
class JoinPlanner {

    /** A table the model named: its alias (the fields refer to it) and catalog id. */
    record Requested(String alias, long tableId) {
    }

    /**
     * The dataset's tables (base first, then joins in an order where every parent comes before its children), or a
     * question for the user when the tables can be joined in more than one equally short way.
     */
    record Plan(List<TableRequest> tables, List<String> warnings, Clarification clarification) {
    }

    private final JoinPathService paths;
    private final JoinPreferenceService preferences;

    JoinPlanner(JoinPathService paths) {
        this(paths, null);
    }

    @Autowired
    JoinPlanner(JoinPathService paths, JoinPreferenceService preferences) {
        this.paths = paths;
        this.preferences = preferences;
    }

    /**
     * @param requested the model's tables, base first
     * @param used      aliases the model's fields use: a table that cannot be joined is an error when used, else
     *                  it is left out with a warning
     * @param names     a table's display name (schema.table) by id
     */
    Plan plan(List<Requested> requested, Set<String> used, LongFunction<String> names) {
        return plan(requested, used, names, List.of());
    }

    /**
     * As above; where tables join in several equally short ways, a path the user chose earlier ({@code choices}, the
     * latest last) is used when it is one of the verified paths found now, else the only one through tables already
     * wanted, else the one data stewards prefer. A choice or preference never adds a path: it only picks among the
     * verified ones.
     */
    Plan plan(List<Requested> requested, Set<String> used, LongFunction<String> names, List<JoinChoice> choices) {
        Requested base = requested.getFirst();
        Map<Long, String> tree = new LinkedHashMap<>();
        Map<Long, String> wanted = new LinkedHashMap<>();
        // A table named again is joined to itself (an employee's manager): it is planned after the others.
        List<Requested> again = new ArrayList<>();
        List<Requested> distinct = new ArrayList<>();
        for (Requested r : requested) {
            if (wanted.putIfAbsent(r.tableId(), r.alias()) == null) {
                distinct.add(r);
            } else {
                again.add(r);
            }
        }
        List<TableRequest> tables = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> aliases = new HashSet<>();
        tree.put(base.tableId(), base.alias());
        aliases.add(base.alias());
        tables.add(new TableRequest(base.alias(), base.tableId(), null, null, null, null));
        for (Requested r : distinct.subList(1, distinct.size())) {
            if (tree.containsKey(r.tableId())) {
                continue; // already added as a bridge on the way to an earlier table
            }
            JoinPathResult result = paths.find(base.tableId(), r.tableId(), false, true);
            if (!result.found()) {
                if (used.contains(r.alias())) {
                    throw new Invalid("No verified relationship links " + names.apply(r.tableId()) + " to "
                            + names.apply(base.tableId()) + ", so EasyBi cannot join them. Use tables that are "
                            + "related, or start from another base table.");
                }
                warnings.add(names.apply(r.tableId()) + " was left out: no verified relationship links it to "
                        + names.apply(base.tableId()));
                continue;
            }
            JoinPath path = chosen(result, choices);
            if (path == null) {
                path = choose(result, wanted.keySet(), tree.keySet());
            }
            if (path == null && preferences != null) {
                path = preferences.preferredAmong(result);
                if (path != null) {
                    warnings.add("Joined " + names.apply(base.tableId()) + " to " + names.apply(r.tableId())
                            + " along the path data stewards prefer: " + describe(path));
                }
            }
            if (path == null) {
                List<JoinPath> all = all(result);
                return new Plan(List.of(), warnings, new Clarification("There is more than one way to join "
                        + names.apply(base.tableId()) + " to " + names.apply(r.tableId()) + ". Which one do you "
                        + "mean?", all.stream().map(JoinPlanner::describe).toList(),
                        all.stream().map(JoinChoice::of).toList()));
            }
            for (Hop hop : path.hops()) {
                if (tree.containsKey(hop.toTableId())) {
                    continue;
                }
                String alias = wanted.containsKey(hop.toTableId()) ? wanted.get(hop.toTableId())
                        : bridgeAlias(hop.toTable(), aliases, wanted.values());
                if (!wanted.containsKey(hop.toTableId())) {
                    warnings.add("Joined " + names.apply(hop.toTableId()) + " to link "
                            + names.apply(r.tableId()) + " (a verified relationship path)");
                }
                aliases.add(alias);
                tables.add(new TableRequest(alias, hop.toTableId(), tree.get(hop.fromTableId()), JoinType.LEFT,
                        cardinality(hop), joinColumns(hop)));
                tree.put(hop.toTableId(), alias);
            }
        }
        Map<Long, String> lastCopy = new HashMap<>(tree);
        for (Requested r : again) {
            String parent = lastCopy.get(r.tableId());
            if (parent == null) {
                // The first copy itself was left out, so there is nothing to join this one to.
                if (used.contains(r.alias())) {
                    throw new Invalid(names.apply(r.tableId()) + " cannot be joined to " + names.apply(base.tableId())
                            + ", so its copy " + r.alias() + " cannot be used either");
                }
                continue;
            }
            int before = tables.size();
            Clarification question = joinToItself(r, parent, used, names, choices, aliases, tables, warnings);
            if (question != null) {
                return new Plan(List.of(), warnings, question);
            }
            if (tables.size() > before) {
                lastCopy.put(r.tableId(), r.alias());
            }
        }
        return new Plan(tables, warnings, null);
    }

    /**
     * Joins another copy of a table to the latest copy already planned ({@code parent}), along a verified
     * relationship from the table to itself: the new copy is the row the parent points to (its manager, its parent
     * category). Several such relationships: a path the user chose, else the one stewards prefer, else a question.
     */
    private Clarification joinToItself(Requested r, String parent, Set<String> used, LongFunction<String> names,
                                       List<JoinChoice> choices, Set<String> aliases, List<TableRequest> tables,
                                       List<String> warnings) {
        String table = names.apply(r.tableId());
        if (aliases.contains(r.alias())) {
            throw new Invalid("Give each copy of " + table + " its own alias");
        }
        List<JoinPath> self = paths.selfPaths(r.tableId());
        if (self.isEmpty()) {
            if (used.contains(r.alias())) {
                throw new Invalid("No verified relationship links " + table + " to itself, so EasyBi cannot join it "
                        + "to itself. Name each table once.");
            }
            warnings.add("The second " + table + " (" + r.alias() + ") was left out: no verified relationship links "
                    + "it to itself");
            return null;
        }
        JoinPath path = self.size() == 1 ? self.getFirst() : null;
        for (int i = choices == null ? -1 : choices.size() - 1; path == null && i >= 0; i--) {
            JoinChoice choice = choices.get(i);
            path = self.stream().filter(choice::matches).findFirst().orElse(null);
        }
        if (path == null && preferences != null) {
            path = preferences.preferredAmong(new JoinPathResult(r.tableId(), r.tableId(), true, self.getFirst(),
                    true, self.subList(1, self.size()), false, null));
        }
        if (path == null) {
            return new Clarification("There is more than one way to join " + table + " to itself. Which one do you "
                    + "mean?", self.stream().map(JoinPlanner::describe).toList(),
                    self.stream().map(JoinChoice::of).toList());
        }
        Hop hop = path.hops().getFirst();
        aliases.add(r.alias());
        tables.add(new TableRequest(r.alias(), r.tableId(), parent, JoinType.LEFT, cardinality(hop),
                joinColumns(hop)));
        warnings.add("Joined " + table + " to itself (" + describe(path) + "): " + r.alias() + " is the row "
                + parent + " points to");
        return null;
    }

    /** The found path the user chose (the latest matching choice), or null; only among ambiguous results. */
    static JoinPath chosen(JoinPathResult result, List<JoinChoice> choices) {
        if (!result.ambiguous() || choices == null) {
            return null;
        }
        List<JoinPath> all = all(result);
        for (int i = choices.size() - 1; i >= 0; i--) {
            JoinChoice choice = choices.get(i);
            for (JoinPath p : all) {
                if (choice.matches(p)) {
                    return p;
                }
            }
        }
        return null;
    }

    private static List<JoinPath> all(JoinPathResult result) {
        List<JoinPath> all = new ArrayList<>();
        all.add(result.path());
        all.addAll(result.alternatives());
        return all;
    }

    /**
     * The path to use: the only one, or among equally short ones the single one whose tables are all wanted or
     * already joined. Null when that leaves more than one (the user has to choose).
     */
    static JoinPath choose(JoinPathResult result, Set<Long> wanted, Set<Long> joined) {
        if (!result.ambiguous()) {
            return result.path();
        }
        List<JoinPath> known = all(result).stream().filter(p -> p.hops().stream()
                .allMatch(h -> wanted.contains(h.toTableId()) || joined.contains(h.toTableId()))).toList();
        return known.size() == 1 ? known.getFirst() : null;
    }

    /** The dataset cardinality of a hop seen from its parent; many-to-many joins are not supported. */
    static Cardinality cardinality(Hop hop) {
        return switch (hop.cardinality()) {
            case MANY_TO_ONE -> Cardinality.MANY_TO_ONE;
            case ONE_TO_MANY -> Cardinality.ONE_TO_MANY;
            case ONE_TO_ONE -> Cardinality.ONE_TO_ONE;
            case MANY_TO_MANY -> throw new Invalid("The only verified path to " + hop.toTable() + " is a "
                    + "many-to-many relationship, which a dataset cannot join directly; use the table between them");
        };
    }

    static List<JoinColumn> joinColumns(Hop hop) {
        List<JoinColumn> columns = new ArrayList<>();
        for (int i = 0; i < hop.fromColumns().size(); i++) {
            columns.add(new JoinColumn(hop.fromColumns().get(i), hop.toColumns().get(i)));
        }
        return columns;
    }

    /** An alias for a bridge table: its name in snake case, made unique. */
    static String bridgeAlias(String table, Set<String> taken, java.util.Collection<String> reserved) {
        String name = table.contains(".") ? table.substring(table.lastIndexOf('.') + 1) : table;
        String base = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = "t_" + base;
        }
        base = base.length() > 40 ? base.substring(0, 40) : base;
        String alias = base;
        for (int i = 2; taken.contains(alias) || reserved.contains(alias); i++) {
            alias = base + "_" + i;
        }
        return alias;
    }

    /** A path in words: {@code sales.sales_order.customer_id → sales.customer.id}. */
    static String describe(JoinPath path) {
        List<String> steps = new ArrayList<>();
        for (Hop h : path.hops()) {
            steps.add(h.fromTable() + "." + String.join("+", h.fromColumns()) + " → " + h.toTable() + "."
                    + String.join("+", h.toColumns()));
        }
        return String.join(", then ", steps);
    }
}
