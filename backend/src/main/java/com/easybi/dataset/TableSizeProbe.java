package com.easybi.dataset;

import com.easybi.common.ApiException;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.dataset.CatalogLookup.TableInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Counts the rows of a source table, but never more than a cap: {@code select count(*) from (select 1 from t limit
 * cap + 1)}, read-only on the source's own pool. Used when the catalog has no row estimate for a table that is to be
 * CROSS joined.
 */
@Component
public class TableSizeProbe {

    private static final Logger log = LoggerFactory.getLogger(TableSizeProbe.class);

    private final SourceRegistry sources;
    private final JdbcClient platform;

    public TableSizeProbe(SourceRegistry sources, JdbcClient platform) {
        this.sources = sources;
        this.platform = platform;
    }

    /** The table's row count when it is at most {@code cap}, otherwise {@code cap + 1}. */
    public long rowsUpTo(TableInfo table, long cap) {
        SourceHandle source = sources.forKey(table.sourceId());
        SqlDialect dialect = source.dialect();
        String relation;
        if ("VIRTUAL".equals(table.objectType())) {
            String sql = platform.sql("select run_sql from bi_virtual_table where catalog_table_id = ?")
                    .param(table.id()).query(String.class).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "The custom SQL table "
                            + table.schema() + "." + table.name() + " no longer exists"));
            sources.requireCustomSqlAllowed(table.sourceId());
            relation = "(\n" + sql + "\n) as " + dialect.quote("v");
        } else {
            relation = dialect.table(table.schema(), table.name());
        }
        String capped = dialect.limit("select 1 as " + dialect.quote("x") + " from " + relation, "cap");
        try {
            return source.jdbc().sql("select count(*) from (" + capped + ") as " + dialect.quote("c"))
                    .param("cap", cap + 1).query(Long.class).single();
        } catch (DataAccessException e) {
            log.warn("Could not count the rows of table {}: {}", table.id(), e.getMostSpecificCause().getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Could not check the size of " + table.schema()
                    + "." + table.name() + " for its CROSS join; try again shortly");
        }
    }
}
