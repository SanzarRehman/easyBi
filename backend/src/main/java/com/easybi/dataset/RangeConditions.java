package com.easybi.dataset;

import com.easybi.common.ApiException;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.dataset.DatasetModel.RangeOperator;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;

/** Checks and describes the range (non-equality) conditions of a join. Columns only, never expressions. */
public final class RangeConditions {

    static final int MAX_CONDITIONS = 5;

    private RangeConditions() {
    }

    /** Checks the conditions against both tables' catalog columns; every compared pair must be ordered alike. */
    static List<RangeCondition> check(String alias, TableInfo parent, TableInfo child, List<RangeCondition> ranges) {
        if (ranges.size() > MAX_CONDITIONS) {
            throw bad("The join of '" + alias + "' can have at most " + MAX_CONDITIONS + " range conditions");
        }
        List<RangeCondition> checked = new ArrayList<>();
        for (RangeCondition r : ranges) {
            if (r == null || r.parentColumn() == null || r.childColumn() == null || r.operator() == null) {
                throw bad("Every range condition of '" + alias + "' needs a parentColumn, an operator ("
                        + List.of(RangeOperator.values()) + ") and a childColumn");
            }
            ColumnInfo p = column(parent, r.parentColumn());
            comparable(alias, p, column(child, r.childColumn()));
            if (r.operator() == RangeOperator.BETWEEN) {
                if (r.childEndColumn() == null) {
                    throw bad("The BETWEEN condition of '" + alias + "' needs the end column (childEndColumn)");
                }
                comparable(alias, p, column(child, r.childEndColumn()));
            } else if (r.childEndColumn() != null) {
                throw bad("Only BETWEEN takes an end column (childEndColumn); '" + alias + "' uses " + r.operator());
            }
            checked.add(new RangeCondition(r.parentColumn(), r.operator(), r.childColumn(), r.childEndColumn(),
                    r.endInclusive()));
        }
        return checked;
    }

    /** One line per condition, as {@code parent.order_date BETWEEN rate.valid_from AND rate.valid_to (...)}. */
    public static List<String> describe(DatasetTable table) {
        List<String> lines = new ArrayList<>();
        for (RangeCondition r : table.rangeConditions()) {
            String p = table.parentAlias() + "." + r.parentColumn();
            String c = table.alias() + "." + r.childColumn();
            lines.add(switch (r.operator()) {
                case BETWEEN -> p + " BETWEEN " + c + " AND " + table.alias() + "." + r.childEndColumn()
                        + (Boolean.TRUE.equals(r.endInclusive()) ? " (end inclusive" : " (end exclusive")
                        + ", open-ended when empty)";
                case LT -> p + " < " + c;
                case LTE -> p + " <= " + c;
                case GT -> p + " > " + c;
                case GTE -> p + " >= " + c;
            });
        }
        return lines;
    }

    private static ColumnInfo column(TableInfo table, String name) {
        return table.column(name).orElseThrow(() -> bad(table.schema() + "." + table.name() + " has no column '"
                + DatasetResolver.shorten(name) + "'"));
    }

    /** Numbers compare with numbers, dates and timestamps with each other; text and booleans not at all. */
    private static void comparable(String alias, ColumnInfo a, ColumnInfo b) {
        DataKind x = DataKind.of(a.dataType());
        DataKind y = DataKind.of(b.dataType());
        boolean ok = x == DataKind.NUMBER && y == DataKind.NUMBER || x.temporal() && y.temporal();
        if (!ok) {
            throw bad("The range condition of '" + alias + "' compares " + a.name() + " (" + a.dataType() + ") with "
                    + b.name() + " (" + b.dataType() + "): range conditions need two numbers or two dates or "
                    + "timestamps");
        }
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
