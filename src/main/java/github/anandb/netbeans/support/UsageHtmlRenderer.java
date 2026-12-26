package github.anandb.netbeans.support;

/**
 * Pure HTML body builders for the token-usage summary dialog. Takes resolved
 * labels, preformatted figures, and themed hex colors — no Swing, bundle keys,
 * or model types — so the markup can be built and tested independently.
 */
public final class UsageHtmlRenderer {

    private UsageHtmlRenderer() {
    }

    /** Bold rule separating summary blocks. A div's CSS height is ignored by Swing's HTML kit. */
    public static void appendSectionSeparator(StringBuilder sb, String color) {
        sb.append("<div style='font-size:5px;line-height:5px;background:").append(color)
          .append(";margin:6px 0;'>&nbsp;</div>");
    }

    /** One explanatory line under the context block. */
    public static void appendNote(StringBuilder sb, String message) {
        sb.append("<div style='margin:4px 0;'>")
          .append(XmlUtils.escapeHtml(message))
          .append("</div>");
    }

    /** Colored bar showing a share of the context window. */
    public static void appendPercentBar(StringBuilder sb, int percent, String barColor) {
        sb.append("<table><tr><td style='border:0;padding:2px 1px;width:")
          .append(percent).append("%;'>")
          .append("<div style='height:10px;background:").append(barColor).append(";'></div>")
          .append("</td><td style='border:0;padding:2px 1px;'></td></tr></table>");
    }

    /** Two-column metric table titled verbatim; row labels are already resolved. */
    public static void appendTable(StringBuilder sb, String title, String headerBg,
                                   String altBg, String[][] rows) {
        sb.append("<table><tr><th colspan='2'>")
          .append(XmlUtils.escapeHtml(title))
          .append("</th></tr>");
        int rowIndex = 0;
        for (String[] row : rows) {
            boolean isTotal = row.length > 2 && "total".equals(row[2]);
            boolean isAltRow = rowIndex % 2 == 1;
            String style;
            if (isTotal && isAltRow) {
                style = "font-weight:bold;background-color: " + altBg + ";";
            } else if (isTotal) {
                style = "font-weight:bold;";
            } else if (isAltRow) {
                style = "background-color: " + altBg + ";";
            } else {
                style = "";
            }
            String trAttr = style.isEmpty() ? "" : " style='" + style + "'";
            sb.append("<tr").append(trAttr).append(">")
              .append("<td style='white-space:nowrap;'>")
              .append(XmlUtils.escapeHtml(row[0])).append("</td>")
              .append("<td style='text-align:right;'>").append(XmlUtils.escapeHtml(row[1])).append("</td>")
              .append("</tr>");
            rowIndex++;
        }
        sb.append("</table>");
    }

    /** Share of the window's calls this tool accounts for, rounded to whole percent, 1% floor. */
    public static int toolPercent(long calls, long total) {
        if (calls <= 0 || total <= 0) {
            return 1;
        }
        return Math.max(1, (int) Math.round(100.0 * calls / total));
    }

    /** One row in the context-segments table (label, formatted tokens+share). */
    public static void appendSegmentRow(StringBuilder sb, int rowIndex, String label,
                                        String formattedTokens, String altBg) {
        sb.append("<tr").append(rowStyle(rowIndex, altBg)).append(">")
          .append("<td style='white-space:nowrap;'>").append(XmlUtils.escapeHtml(label)).append("</td>")
          .append("<td style='text-align:right;white-space:nowrap;'>")
          .append(XmlUtils.escapeHtml(formattedTokens))
          .append("</td></tr>");
    }

    /** One row in the tool histogram: name, bar share, formatted count, and optional tooltip. */
    public static void appendToolRow(StringBuilder sb, int rowIndex, String toolName, int percent,
                                     String formattedLabel, String tooltip, String barColor,
                                     String altBg) {
        String title = tooltip == null ? "" : " title='" + XmlUtils.escapeHtmlAttribute(tooltip) + "'";
        sb.append("<tr").append(rowStyle(rowIndex, altBg)).append(">")
          .append("<td").append(title).append(" style='white-space:nowrap;'>")
          .append(XmlUtils.escapeHtml(toolName)).append("</td>")
          .append("<td").append(title).append(" style='width:100%;'>")
          .append("<table style='margin:0;border:0;width:100%;'><tr>")
          .append("<td style='border:0;padding:1px;width:").append(percent).append("%;'>")
          .append("<div style='height:10px;background:").append(barColor).append(";'></div>")
          .append("</td><td style='border:0;padding:1px;'></td>")
          .append("</tr></table>")
          .append("</td>")
          .append("<td style='text-align:right;white-space:nowrap;'>")
          .append(XmlUtils.escapeHtml(formattedLabel))
          .append("</td></tr>");
    }

    /** Inline style for alternating table rows (Swing's HTML kit lacks nth-child). */
    private static String rowStyle(int rowIndex, String altBg) {
        return rowIndex % 2 == 1 ? " style='background-color: " + altBg + ";'" : "";
    }
}
