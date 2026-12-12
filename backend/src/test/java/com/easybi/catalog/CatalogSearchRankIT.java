package com.easybi.catalog;

import com.easybi.IntegrationTest;
import com.easybi.catalog.CatalogViews.TableHit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Describing a table must not push it below undescribed tables of the same name in table search. */
class CatalogSearchRankIT extends IntegrationTest {

    private static final String TABLE = "rnk_app_appdef";

    @Autowired
    CatalogQueryService catalog;

    @Autowired
    JdbcClient platform;

    @AfterEach
    void cleanUp() {
        platform.sql("delete from bi_table where name = ?").param(TABLE).update();
        platform.sql("delete from bi_schema where canonical_id like 'rank-test/%'").update();
    }

    @Test
    void aDescribedTableRanksWithItsUndescribedCopies() {
        table("rnk_a", "Application definitions: one row per deployed app with its key, name, version and tenant.");
        table("rnk_b", null);
        table("rnk_c", null);

        List<TableHit> hits = catalog.search(TABLE, 20, null).tables().stream()
                .filter(h -> h.name().equals(TABLE)).toList();

        assertThat(hits).extracting(TableHit::schema).containsExactly("rnk_a", "rnk_b", "rnk_c");
        assertThat(hits.get(0).score()).isEqualTo(hits.get(1).score());
    }

    private void table(String schema, String description) {
        long schemaId = platform.sql("""
                        insert into bi_schema (source_id, canonical_id, name) values ('test', ?, ?) returning id""")
                .params("rank-test/" + schema, schema).query(Long.class).single();
        String words = schema.replace('_', ' ') + " " + TABLE + " " + TABLE.replace('_', ' ')
                + (description == null ? "" : " " + description);
        platform.sql("""
                        insert into bi_table (schema_id, canonical_id, name, object_type, fingerprint, ai_description,
                                              ai_status, search_text)
                        values (?, ?, ?, 'TABLE', 'x', ?, ?, ?)""")
                .params(schemaId, "rank-test/" + schema + "/" + TABLE, TABLE, description,
                        description == null ? "NONE" : "SUGGESTED", words)
                .update();
    }
}
