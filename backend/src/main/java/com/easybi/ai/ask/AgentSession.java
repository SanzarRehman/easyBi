package com.easybi.ai.ask;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.ai.ask.AskService.Draft;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.identity.AppUser;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/**
 * What one agent question knows and has used: the caller, the tables the model has seen in tool results (only those
 * may go into its dataset), the caller's access plans, and how many source queries it has run.
 */
final class AgentSession {

    private final AppUser user;
    private final long workspaceId;
    private final AgentProperties limits;
    private final LocalDate today;
    private final CatalogLookup catalog;
    private final AccessPlanner planner;
    private final Set<Long> seen = new LinkedHashSet<>();
    private final Map<Long, TableInfo> infos = new LinkedHashMap<>();
    private final Map<Long, TableAccessPlan> plans = new HashMap<>();
    private Function<JsonNode, Draft> interpreter;
    private int sourceQueries;

    AgentSession(AppUser user, long workspaceId, AgentProperties limits, LocalDate today, CatalogLookup catalog,
                 AccessPlanner planner) {
        this.user = user;
        this.workspaceId = workspaceId;
        this.limits = limits;
        this.today = today;
        this.catalog = catalog;
        this.planner = planner;
    }

    AppUser user() {
        return user;
    }

    long workspaceId() {
        return workspaceId;
    }

    AgentProperties limits() {
        return limits;
    }

    LocalDate today() {
        return today;
    }

    /** Turns a final answer (or a check or preview) into a validated draft; Ask's own path-proposal rules. */
    AgentSession interpreter(Function<JsonNode, Draft> value) {
        this.interpreter = value;
        return this;
    }

    Draft interpret(JsonNode answer) {
        return interpreter.apply(answer);
    }

    void saw(Collection<Long> tableIds) {
        seen.addAll(tableIds);
    }

    void saw(long tableId) {
        seen.add(tableId);
    }

    boolean seen(long tableId) {
        return seen.contains(tableId);
    }

    /** The seen tables that still exist, loaded once: the tables a proposal may name. */
    Map<Long, TableInfo> infos() {
        for (Long id : seen) {
            if (!infos.containsKey(id)) {
                catalog.table(id).ifPresent(info -> infos.put(id, info));
            }
        }
        return infos;
    }

    TableAccessPlan plan(long tableId) {
        return plans.computeIfAbsent(tableId, id -> planner.plan(user, id));
    }

    /** True (and counted) when another query against the source is still allowed. */
    boolean takeSourceQuery() {
        if (sourceQueries >= limits.maxPreviews()) {
            return false;
        }
        sourceQueries++;
        return true;
    }
}
