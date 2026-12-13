package com.easybi.ai.ask;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/**
 * Ask proposing a dataset over a larger catalog: the model picks tables from a compact list, then names tables and
 * fields; EasyBi joins them along verified relationships, adds bridge tables, and asks back when the join is
 * ambiguous. The model is the stub server; its answers are scripted.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AskJoinPathIT extends AiIntegrationTest {

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("drop schema if exists graphask cascade");
        StringBuilder sql = new StringBuilder("""
                create schema graphask;
                create table graphask.student (id int primary key, full_name text);
                create table graphask.course (id int primary key, title text);
                create table graphask.enrolment (id int primary key, student_id int references graphask.student (id),
                    course_id int references graphask.course (id), grade int);
                create table graphask.airport (id int primary key, code text);
                create table graphask.flight (id int primary key, origin_id int references graphask.airport (id),
                    destination_id int references graphask.airport (id), seats int);
                create table graphask.weather (id int primary key, reading numeric);
                insert into graphask.student values (1, 'Ann'), (2, 'Bo');
                insert into graphask.course values (1, 'Maths'), (2, 'Art');
                insert into graphask.enrolment values (1, 1, 1, 5), (2, 2, 1, 4), (3, 1, 2, 3);
                """);
        for (int i = 1; i <= 10; i++) {
            sql.append("create table graphask.zebra_stat_").append(i).append(" (id int primary key, amount int);\n");
        }
        sourceFixture.execute(sql.toString());
    }

    @AfterAll
    void dropFixture() {
        sourceFixture.execute("drop schema if exists graphask cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private Map<String, Object> ask(String question) {
        return Map.of("workspaceId", workspace, "question", question);
    }

    private static String proposal(String tables, String fields, String query) {
        return """
                {"dataset": {"name": "Proposed", "description": "d", "tables": [%s], "fields": [%s]},
                 "query": %s, "visual": {"type": "TABLE"}, "title": "t", "explanation": "e", "assumptions": []}"""
                .formatted(tables, fields, query);
    }

    private static String field(String name, String alias, String column, String role, String aggregation) {
        return """
                {"name": "%s", "tableAlias": "%s", "column": "%s", "label": "%s", "role": "%s", "aggregation": "%s"}"""
                .formatted(name, alias, column, name, role, aggregation);
    }

    @Test
    void bridgeTablesComeFromVerifiedRelationshipsAndTheProposalRuns() {
        long student = tableId("graphask", "student");
        long course = tableId("graphask", "course");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(proposal("""
                {"alias": "c", "tableId": %d}, {"alias": "s", "tableId": %d}""".formatted(course, student),
                field("course", "c", "title", "DIMENSION", "NONE") + ", "
                        + field("students", "s", "id", "MEASURE", "COUNT_DISTINCT"),
                """
                {"dimensions": [{"field": "course"}], "measures": [{"field": "students",
                 "aggregation": "COUNT_DISTINCT"}], "filters": [], "sort": [{"field": "course"}]}"""));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask("How many student per course")), 200);
        JsonNode tables = draft.get("proposedDataset").get("tables");
        assertThat(tables).extracting(t -> t.get("alias").asString()).containsExactly("c", "enrolment", "s");
        assertThat(tables.get(1).get("parentAlias").asString()).isEqualTo("c");
        assertThat(tables.get(1).get("joinColumns").get(0).get("childColumn").asString()).isEqualTo("course_id");
        assertThat(tables.get(2).get("parentAlias").asString()).isEqualTo("enrolment");
        assertThat(draft.get("warnings").toString()).contains("Joined graphask.enrolment");

        long created = createDataset(analyst, json.convertValue(draft.get("proposedDataset"), Map.class));
        @SuppressWarnings("unchecked")
        Map<String, Object> query = new java.util.HashMap<>(json.convertValue(draft.get("query"), Map.class));
        query.put("datasetId", created);
        assertThat(rows(body(post(analyst, "/api/query", query), 200)))
                .containsExactly(List.of("Art", "1"), List.of("Maths", "2"));
    }

    @Test
    void anApprovedMetricTheQuestionNamesIsComputedAsDefined() {
        long course = tableId("graphask", "course");
        long enrolment = tableId("graphask", "enrolment");
        String name = "Grade points " + unique("m").substring(2);
        long term = body(post(admin, "/api/glossary/terms", Map.of("name", name, "definition", "Sum of grades")),
                201).get("id").asLong();
        body(post(admin, "/api/glossary/terms/" + term + "/submit", Map.of()), 200);
        body(post(admin, "/api/glossary/terms/" + term + "/approve", Map.of()), 200);
        body(put(admin, "/api/glossary/terms/" + term + "/rule", Map.of("kind", "METRIC", "tableId", enrolment,
                "expression", "SUM([grade])")), 200);
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String counted = proposal("""
                {"alias": "c", "tableId": %d}, {"alias": "e", "tableId": %d}""".formatted(course, enrolment),
                field("course", "c", "title", "DIMENSION", "NONE"),
                """
                {"dimensions": [{"field": "course"}], "measures": [{"aggregation": "COUNT"}]}""");
        String points = proposal("""
                {"alias": "c", "tableId": %d}, {"alias": "e", "tableId": %d}""".formatted(course, enrolment),
                field("course", "c", "title", "DIMENSION", "NONE") + ", "
                        + field("points", "e", "grade", "MEASURE", "SUM"),
                """
                {"dimensions": [{"field": "course"}], "measures": [{"field": "points", "aggregation": "SUM"}]}""");

        // Counting enrolments is not the metric: the definition goes back to the model, which corrects it.
        answer(counted);
        answer(points);
        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(name + " per course")), 200);
        assertThat(draft.get("proposedDataset").get("fields").toString()).contains("grade");
        assertThat(draft.get("warnings").toString()).doesNotContain("does not compute");
        List<List<String>> sent = sentMessages();
        assertThat(sent).hasSize(2);
        assertThat(String.join("\n", sent.get(1))).contains("approved business metrics")
                .contains("\"" + name + "\" is SUM([grade]) over graphask.enrolment");

        // Sent back once only: a second miss is answered, with a warning.
        STUB.reset();
        answer(counted);
        answer(counted);
        JsonNode warned = body(post(analyst, "/api/ai/ask", ask(name + " per course")), 200);
        assertThat(warned.get("warnings").toString()).contains("This answer does not compute \\\"" + name);
        assertThat(sentMessages()).hasSize(2);
    }

    @Test
    void anAmbiguousJoinIsAQuestionBack() {
        long flight = tableId("graphask", "flight");
        long airport = tableId("graphask", "airport");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(proposal("""
                {"alias": "f", "tableId": %d}, {"alias": "a", "tableId": %d}""".formatted(flight, airport),
                field("airport", "a", "code", "DIMENSION", "NONE") + ", "
                        + field("seats", "f", "seats", "MEASURE", "SUM"),
                """
                {"dimensions": [{"field": "airport"}], "measures": [{"field": "seats", "aggregation": "SUM"}]}"""));

        JsonNode draft = body(post(analyst, "/api/ai/ask", Map.of("workspaceId", workspace,
                "question", "Seats per airport flight", "run", true)), 200);
        JsonNode clarification = draft.get("clarification");
        assertThat(clarification.get("question").asString()).contains("more than one way")
                .contains("graphask.flight").contains("graphask.airport");
        assertThat(clarification.get("options")).hasSize(2);
        assertThat(clarification.get("options").toString()).contains("origin_id").contains("destination_id");
        assertThat(draft.get("explanation").asString()).isEqualTo(clarification.get("question").asString());
        assertThat(draft.get("query").isNull()).isTrue();
        assertThat(draft.get("proposedDataset").isNull()).isTrue();
        assertThat(draft.get("warnings").toString()).doesNotContain("only proposed");
    }

    @Test
    void tablesWithoutAVerifiedPathAreAnErrorWhenUsedAndLeftOutOtherwise() {
        long student = tableId("graphask", "student");
        long weather = tableId("graphask", "weather");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String tables = """
                {"alias": "s", "tableId": %d}, {"alias": "w", "tableId": %d}""".formatted(student, weather);
        String unused = proposal(tables, field("name", "s", "full_name", "DIMENSION", "NONE"),
                "{\"dimensions\": [{\"field\": \"name\"}]}");
        answer(unused);
        JsonNode draft = body(post(analyst, "/api/ai/ask", ask("student weather")), 200);
        assertThat(draft.get("proposedDataset").get("tables")).hasSize(1);
        assertThat(draft.get("warnings").toString()).contains("graphask.weather was left out")
                .contains("no verified relationship");

        STUB.reset();
        String used = proposal(tables, field("name", "s", "full_name", "DIMENSION", "NONE") + ", "
                + field("reading", "w", "reading", "MEASURE", "AVG"), """
                {"dimensions": [{"field": "name"}], "measures": [{"field": "reading", "aggregation": "AVG"}]}""");
        answer(used);
        answer(used);
        answer(used);
        assertThat(detail(post(analyst, "/api/ai/ask", ask("student weather")), 422))
                .contains("No verified relationship links graphask.weather to graphask.student");
    }

    @Test
    void aLargePoolIsNarrowedByTheModelFirst() {
        long three = tableId("graphask", "zebra_stat_3");
        long five = tableId("graphask", "zebra_stat_5");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("{\"tableIds\": [%d, %d, 999999, %d]}".formatted(three, five, three));
        answer(proposal("{\"alias\": \"z\", \"tableId\": %d}".formatted(three),
                field("amount", "z", "amount", "MEASURE", "SUM"),
                "{\"measures\": [{\"field\": \"amount\", \"aggregation\": \"SUM\"}]}"));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask("zebra stat amount")), 200);
        assertThat(draft.get("proposedDataset").get("tables").get(0).get("tableId").asLong()).isEqualTo(three);
        List<List<String>> sent = sentMessages();
        assertThat(sent).hasSize(2);
        String list = sent.get(0).get(1);
        assertThat(list).contains("<data name=\"table_list\">").contains("graphask.zebra_stat_10")
                .doesNotContain("\"columns\"");
        String detail = sent.get(1).get(1);
        assertThat(detail).contains("<data name=\"candidate_tables\">").contains("zebra_stat_3")
                .contains("zebra_stat_5").doesNotContain("zebra_stat_7").contains("\"columns\"");
    }

    @Test
    void anUnreadablePickFallsBackToTheBestMatchesAndTheirForeignKeys() {
        long one = tableId("graphask", "zebra_stat_1");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("I would use the zebra tables.");
        answer(proposal("{\"alias\": \"z\", \"tableId\": %d}".formatted(one),
                field("amount", "z", "amount", "MEASURE", "SUM"),
                "{\"measures\": [{\"field\": \"amount\", \"aggregation\": \"SUM\"}]}"));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask("zebra stat amount")), 200);
        assertThat(draft.get("warnings").toString()).contains("could not be read");
        List<List<String>> sent = sentMessages();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1).getFirst()).contains("foreign key");
    }
}
