package com.easybi.graph;

import com.easybi.SemanticTestSupport;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/**
 * Graph tests: a small fixture of in-scope ({@code graph%}) and out-of-scope ({@code outgraph}) schemas in the
 * source database, created before the class and dropped after it. Each class uses its own schema names, because
 * registry rows (a rejection, for example) survive a drop and a re-create.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class GraphTestSupport extends SemanticTestSupport {

    /** Schemas the fixture creates, dropped after the class. */
    protected abstract List<String> fixtureSchemas();

    /** SQL creating the fixture schemas and their data. */
    protected abstract String fixtureSql();

    @BeforeAll
    void createFixture() {
        dropFixture();
        sourceFixture.execute(fixtureSql());
    }

    @AfterAll
    void dropFixtureAndRescan() {
        dropFixture();
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private void dropFixture() {
        fixtureSchemas().forEach(s -> sourceFixture.execute("drop schema if exists " + s + " cascade"));
    }

    /** The relationships the list API returns for these query parameters (every page). */
    protected List<JsonNode> relationships(MockHttpSession session, String query) {
        List<JsonNode> all = new ArrayList<>();
        for (int page = 0; ; page++) {
            JsonNode result = body(get(session, "/api/relationships?size=100&page=" + page
                    + (query.isEmpty() ? "" : "&" + query)), 200);
            result.get("items").forEach(all::add);
            if (all.size() >= result.get("total").asLong() || result.get("items").isEmpty()) {
                return all;
            }
        }
    }

    /** Relationships between two catalog tables (either direction), any state. */
    protected List<JsonNode> between(String sourceSchema, String sourceTable, String targetSchema,
                                     String targetTable) {
        long source = tableId(sourceSchema, sourceTable);
        long target = tableId(targetSchema, targetTable);
        Predicate<JsonNode> matches = r -> {
            long s = r.get("source").get("tableId").asLong();
            long t = r.get("target").get("tableId").asLong();
            return s == source && t == target || s == target && t == source;
        };
        return relationships(admin, "tableId=" + source).stream().filter(matches).toList();
    }

    protected JsonNode only(List<JsonNode> nodes) {
        org.assertj.core.api.Assertions.assertThat(nodes).hasSize(1);
        return nodes.getFirst();
    }

    /** The application user behind a session (for calling services directly). */
    protected AppUser appUser(MockHttpSession session, Role... roles) {
        JsonNode me = body(get(session, "/api/auth/me"), 200);
        return new AppUser(me.get("id").asLong(), me.get("username").asString(), "Test", "", true,
                roles.length == 0 ? EnumSet.noneOf(Role.class) : EnumSet.of(roles[0], roles));
    }

    protected long countRows(String sql, Object... params) {
        return platform.sql(sql).params(params).query(Long.class).single();
    }
}
