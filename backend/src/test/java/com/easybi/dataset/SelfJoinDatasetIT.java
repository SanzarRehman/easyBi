package com.easybi.dataset;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.graph.GraphTestSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A dataset can join a table to itself under two aliases (employee e, its manager m). */
class SelfJoinDatasetIT extends GraphTestSupport {

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("graphself");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema graphself;
                create table graphself.employee (id int primary key, name text not null,
                    manager_id int references graphself.employee (id));
                insert into graphself.employee values (1, 'Ada', null), (2, 'Ben', 1), (3, 'Cy', 1), (4, 'Dee', 2);
                """;
    }

    private Map<String, Object> dataset(List<Map<String, Object>> joinColumns) {
        long employee = tableId("graphself", "employee");
        Map<String, Object> manager = joinColumns == null
                ? Map.of("alias", "m", "tableId", employee, "parentAlias", "e", "joinType", "LEFT")
                : Map.of("alias", "m", "tableId", employee, "parentAlias", "e", "joinType", "LEFT",
                        "joinColumns", joinColumns);
        return Map.of("workspaceId", workspace, "name", unique("Org chart"), "tables", List.of(
                        Map.of("alias", "e", "tableId", employee), manager),
                "fields", List.of(
                        Map.of("name", "employee", "tableAlias", "e", "column", "name"),
                        Map.of("name", "employee_id", "tableAlias", "e", "column", "id", "role", "DIMENSION"),
                        Map.of("name", "manager", "tableAlias", "m", "column", "name")));
    }

    @Test
    void aTableJoinsToItselfUnderTwoAliases() {
        long id = createDataset(admin, dataset(List.of(Map.of("parentColumn", "manager_id", "childColumn", "id"))));
        JsonNode detail = body(get(admin, "/api/datasets/" + id), 200);
        JsonNode manager = detail.get("tables").get(1);
        assertThat(manager.get("alias").asString()).isEqualTo("m");
        assertThat(manager.get("relationship").asString()).isEqualTo("FOREIGN_KEY");
        assertThat(manager.get("cardinality").asString()).isEqualTo("MANY_TO_ONE");

        JsonNode result = query(admin, Map.of("datasetId", id, "dimensions", List.of(Map.of("field", "employee"),
                Map.of("field", "manager")), "sort", List.of(Map.of("field", "employee"))));
        assertThat(rows(result)).containsExactly(java.util.Arrays.asList("Ada", null), List.of("Ben", "Ada"),
                List.of("Cy", "Ada"), List.of("Dee", "Ben"));

        // The foreign key backs the join, so the dataset publishes without acknowledging anything.
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(204);
    }

    @Test
    void withoutJoinColumnsTheTwoDirectionsAreAmbiguous() {
        String problem = detail(post(admin, "/api/datasets", dataset(null)), 400);
        assertThat(problem).contains("more than one");
    }
}
