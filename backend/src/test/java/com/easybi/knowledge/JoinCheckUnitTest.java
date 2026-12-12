package com.easybi.knowledge;

import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.knowledge.JoinCheckService.Col;
import com.easybi.knowledge.JoinCheckService.Pair;
import com.easybi.knowledge.ValueOverlap.Overlap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JoinCheckUnitTest {

    private static Col col(long table, String tableName, String name, String type, String role, Long distinct,
                           String min, String max, boolean key) {
        return new Col(table, "c." + tableName, "s", tableName, name, type, role, distinct, distinct, min, max, false,
                key);
    }

    @Test
    void onlyTypesThatCompareWithoutACastAreChecked() {
        assertThat(ValueOverlap.comparable("integer", "bigint")).isTrue();
        assertThat(ValueOverlap.comparable("numeric(12,2)", "integer")).isTrue();
        assertThat(ValueOverlap.comparable("character varying(64)", "text")).isTrue();
        assertThat(ValueOverlap.comparable("nvarchar(50)", "varchar(50)")).isTrue();
        assertThat(ValueOverlap.comparable("uuid", "uuid")).isTrue();
        assertThat(ValueOverlap.comparable("uuid", "text")).isFalse();
        assertThat(ValueOverlap.comparable("integer", "text")).isFalse();
        assertThat(ValueOverlap.comparable("boolean", "boolean")).isFalse();
        assertThat(ValueOverlap.comparable(null, "text")).isFalse();
        assertThat(ValueOverlap.base(" VARCHAR(20) ")).isEqualTo("varchar");
    }

    @Test
    void theShareOfValuesFoundMovesTheConfidence() {
        assertThat(ValueOverlap.adjust(0.5, new Overlap(100, 100))).isEqualTo(0.95);
        assertThat(ValueOverlap.adjust(0.5, new Overlap(100, 92))).isEqualTo(0.85);
        assertThat(ValueOverlap.adjust(0.9, new Overlap(100, 92))).isEqualTo(0.9);
        assertThat(ValueOverlap.adjust(0.7, new Overlap(100, 70))).isEqualTo(0.7);
        assertThat(ValueOverlap.adjust(0.7, new Overlap(100, 10))).isEqualTo(0.2);
        assertThat(ValueOverlap.adjust(0.7, new Overlap(3, 0))).as("too few values").isEqualTo(0.7);
        assertThat(ValueOverlap.adjust(0.7, null)).isEqualTo(0.7);
        assertThat(new Overlap(0, 0).ratio()).isZero();
        assertThat(new Overlap(4, 4).telling()).isFalse();
    }

    @Test
    void theCheckReadsABoundedSampleOnEveryEngine() {
        String pg = ValueOverlap.sql(PostgresDialect.INSTANCE, "s", "orders", "cust", "s", "customer", "id");
        assertThat(pg).contains("limit :scanRows").contains("group by v limit :sampleValues")
                .contains("exists (select 1 from \"s\".\"customer\" t where t.\"id\" = s.v)");
        String ms = ValueOverlap.sql(SqlServerDialect.INSTANCE, "s", "orders", "cust", "s", "customer", "id");
        assertThat(ms).contains("select top (:scanRows) [cust] as v").contains("select top (:sampleValues) v from");
    }

    @Test
    void idLikeColumnsArePairedWithKeysThatCanHoldTheirValues() {
        Col customerId = col(1, "customer", "id", "integer", null, 50L, "1", "50", true);
        Col accountCode = col(2, "account", "code", "text", null, 20L, "AC-001", "AC-020", true);
        Col acctNo = col(3, "invoice", "acct_no", "text", null, 12L, "AC-001", "AC-012", false);
        Col custRef = col(3, "invoice", "cust_ref", "integer", "REFERENCE", 10L, "1", "40", false);
        Col outside = col(3, "invoice", "big_id", "integer", null, 10L, "900", "990", false);
        Col amount = col(3, "invoice", "amount", "integer", "MEASURE", 30L, "1", "9", false);
        Col few = col(3, "invoice", "type_id", "integer", null, 2L, "1", "2", false);
        Col linked = col(3, "invoice", "customer_id", "integer", null, 10L, "1", "10", false);
        Col bareNumber = col(3, "invoice", "batch_no", "integer", null, 10L, "1", "10", false);
        List<Col> all = List.of(customerId, accountCode, acctNo, custRef, outside, amount, few, linked, bareNumber);

        List<Pair> pairs = JoinCheckService.pairs(all, Set.of("3.customer_id"),
                Set.of(JoinCheckService.signature(acctNo, customerId)));
        assertThat(pairs).extracting(p -> p.from().name() + ">" + p.to().table())
                .containsExactly("cust_ref>customer", "acct_no>account");
        assertThat(pairs.getFirst().rank()).as("an AI reference").isEqualTo(3);
        assertThat(JoinCheckService.rank(col(3, "x", "customer_no", "integer", null, 9L, null, null, false),
                customerId)).as("the name holds the table").isEqualTo(2);

        assertThat(JoinCheckService.referenceLike(custRef)).isTrue();
        assertThat(JoinCheckService.referenceLike(amount)).isFalse();
        assertThat(JoinCheckService.referenceLike(few)).isFalse();
        assertThat(JoinCheckService.referenceLike(customerId)).as("keys are targets").isFalse();
        assertThat(JoinCheckService.referenceLike(col(3, "invoice", "note", "text", null, 9L, "a", "b", false)))
                .isFalse();
        assertThat(JoinCheckService.fits(outside, customerId)).isFalse();
        assertThat(JoinCheckService.fits(col(3, "x", "a_id", "integer", null, 80L, "1", "2", false), customerId))
                .as("more distinct values than the key").isFalse();
        assertThat(JoinCheckService.fits(col(3, "x", "a_id", "integer", null, 8L, "x", "y", false), customerId))
                .as("unreadable numbers do not rule it out").isTrue();
        assertThat(JoinCheckService.fits(col(3, "x", "a_id", "text", null, 8L, null, null, false), accountCode))
                .isTrue();
        assertThat(JoinCheckService.fits(col(3, "x", "a_id", "text", null, 8L, "AA", "AC-002", false), accountCode))
                .isFalse();
    }

    @Test
    void textKeysAndAiReferencesAreStrongerEvidence() {
        Col key = col(1, "account", "code", "text", null, 20L, null, null, true);
        Pair text = new Pair(col(2, "invoice", "acct_no", "text", "REFERENCE", 10L, null, null, false), key, 0);
        Pair number = new Pair(col(2, "invoice", "n_id", "integer", null, 10L, null, null, false), key, 0);
        assertThat(JoinCheckService.confidence(text, new Overlap(10, 10), 0)).isEqualTo(0.85);
        assertThat(JoinCheckService.confidence(number, new Overlap(10, 9), 0)).isEqualTo(0.55);
        assertThat(JoinCheckService.confidence(number, new Overlap(10, 10), 1)).isEqualTo(0.45);
        assertThat(JoinCheckService.cut("x".repeat(1200))).hasSize(1000);
        assertThat(JoinCheckService.cut(null)).isNull();
    }
}
