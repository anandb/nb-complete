package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class UsageHtmlRendererTest {

    @Test
    void toolPercentRoundsAndFloorsAtOne() {
        assertEquals(79, UsageHtmlRenderer.toolPercent(120, 151));
        assertEquals(20, UsageHtmlRenderer.toolPercent(30, 151));
        assertEquals(1, UsageHtmlRenderer.toolPercent(1, 151));
        assertEquals(100, UsageHtmlRenderer.toolPercent(5, 5));
        assertEquals(1, UsageHtmlRenderer.toolPercent(0, 0));
    }

    @Test
    void tableEscapesCellsAndAlternatesRows() {
        StringBuilder sb = new StringBuilder();
        UsageHtmlRenderer.appendTable(sb, "Cost <all>", "#111111", "#eeeeee",
                new String[][]{{"A & B", "1"}, {"Mid", "2"}, {"Total", "$2", "total"}});

        String html = sb.toString();
        assertTrue(html.contains("Cost &lt;all>"), html);
        assertTrue(html.contains("A &amp; B"), html);
        assertTrue(html.contains("<tr style='background-color: #eeeeee;'>"), html);
        assertTrue(html.contains("<tr style='font-weight:bold;'>"), html);
    }

    @Test
    void separatorBarNoteAndToolRowCarryThemeColors() {
        StringBuilder sb = new StringBuilder();
        UsageHtmlRenderer.appendSectionSeparator(sb, "#2A7D7D");
        UsageHtmlRenderer.appendPercentBar(sb, 80, "#2A7D7D");
        UsageHtmlRenderer.appendNote(sb, "Will compact");
        UsageHtmlRenderer.appendToolRow(sb, 1, "read_file", 79, "120 (79%)",
                "read_file — 120 (79%) · 3 failed", "#2A7D7D", "#eeeeee");

        String html = sb.toString();
        assertTrue(html.contains("font-size:5px;line-height:5px;background:#2A7D7D"), html);
        assertTrue(html.contains("width:80%;"), html);
        assertTrue(html.contains("Will compact"), html);
        assertTrue(html.contains("title='read_file — 120 (79%) · 3 failed'"), html);
        assertTrue(html.contains("width:79%;"), html);
    }

    @Test
    void toolRowEscapesQuotesInsideTooltipAttribute() {
        StringBuilder sb = new StringBuilder();
        UsageHtmlRenderer.appendToolRow(sb, 0, "weird'tool", 10, "1 (10%)",
                "it's a \"quoted\" tooltip", "#2A7D7D", "#eeeeee");

        String html = sb.toString();
        assertTrue(html.contains("title='it&#39;s a &quot;quoted&quot; tooltip'"), html);
    }
}
