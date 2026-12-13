package github.anandb.netbeans.ui.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.openide.util.NbBundle;

import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.assistant.McpCardView;
import github.anandb.netbeans.ui.assistant.McpCardView.Kind;

class McpStatusTextTest {

    @Test
    void allAttachedKeepsTheEmbeddedRowAndGroupsTheGreenExtras() {
        String text = McpStatusText.render(new McpSessionStatus("s1", List.of(
                ready("nb", "http", "http://127.0.0.1:51234/mcp"),
                attached("laravel-boost", "stdio"),
                attached("playwright", "stdio"),
                attached("context7", "http")), true, false, false, 4));

        String expected = "**" + msg("INFO_McpTitleAll", 4) + "**"
                + "\n\n- " + msg("INFO_McpServerNb") + " · " + msg("INFO_McpStateReady")
                + " · http://127.0.0.1:51234/mcp"
                + "\n- laravel-boost, playwright, context7"
                + "\n\n" + msg("INFO_McpFooterPosted");
        assertEquals(expected, text);
    }

    @Test
    void aProblemRowComesFirstAndTheHeaderCounts() {
        String text = McpStatusText.render(new McpSessionStatus("s1", List.of(
                ready("nb", "http", "http://127.0.0.1:1/mcp"),
                attached("laravel-boost", "stdio"),
                failed("playwright", "stdio", "ENOENT: npx not found")), true, false, false, 3));

        String[] lines = text.split("\n");
        assertEquals("**" + msg("INFO_McpTitleSome", 2, 3) + "**", lines[0]);
        assertEquals("", lines[1]);
        assertTrue(lines[2].startsWith("- ! playwright"), "the problem row is first");
        assertTrue(lines[2].contains("ENOENT"), "the failure reason is one line in the row");
        assertTrue(lines[3].startsWith("- " + msg("INFO_McpServerNb")));
        assertEquals("- laravel-boost", lines[4], "a green extra carries no state word");
        assertEquals(msg("INFO_McpFooterPosted"), lines[6]);
    }

    @Test
    void aStartingServerExplainsItself() {
        String text = McpStatusText.render(new McpSessionStatus("s1", List.of(
                starting("nb")), true, false, false, 0));

        assertTrue(text.contains(msg("INFO_McpStateStarting")));
        assertTrue(text.contains(msg("INFO_McpStartingDetail")));
        assertFalse(text.contains(msg("INFO_McpFooterPosted")),
                "nothing was posted, so the posted footer would be a lie");
    }

    @Test
    void theRejectedLayoutUsesItsOwnFooterAndEveryRowIsNotAttached() {
        String text = McpStatusText.render(new McpSessionStatus("s1", List.of(
                notAttached("nb", "http"), notAttached("laravel-boost", "stdio")), true, true, false, 0));

        assertEquals("**" + msg("INFO_McpTitleSome", 0, 2) + "**"
                + "\n\n- ! " + msg("INFO_McpServerNb") + " · " + msg("INFO_McpStateNotAttached")
                + "\n- ! laravel-boost · " + msg("INFO_McpStateNotAttached")
                + "\n\n" + msg("INFO_McpFooterRejected"), text);
    }

    @Test
    void aHarnessWithoutMcpSupportIsOneLine() {
        assertEquals(msg("INFO_McpHarnessUnsupported"),
                McpStatusText.render(new McpSessionStatus("s1", List.of(), false, false, false, 0)));
    }

    @Test
    void nothingConfiguredIsOneLine() {
        assertEquals(msg("INFO_McpNoneAttached"),
                McpStatusText.render(new McpSessionStatus("s1", List.of(), true, false, false, 0)));
    }

    @Test
    void aLatchFromAnEarlierRejectionSaysSo() {
        assertEquals(msg("INFO_McpDisabledForProcess"),
                McpStatusText.render(new McpSessionStatus("s1", List.of(), true, false, true, 0)));
    }

    @Test
    void viewExposesPlainTitleVerifiedRowAndChipNames() {
        McpCardView view = McpStatusText.view(new McpSessionStatus("s1", List.of(
                ready("nb", "http", "http://127.0.0.1:15090/mcp"),
                attached("dukeoff", "stdio"),
                attached("svgrepo", "stdio")), true, false, false, 3));

        assertEquals(msg("INFO_McpTitleAll", 3), view.title());
        assertEquals(2, view.rows().size());
        assertEquals(Kind.READY, view.rows().get(0).kind());
        assertTrue(view.rows().get(0).text().contains("127.0.0.1:15090/mcp"));
        assertEquals(Kind.ACCEPTED, view.rows().get(1).kind());
        assertEquals(List.of("dukeoff", "svgrepo"), view.rows().get(1).chips());
        assertEquals(msg("INFO_McpFooterPosted"), view.footer());
    }

    @Test
    void viewTurnsUnsupportedHarnessIntoSingleNote() {
        McpCardView view = McpStatusText.view(new McpSessionStatus("s1", List.of(), false, false, false, 0));

        assertEquals(null, view.title());
        assertEquals(null, view.footer());
        assertEquals(1, view.rows().size());
        assertEquals(Kind.NOTE, view.rows().get(0).kind());
        assertEquals(msg("INFO_McpHarnessUnsupported"), view.rows().get(0).text());
    }

    private static String msg(String key, Object... args) {
        return NbBundle.getMessage(UIBundle.class, key, args);
    }

    private static McpServerStatus ready(String name, String transport, String detail) {
        return new McpServerStatus(name, transport, McpServerStatus.State.READY, detail);
    }

    private static McpServerStatus starting(String name) {
        return new McpServerStatus(name, "http", McpServerStatus.State.STARTING, "");
    }

    private static McpServerStatus attached(String name, String transport) {
        return new McpServerStatus(name, transport, McpServerStatus.State.ATTACHED, "");
    }

    private static McpServerStatus failed(String name, String transport, String detail) {
        return new McpServerStatus(name, transport, McpServerStatus.State.FAILED, detail);
    }

    private static McpServerStatus notAttached(String name, String transport) {
        return new McpServerStatus(name, transport, McpServerStatus.State.NOT_ATTACHED, "");
    }
}
