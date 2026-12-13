package com.easybi.subscription;

import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.export.Snapshot;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VisualType;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;

/**
 * The email of a {@link Snapshot}: an HTML body (inline styles, as email clients need) and a plain-text version.
 * KPI visuals show their values; other visuals a small table of their first {@link #MAX_ROWS} rows. Every value is
 * escaped. The snapshot is one recipient's own, so the email holds only what they may see.
 */
public final class SnapshotEmail {

    static final int MAX_ROWS = 20;
    private static final String VIOLET = "#6d28d9";

    public record Rendered(String subject, String html, String text) {
    }

    private SnapshotEmail() {
    }

    /**
     * @param link   the item in the app, or null when the public address is unknown
     * @param asOf   when the data was read, already formatted
     * @param footer why the recipient gets this email
     */
    public static Rendered render(Snapshot s, String subject, String link, String asOf, String footer) {
        StringBuilder html = new StringBuilder();
        StringBuilder text = new StringBuilder();
        html.append("<!DOCTYPE html><html><body style=\"margin:0;padding:0;background:#f6f5fb;"
                + "font-family:Segoe UI,Helvetica,Arial,sans-serif;color:#1f1d2b\">")
                .append("<div style=\"max-width:760px;margin:0 auto;padding:24px\">")
                .append("<div style=\"background:").append(VIOLET).append(";color:#fff;padding:12px 16px;"
                        + "border-radius:8px 8px 0 0;font-weight:600\">EasyBI</div>")
                .append("<div style=\"background:#fff;padding:20px 16px;border-radius:0 0 8px 8px\">")
                .append("<h1 style=\"font-size:20px;margin:0 0 4px\">").append(esc(s.name())).append("</h1>")
                .append("<p style=\"margin:0 0 12px;color:#6b6880;font-size:13px\">")
                .append(s.kind() == Snapshot.Kind.DASHBOARD ? "Dashboard" : "Report").append(" · data as of ")
                .append(esc(asOf)).append("</p>");
        text.append(s.name()).append('\n').append(s.kind() == Snapshot.Kind.DASHBOARD ? "Dashboard" : "Report")
                .append(", data as of ").append(asOf).append("\n\n");
        if (!s.filters().isEmpty()) {
            html.append("<p style=\"margin:0 0 16px;font-size:13px;color:#4b4860\"><b>Filters:</b> ")
                    .append(esc(String.join(" · ", s.filters()))).append("</p>");
            text.append("Filters: ").append(String.join("; ", s.filters())).append("\n\n");
        }
        for (Snapshot.Tile tile : s.tiles()) {
            tile(tile, html, text);
        }
        if (link != null) {
            html.append("<p style=\"margin:24px 0 0\"><a href=\"").append(esc(link)).append("\" style=\"background:")
                    .append(VIOLET).append(";color:#fff;text-decoration:none;padding:10px 16px;border-radius:6px;"
                            + "display:inline-block\">Open in EasyBI</a></p>");
            text.append("Open in EasyBI: ").append(link).append('\n');
        }
        html.append("</div><p style=\"font-size:12px;color:#6b6880;margin:12px 4px\">").append(esc(footer))
                .append("</p></div></body></html>");
        text.append('\n').append(footer).append('\n');
        return new Rendered(subject, html.toString(), text.toString());
    }

    private static void tile(Snapshot.Tile tile, StringBuilder html, StringBuilder text) {
        html.append("<h2 style=\"font-size:15px;margin:20px 0 8px\">").append(esc(tile.title())).append("</h2>");
        text.append("== ").append(tile.title()).append(" ==\n");
        if (tile.text()) {
            for (String para : tile.markdown().split("\\n\\s*\\n")) {
                String plain = para.replaceAll("[#*_`>]", "").strip();
                if (!plain.isEmpty()) {
                    html.append("<p style=\"margin:0 0 8px;font-size:14px\">").append(esc(plain)).append("</p>");
                    text.append(plain).append('\n');
                }
            }
            text.append('\n');
            return;
        }
        QueryResult r = tile.result();
        if (r == null) {
            String reason = tile.error() == null ? "No data." : tile.error();
            html.append("<p style=\"margin:0;color:#6b6880;font-style:italic;font-size:13px\">Not available: ")
                    .append(esc(reason)).append("</p>");
            text.append("Not available: ").append(reason).append("\n\n");
            return;
        }
        if (r.rows().isEmpty()) {
            html.append("<p style=\"margin:0;color:#6b6880;font-size:13px\">No data.</p>");
            text.append("No data.\n\n");
            return;
        }
        if (kpi(tile, r)) {
            List<Object> row = r.rows().getFirst();
            html.append("<table role=\"presentation\" style=\"border-collapse:collapse\"><tr>");
            for (int i = 0; i < r.columns().size(); i++) {
                ResultColumn c = r.columns().get(i);
                html.append("<td style=\"padding:4px 24px 4px 0;vertical-align:top\"><div style=\"font-size:12px;"
                        + "color:#6b6880\">").append(esc(label(c))).append("</div><div style=\"font-size:24px;"
                        + "font-weight:600;color:").append(VIOLET).append("\">").append(esc(value(c, row.get(i))))
                        .append("</div></td>");
                text.append(label(c)).append(": ").append(value(c, row.get(i))).append('\n');
            }
            html.append("</tr></table>");
            text.append('\n');
            return;
        }
        html.append("<table style=\"border-collapse:collapse;font-size:13px;width:100%\"><tr>");
        for (ResultColumn c : r.columns()) {
            html.append("<th style=\"text-align:").append(numeric(c) ? "right" : "left")
                    .append(";padding:6px 8px;background:#efeafc;border-bottom:1px solid #ddd6f3\">")
                    .append(esc(label(c))).append("</th>");
        }
        html.append("</tr>");
        text.append(String.join(" | ", r.columns().stream().map(SnapshotEmail::label).toList())).append('\n');
        int shown = Math.min(MAX_ROWS, r.rows().size());
        for (int n = 0; n < shown; n++) {
            List<Object> row = r.rows().get(n);
            html.append("<tr>");
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < r.columns().size(); i++) {
                ResultColumn c = r.columns().get(i);
                String v = value(c, i < row.size() ? row.get(i) : null);
                html.append("<td style=\"padding:5px 8px;border-bottom:1px solid #f0eef6;text-align:")
                        .append(numeric(c) ? "right" : "left").append("\">").append(esc(v)).append("</td>");
                line.append(i == 0 ? "" : " | ").append(v);
            }
            html.append("</tr>");
            text.append(line).append('\n');
        }
        html.append("</table>");
        if (r.rows().size() > MAX_ROWS || r.truncated()) {
            html.append("<p style=\"margin:4px 0 0;font-size:12px;color:#6b6880\">Showing the first ").append(shown)
                    .append(" rows. Open it in EasyBI for all of them.</p>");
            text.append("(first ").append(shown).append(" rows)\n");
        }
        text.append('\n');
    }

    /** KPI visuals, and any one-row result of measures only. */
    static boolean kpi(Snapshot.Tile tile, QueryResult r) {
        boolean kpiVisual = tile.visual() != null && tile.visual().type() == VisualType.KPI;
        boolean measuresOnly = r.columns().stream().allMatch(c -> c.role() == FieldRole.MEASURE);
        return r.rows().size() == 1 && (kpiVisual || measuresOnly);
    }

    private static boolean numeric(ResultColumn c) {
        return !c.masked() && c.dataType() == com.easybi.dataset.DatasetModel.DataKind.NUMBER;
    }

    private static String label(ResultColumn c) {
        return c.label() == null || c.label().isBlank() ? c.name() : c.label();
    }

    static String value(ResultColumn c, Object v) {
        if (v == null) {
            return "—";
        }
        if (!c.masked() && v instanceof Number n) {
            BigDecimal d = n instanceof BigDecimal b ? b : new BigDecimal(n.toString());
            DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.ROOT));
            return format.format(d);
        }
        if (v instanceof Boolean b) {
            return b ? "Yes" : "No";
        }
        String s = String.valueOf(v);
        if (!c.masked() && c.dataType() != null && c.dataType().temporal() && s.endsWith(" 00:00:00")) {
            s = s.substring(0, s.length() - 9);
        }
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    /** HTML escaping of text and attribute values. */
    static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(ch);
            }
        }
        return out.toString();
    }
}
