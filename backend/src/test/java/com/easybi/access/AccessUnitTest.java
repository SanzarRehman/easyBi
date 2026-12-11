package com.easybi.access;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.access.SecuredQueryBuilder.SecuredQuery;
import com.easybi.identity.oidc.ClaimPaths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessUnitTest {

    private static TableAccessPlan plan(List<RowFilter> filters, boolean noRows, PlannedColumn... columns) {
        return new TableAccessPlan(1, "sales", "account", List.of(columns), List.of("balance"), filters, noRows,
                null);
    }

    @Test
    void rowFiltersBecomeBoundParametersNeverSqlText() {
        TableAccessPlan plan = plan(List.of(new RowFilter("region", "region", List.of("NORTH', 'SOUTH")),
                        new RowFilter("branch_id", "branch", List.of("1", "2"))), false,
                new PlannedColumn("id", "integer", null));

        SecuredQuery query = SecuredQueryBuilder.selectRows(plan, 50);

        assertThat(query.sql()).isEqualTo("select \"id\" as \"id\" from \"sales\".\"account\""
                + " where (\"region\" in (:rls0) and \"branch_id\" in (:rls1)) limit :limit");
        assertThat(query.sql()).doesNotContain("NORTH");
        assertThat(query.params()).containsEntry("rls0", List.of("NORTH', 'SOUTH"))
                .containsEntry("rls1", List.of("1", "2")).containsEntry("limit", 50);
    }

    @Test
    void noRowsPlanSelectsNothingAndUnrestrictedPlanEverything() {
        assertThat(SecuredQueryBuilder.whereClause(plan(List.of(), true), new HashMap<>())).isEqualTo("false");
        assertThat(SecuredQueryBuilder.whereClause(plan(List.of(), false), new HashMap<>())).isEqualTo("true");
    }

    @Test
    void whereClauseParameterNamesDoNotCollideWithExistingOnes() {
        Map<String, Object> params = new HashMap<>(Map.of("a", 1, "b", 2));
        String where = SecuredQueryBuilder.whereClause(
                plan(List.of(new RowFilter("region", "region", List.of("N"))), false), params);
        assertThat(where).contains(":rls2");
        assertThat(params).containsKeys("a", "b", "rls2");
    }

    @Test
    void identifiersAreQuotedSoTheyCannotBreakOut() {
        assertThat(SecuredQueryBuilder.quote("Employee")).isEqualTo("\"Employee\"");
        assertThat(SecuredQueryBuilder.quote("x\"; drop table t; --")).isEqualTo("\"x\"\"; drop table t; --\"");
        assertThatThrownBy(() -> SecuredQueryBuilder.quote("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SecuredQueryBuilder.quote("a\0b")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void maskExpressions() {
        assertThat(SecuredQueryBuilder.expression(new PlannedColumn("n", "text", ColumnAction.MASK_FULL)))
                .contains("'••••'").contains("is null then null");
        assertThat(SecuredQueryBuilder.expression(new PlannedColumn("n", "text", ColumnAction.MASK_LAST4)))
                .contains("right(\"n\"::text, 4)");
        assertThatThrownBy(() -> SecuredQueryBuilder.expression(new PlannedColumn("n", "text", ColumnAction.HIDE)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(SecuredQueryBuilder.selectRows(plan(List.of(), false), 1).sql())
                .as("every column hidden").contains("null as \"(no visible columns)\"");
    }

    @Test
    void claimPathsReadNestedListsAndDottedKeys() {
        Map<String, Object> claims = Map.of(
                "branch", List.of("B001", "B002"),
                "region", "NORTH",
                "realm_access", Map.of("roles", List.of("ANALYST")),
                "resource_access", Map.of("easybi-web", Map.of("roles", List.of("VIEWER"))),
                "https://example.com/dept", "Finance");

        assertThat(ClaimPaths.values(claims, "branch")).containsExactly("B001", "B002");
        assertThat(ClaimPaths.values(claims, "region")).containsExactly("NORTH");
        assertThat(ClaimPaths.values(claims, "realm_access.roles")).containsExactly("ANALYST");
        assertThat(ClaimPaths.values(claims, "resource_access.easybi-web.roles")).containsExactly("VIEWER");
        assertThat(ClaimPaths.values(claims, "https://example.com/dept")).containsExactly("Finance");
        assertThat(ClaimPaths.values(claims, "missing.path")).isEmpty();
        assertThat(ClaimPaths.values(claims, "realm_access")).as("objects are not values").isEmpty();
        assertThat(ClaimPaths.values(null, "x")).isEmpty();
    }

    @Test
    void claimValuesKeepOnlyPrefixedValuesAndStripThePrefix() {
        Map<String, Object> claims = Map.of("groups", List.of("/regions/NORTH", "/regions/SOUTH", "/admins", "/regions/"));
        assertThat(AccessAttributeService.claimValues(claims, "groups", "/regions/")).containsExactly("NORTH", "SOUTH");
        assertThat(AccessAttributeService.claimValues(claims, "groups", null)).hasSize(4);
    }
}
