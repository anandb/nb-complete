package github.anandb.netbeans.ui.rendering;

import java.awt.Rectangle;
import java.awt.Shape;
import javax.swing.JTextPane;
import javax.swing.border.EmptyBorder;
import javax.swing.text.View;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import github.anandb.netbeans.ui.EdtTestMethodExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A long unbreakable run must wrap inside the bubble instead of pushing the paragraph or
 * table past the sidebar. Swing has no {@code overflow-wrap}, so the wrapping kit lowers
 * the views' minimum span; these tests pin that behaviour and the preformatted exception.
 */
@ExtendWith(EdtTestMethodExtension.class)
class WrappingHtmlEditorKitTest {

    private static final String LONG_TOKEN =
            "/home/anand/workspace/nb-complete/src/main/java/github/anandb/netbeans/Foo.java";
    private static final String TABLE = "<table width='100%' style='width: 100%;'"
            + " cellspacing='0' cellpadding='8'>"
            + "<tr><th>Option</th><th>Meaning</th></tr>"
            + "<tr><td><code>" + LONG_TOKEN + "</code></td><td>description text here</td></tr>"
            + "</table>";

    @Test
    void htmlBubblesUseTheWrappingKit() {
        FitEditorPane pane = FitEditorPane.createHtmlPane(
                "<html><body>text</body></html>", null, "assistant", false);

        assertInstanceOf(WrappingHtmlEditorKit.class, pane.getEditorKit());
    }

    @Test
    void tableWithLongTokenFitsTheAssignedWidth() {
        JTextPane pane = htmlPane(TABLE);
        int width = 300;

        View table = findTableView(layout(pane, width));
        assertNotNull(table, "the fixture must render a table");
        int tableWidth = tableWidth(table);
        assertTrue(tableWidth <= width,
                "the table must fit the " + width + "px pane, but was " + tableWidth + "px");
    }

    @Test
    void narrowColumnsKeepShortWordsIntactBesideWideProseColumns() {
        String wideTable = "<table width='100%' style='width: 100%;' cellspacing='0' cellpadding='8'>"
                + "<tr><th><b>Harness</b></th><th><b>Version</b></th><th><b>Protocol</b></th>"
                + "<th><b>System Prompt / Instructions</b></th>"
                + "<th><b>sessionCapabilities &amp; Notable _meta</b></th></tr>"
                + "<tr><td><b>agy</b></td><td><code>1.6.4</code></td><td>v1</td>"
                + "<td><code>_meta.antigravity.systemPrompt.append: true</code></td>"
                + "<td><code>resume</code>, <code>close</code>, <code>load</code>, <code>list</code>, "
                + "<code>additionalDirectories</code>, <code>fork</code>; "
                + "<code>_meta.antigravity</code>: <code>tier</code>, <code>autoReview</code>, "
                + "<code>turnUsage</code></td></tr>"
                + "</table>";
        JTextPane pane = htmlPane(wideTable);
        int width = 460;

        View table = findTableView(layout(pane, width));
        assertNotNull(table, "the fixture must render a table");
        assertTrue(tableWidth(table) <= width,
                "the 5-column table must still fit within " + width + "px, got " + tableWidth(table));

        // Short header words ("Harness", "Version", "Protocol") and short cell values ("1.6.4")
        // must each stay on one line instead of breaking mid-word into 2-3 character fragments.
        View headerRow = table.getView(0);
        for (int col = 0; col < 3; col++) {
            View paragraph = headerRow.getView(col).getView(0);
            assertEquals(1, paragraph.getViewCount(),
                    "column " + col + " header should stay on one line, got " + paragraph.getViewCount());
        }
        View versionParagraph = table.getView(1).getView(1).getView(0);
        assertEquals(1, versionParagraph.getViewCount(),
                "version cell '1.6.4' should stay on one line, got " + versionParagraph.getViewCount());
    }

    @Test
    void paragraphBreaksALongToken() {
        String body = "<p>" + "a".repeat(120) + "</p>";

        float narrowHeight = heightAt(body, 200);
        float wideHeight = heightAt(body, 800);
        assertTrue(narrowHeight > wideHeight,
                "a long token must wrap in a narrow bubble: " + narrowHeight + " vs " + wideHeight);
    }

    @Test
    void preformattedLinesKeepTheirWidth() {
        String body = "<pre>" + "a".repeat(120) + "</pre>";

        assertEquals(heightAt(body, 200), heightAt(body, 800), 0.01,
                "preformatted lines must not wrap");
    }

    private static JTextPane htmlPane(String body) {
        JTextPane pane = new JTextPane();
        pane.setContentType("text/html");
        pane.setEditorKit(new WrappingHtmlEditorKit());
        pane.setEditable(false);
        pane.setBorder(new EmptyBorder(0, 0, 0, 0));
        pane.setText("<html><body style='width: 100%;'>" + body + "</body></html>");
        return pane;
    }

    private static float heightAt(String body, int width) {
        JTextPane pane = htmlPane(body);
        return layout(pane, width).getPreferredSpan(View.Y_AXIS);
    }

    /** Sizes the pane, then the root view, to the given width and returns the root view. */
    private static View layout(JTextPane pane, int width) {
        pane.setSize(width, 4000);
        pane.doLayout();
        View root = pane.getUI().getRootView(pane);
        root.setSize(width, Integer.MAX_VALUE);
        return root;
    }

    private static int tableWidth(View table) {
        Shape row = table.getChildAllocation(0, new Rectangle(0, 0, 10_000, 10_000));
        return row == null ? 0 : (int) row.getBounds().getWidth();
    }

    private static View findTableView(View view) {
        if (view.getClass().getSimpleName().equals("TableView")) {
            return view;
        }
        for (int i = 0; i < view.getViewCount(); i++) {
            View found = findTableView(view.getView(i));
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
