package com.easybi.export;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** Builders of query results and a reader of written workbooks, for export and email tests. */
public final class XlsxTestSupport {

    private XlsxTestSupport() {
    }

    public static ResultColumn dimension(String name, String label, DataKind kind) {
        return new ResultColumn(name, label, FieldRole.DIMENSION, kind, null, false, name, null, null);
    }

    public static ResultColumn masked(String name, String label) {
        return new ResultColumn(name, label, FieldRole.DIMENSION, DataKind.TEXT, null, true, name, null, null);
    }

    public static ResultColumn measure(String name, String label) {
        return new ResultColumn(name, label, FieldRole.MEASURE, DataKind.NUMBER, null, false, name, Aggregation.SUM,
                null);
    }

    public static QueryResult result(List<ResultColumn> columns, List<List<Object>> rows, boolean truncated,
                                     List<String> warnings) {
        return new QueryResult(1L, columns, rows, rows.size(), truncated, warnings,
                new AppliedSecurity(List.of(), List.of(), false, null), null, 3, OffsetDateTime.now());
    }

    public static XSSFWorkbook read(byte[] bytes) {
        try {
            return new XSSFWorkbook(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
