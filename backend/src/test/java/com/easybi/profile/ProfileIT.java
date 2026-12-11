package com.easybi.profile;

import com.easybi.connection.SourceRegistry;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.graph.GraphTestSupport;
import com.easybi.profile.ColumnProfiler.TableResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Column profiling: results, policy-covered columns, roles, scope and the sample bounds. */
class ProfileIT extends GraphTestSupport {

    @Autowired
    SourceRegistry sources;

    @Autowired
    CatalogLookup catalog;

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("graphprof");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema graphprof;
                create table graphprof.person (id int primary key, name varchar(50), region varchar(10),
                    email varchar(100), score numeric(5, 2), born date, tags jsonb);
                insert into graphprof.person
                    select i, case when i % 5 = 0 then null else 'name' || (i % 12) end,
                           case i % 3 when 0 then 'NORTH' when 1 then 'SOUTH' else 'WEST' end,
                           'p' || i || '@example.org', i, date '2000-01-01' + i, '{"a": 1}'
                    from generate_series(1, 30) i;
                create table graphprof.empty_thing (id int primary key, label text);
                """;
    }

    private JsonNode runJob(MockHttpSession session, Map<String, Object> request) {
        long job = id(post(session, "/api/profiles/jobs", request), 202);
        for (int i = 0; i < 300; i++) {
            JsonNode view = body(get(session, "/api/profiles/jobs/" + job), 200);
            if (!"RUNNING".equals(view.get("status").asString())) {
                return view;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Profiling job " + job + " did not finish");
    }

    private static JsonNode column(JsonNode profile, String name) {
        for (JsonNode c : profile.get("columns")) {
            if (c.get("column").asString().equals(name)) {
                return c;
            }
        }
        throw new AssertionError("No profile for column " + name);
    }

    @Test
    void stewardsProfileTablesWithoutRevealingPolicyColumns() {
        MockHttpSession steward = member(null, "DATA_STEWARD");
        long person = tableId("graphprof", "person");
        columnPolicy("graphprof", "person", "email", "MASK_FULL");
        columnPolicy("graphprof", "person", "region", "HIDE");

        JsonNode job = runJob(steward, Map.of("tableId", person));
        assertThat(job.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(job.get("processed").asInt()).isEqualTo(1);
        assertThat(countAudit("PROFILE_JOB_STARTED", job.get("id").asLong())).isEqualTo(1);
        assertThat(countAudit("PROFILE_JOB_FINISHED", job.get("id").asLong())).isEqualTo(1);
        assertThat(body(get(steward, "/api/profiles/jobs?tableId=" + person), 200))
                .extracting(j -> j.get("id").asLong()).contains(job.get("id").asLong());
        assertThat(body(get(steward, "/api/profiles/jobs?tableId=" + tableId("graphprof", "empty_thing")), 200))
                .extracting(j -> j.get("id").asLong()).doesNotContain(job.get("id").asLong());

        JsonNode profile = body(get(steward, "/api/profiles/tables/" + person), 200);
        assertThat(profile.get("sampleRows").asLong()).isEqualTo(30);
        assertThat(profile.get("sampled").asBoolean()).isFalse();
        assertThat(profile.get("columnsProfiled").asInt()).isEqualTo(7);
        JsonNode name = column(profile, "name");
        assertThat(name.get("nullCount").asLong()).isEqualTo(6);
        assertThat(name.get("nullPct").asDouble()).isEqualTo(20.0);
        assertThat(name.get("distinctCount").asLong()).isEqualTo(12);
        assertThat(name.get("topValues").size()).isEqualTo(10);
        JsonNode score = column(profile, "score");
        assertThat(score.get("min").asString()).isEqualTo("1.00");
        assertThat(score.get("max").asString()).isEqualTo("30.00");
        assertThat(column(profile, "born").get("min").asString()).isEqualTo("2000-01-02");
        JsonNode tags = column(profile, "tags");
        assertThat(tags.path("distinctCount").isNull() || tags.path("distinctCount").isMissingNode()).isTrue();
        assertThat(tags.get("notes").toString()).contains("UNSUPPORTED_TYPE");

        for (String covered : List.of("email", "region")) {
            JsonNode c = column(profile, covered);
            assertThat(c.get("notes").toString()).contains("POLICY");
            assertThat(c.path("topValues").isNull() || c.path("topValues").isMissingNode()).isTrue();
            assertThat(profile.toString()).doesNotContain("@example.org").doesNotContain("NORTH");
        }

        // A policy added after profiling hides the stored values too.
        columnPolicy("graphprof", "person", "name", "HIDE");
        JsonNode later = column(body(get(steward, "/api/profiles/tables/" + person), 200), "name");
        assertThat(later.path("topValues").isNull() || later.path("topValues").isMissingNode()).isTrue();
        assertThat(later.get("notes").toString()).contains("POLICY");
        assertThat(later.get("nullCount").asLong()).isEqualTo(6);
    }

    @Test
    void rolesScopeAndRequestsAreChecked() {
        MockHttpSession analyst = member(null, "ANALYST");
        long person = tableId("graphprof", "person");
        assertThat(post(analyst, "/api/profiles/jobs", Map.of("tableId", person))).hasStatus(403);
        assertThat(get(analyst, "/api/profiles/jobs")).hasStatus(403);

        MockHttpSession dataAdmin = member(null, "DATA_ADMIN");
        assertThat(detail(post(dataAdmin, "/api/profiles/jobs", Map.of("tableId", tableId("hr", "Employee"))),
                400)).contains("outside the profiling scope");
        assertThat(post(dataAdmin, "/api/profiles/jobs", Map.of())).hasStatus(400);
        assertThat(post(dataAdmin, "/api/profiles/jobs", Map.of("tableId", person, "schemaId", 1))).hasStatus(400);
        assertThat(post(dataAdmin, "/api/profiles/jobs", Map.of("tableId", 99999999))).hasStatus(404);
        assertThat(post(dataAdmin, "/api/profiles/jobs", Map.of("schemaId", 99999999))).hasStatus(404);
        assertThat(get(dataAdmin, "/api/profiles/tables/" + tableId("graphprof", "empty_thing"))).hasStatus(404);

        long schemaId = platform.sql("select id from bi_schema where source_id = 'test' and name = 'graphprof'")
                .query(Long.class).single();
        JsonNode job = runJob(dataAdmin, Map.of("schemaId", schemaId));
        assertThat(job.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(job.get("totalTables").asInt()).isEqualTo(2);
        JsonNode empty = body(get(dataAdmin, "/api/profiles/tables/" + tableId("graphprof", "empty_thing")), 200);
        assertThat(empty.get("sampleRows").asLong()).isZero();
        assertThat(column(empty, "label").get("nullPct").asDouble()).isZero();
        assertThat(body(get(dataAdmin, "/api/profiles/jobs?limit=5"), 200).size()).isBetween(1, 5);
        assertThat(get(dataAdmin, "/api/profiles/jobs/99999999")).hasStatus(404);
    }

    @Test
    void profilingIsBoundedBySampleRowsColumnsAndValueLength() {
        ProfileProperties tight = new ProfileProperties(10, 5, 3, 2, 50, 10, 5);
        ColumnProfiler profiler = new ColumnProfiler(tight);
        TableInfo person = catalog.table(tableId("graphprof", "person")).orElseThrow();
        TableResult result = profiler.profile(sources.forKey("test"), "graphprof", "person", person.columns(),
                30L, Set.of());
        assertThat(result.sampleRows()).isEqualTo(10);
        assertThat(result.sampled()).isTrue();
        assertThat(result.columnsTotal()).isEqualTo(7);
        assertThat(result.columns()).hasSize(3);
        assertThat(result.columns().get(1).topValues()).hasSizeLessThanOrEqualTo(2);
        assertThat(result.columns().get(0).distinctEstimate()).as("unique-looking: scaled to the table")
                .isEqualTo(30L);
    }
}
