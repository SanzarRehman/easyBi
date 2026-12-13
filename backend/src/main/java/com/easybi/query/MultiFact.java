package com.easybi.query;

import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.JoinType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fan-out analysis of a dataset's join tree, and the plan of a multi-fact query (the "chasm trap" fix). Pure.
 *
 * <p>A SUM, AVG or COUNT over a table is repeated when the query joins a table on the "many" side of a
 * one-to-many relationship seen from it. When that table is there only because <em>another measure</em> needs it
 * (two fact tables below a shared parent, or a measure on the parent next to one on a child), joining everything
 * once overstates the totals. The query then aggregates each group of measures ("branch") on its own, joining only
 * the tables its measures, the dimensions and the filters need, and the branches are combined on the dimensions.
 *
 * <p>The split happens only when another measure's tables would repeat a measure that the dimensions' tables do
 * not repeat. A query with one measure table, or whose measures only a dimension or a filter repeats, compiles as
 * before (with the fan-out warning).
 *
 * <p>Filters, per branch: a filter on tables the branch joins anyway, or on tables it can join without repeating
 * one of its measures, is a WHERE condition as usual. A filter on a table that would repeat the branch's measures
 * (a column of another fact) restricts the branch through a semi-join, {@code EXISTS}, with that table's row
 * policy applied: the branch then counts the rows the single join would keep, each once. All such filters under
 * the same table are one {@code EXISTS}, so they must hold for the same row, as in the join. The semi-join drops
 * the rows that have no match; that is what the join does, unless the table is outer-joined and a filter keeps empty
 * values (NEQ, NOT_IN, IS_NULL, masked columns, calculated fields). Such a filter, and one over two tables the branch
 * does not join, is joined instead, and the measures it repeats keep their warning.
 */
final class MultiFact {

    /** One aggregate a branch computes: its SQL, the tables it reads and those it adds up (SUM, AVG, COUNT). */
    record Unit(String sql, Set<String> tables, Set<String> fan, DataKind kind, boolean counting) {
    }

    /** The tables a filter reads, and whether a row whose columns are all empty never passes it. */
    record FilterTables(Set<String> tables, boolean nullRejecting) {
    }

    /** Filters (by index) on tables below {@code root}, applied together as one semi-join over {@code tables}. */
    record Exists(String root, Set<String> tables, List<Integer> filters) {
    }

    /**
     * One aggregate of the plan: the units it computes, the tables it joins, the filters applied in its WHERE and
     * those applied as semi-joins.
     */
    record Branch(List<Integer> units, Set<String> scope, List<Integer> direct, List<Exists> exists) {
    }

    /** {@code branchOf[u]} is the branch that computes unit {@code u}. */
    record Plan(List<Branch> branches, int[] branchOf) {
    }

    /** Why a measure may be overstated: rows of {@code table} repeat for every matching row of {@code many}. */
    record Repeat(String table, String many) {
    }

    private final Dataset dataset;

    MultiFact(Dataset dataset) {
        this.dataset = dataset;
    }

    /** The tables with every table on their path to the base table. */
    Set<String> closure(Collection<String> tables) {
        Set<String> result = new LinkedHashSet<>();
        result.add(dataset.base().alias());
        for (String alias : tables) {
            DatasetTable t = dataset.table(alias).orElseThrow();
            result.add(t.alias());
            while (!t.base()) {
                t = dataset.table(t.parentAlias()).orElseThrow();
                result.add(t.alias());
            }
        }
        return result;
    }

    /**
     * The first table of {@code scope} (in its order) whose join repeats rows of one of the {@code fan} tables, or
     * null. A many-to-one join repeats the "one" side when the measure is below it, a one-to-many join when the
     * measure is above it; how many rows a range join matches cannot be known and a CROSS join repeats both sides,
     * so those repeat either side.
     */
    Repeat repeat(Set<String> fan, Collection<String> scope) {
        for (String measureTable : fan) {
            for (String alias : scope) {
                DatasetTable join = dataset.table(alias).orElseThrow();
                if (join.base()) {
                    continue;
                }
                boolean below = subtree(join.alias()).contains(measureTable);
                String many = null;
                if (join.joinType() == JoinType.CROSS || join.rangeJoin()) {
                    many = below ? join.parentAlias() : join.alias();
                } else if (join.cardinality() == Cardinality.MANY_TO_ONE && below) {
                    many = join.parentAlias();
                } else if (join.cardinality() == Cardinality.ONE_TO_MANY && !below) {
                    many = join.alias();
                }
                if (many != null) {
                    return new Repeat(measureTable, many);
                }
            }
        }
        return null;
    }

    Set<String> subtree(String alias) {
        Set<String> result = new HashSet<>(Set.of(alias));
        for (DatasetTable child : dataset.children(alias)) {
            result.addAll(subtree(child.alias()));
        }
        return result;
    }

    /**
     * The branches of a multi-fact query, or null when one aggregate over all tables gives the same numbers.
     *
     * @param dimensions the tables of the dimensions (every branch joins them)
     * @param units      the aggregates of the query (measures, HAVING and top N values), without duplicates
     * @param filters    the filters, in order
     */
    Plan plan(Set<String> dimensions, List<Unit> units, List<FilterTables> filters) {
        Set<String> shared = closure(dimensions);
        List<Set<String>> cores = new ArrayList<>();
        for (Unit u : units) {
            Set<String> core = new LinkedHashSet<>(shared);
            core.addAll(closure(u.tables()));
            cores.add(core);
        }
        boolean split = false;
        for (int k = 0; k < units.size() && !split; k++) {
            for (int j = 0; j < units.size() && !split; j++) {
                Set<String> both = new LinkedHashSet<>(cores.get(k));
                both.addAll(cores.get(j));
                split = repeat(units.get(k).fan(), both) != null && repeat(units.get(k).fan(), cores.get(k)) == null;
            }
        }
        if (!split) {
            return null;
        }
        List<List<Integer>> groups = new ArrayList<>();
        List<Set<String>> scopes = new ArrayList<>();
        int[] branchOf = new int[units.size()];
        for (int k = 0; k < units.size(); k++) {
            int target = -1;
            for (int b = 0; b < groups.size() && target < 0; b++) {
                Set<String> candidate = new LinkedHashSet<>(scopes.get(b));
                candidate.addAll(cores.get(k));
                List<Integer> members = new ArrayList<>(groups.get(b));
                members.add(k);
                if (fits(members, candidate, units, cores)) {
                    target = b;
                    scopes.set(b, candidate);
                }
            }
            if (target < 0) {
                target = groups.size();
                groups.add(new ArrayList<>());
                scopes.add(new LinkedHashSet<>(cores.get(k)));
            }
            groups.get(target).add(k);
            branchOf[k] = target;
        }
        List<Branch> branches = new ArrayList<>();
        for (int b = 0; b < groups.size(); b++) {
            branches.add(placeFilters(groups.get(b), scopes.get(b), units, cores, filters));
        }
        return new Plan(List.copyOf(branches), branchOf);
    }

    /** Whether joining {@code scope} repeats none of the units that a query of their own would not repeat. */
    private boolean fits(List<Integer> members, Set<String> scope, List<Unit> units, List<Set<String>> cores) {
        for (int k : members) {
            Unit u = units.get(k);
            if (repeat(u.fan(), scope) != null && repeat(u.fan(), cores.get(k)) == null) {
                return false;
            }
        }
        return true;
    }

    private Branch placeFilters(List<Integer> members, Set<String> start, List<Unit> units, List<Set<String>> cores,
                                List<FilterTables> filters) {
        Set<String> scope = new LinkedHashSet<>(start);
        List<Integer> direct = new ArrayList<>();
        List<Integer> pending = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++) {
            Set<String> tables = closure(filters.get(i).tables());
            Set<String> candidate = new LinkedHashSet<>(scope);
            candidate.addAll(tables);
            if (scope.containsAll(tables) || fits(members, candidate, units, cores)) {
                scope.addAll(tables);
                direct.add(i);
            } else {
                pending.add(i);
            }
        }
        while (true) {
            pending.removeIf(i -> {
                boolean inside = scope.containsAll(closure(filters.get(i).tables()));
                if (inside) {
                    direct.add(i);
                }
                return inside;
            });
            Map<String, Exists> semi = new LinkedHashMap<>();
            Integer forced = null;
            for (int i : pending) {
                Set<String> extra = new LinkedHashSet<>(closure(filters.get(i).tables()));
                extra.removeAll(scope);
                List<String> roots = extra.stream()
                        .filter(a -> scope.contains(dataset.table(a).orElseThrow().parentAlias())).toList();
                if (roots.size() != 1) {
                    forced = i;
                    break;
                }
                Exists e = semi.computeIfAbsent(roots.getFirst(), r -> new Exists(r, new LinkedHashSet<>(),
                        new ArrayList<>()));
                e.tables().addAll(extra);
                e.filters().add(i);
            }
            if (forced == null) {
                for (Exists e : semi.values()) {
                    boolean outer = !dataset.table(e.root()).orElseThrow().joinType().mandatory();
                    if (outer && e.filters().stream().anyMatch(i -> !filters.get(i).nullRejecting())) {
                        forced = e.filters().getFirst();
                        break;
                    }
                }
            }
            if (forced == null) {
                direct.sort(null);
                List<Exists> exists = semi.values().stream().map(e -> new Exists(e.root(), Set.copyOf(e.tables()),
                        List.copyOf(e.filters()))).toList();
                return new Branch(List.copyOf(members), scope, List.copyOf(direct), exists);
            }
            // Joined after all: the measures it repeats keep their warning.
            scope.addAll(closure(filters.get(forced).tables()));
        }
    }
}
