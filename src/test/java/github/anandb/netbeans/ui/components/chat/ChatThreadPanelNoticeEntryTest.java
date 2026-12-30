package github.anandb.netbeans.ui.components.chat;


import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.messagebubble.BubbleThemeApplier;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleNoticePane;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Standard ACP notices render as assistant-style notice bubbles (notice role, notice
 * tint) with a severity accent capsule; two identical notices stay two bubbles.
 */
class ChatThreadPanelNoticeEntryTest {

    private ChatThreadPanel panel;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        SwingUtilities.invokeAndWait(() -> panel = new ChatThreadPanel());
    }

    @Test
    void repeatedIdenticalNoticesStaySeparateBubbles() throws Exception {
        addNotice("**MCP server unavailable**", Level.WARNING);
        flushEdt();
        addNotice("**MCP server unavailable**", Level.WARNING);
        flushEdt();

        List<MessageBubble> notices = bubbles();
        assertEquals(2, notices.size(), "two notices shared one bubble");
        assertEquals("notice", notices.get(0).getRole());
    }

    @Test
    void noticeAccentIsMappedBySeverity() {
        ColorTheme theme = ThemeManager.getCurrentTheme();

        assertEquals(theme.accent(), BubbleThemeApplier.noticeAccent(theme, Level.INFO));
        assertEquals(theme.yellow(), BubbleThemeApplier.noticeAccent(theme, Level.WARNING));
        assertEquals(theme.noticeErrorAccent(), BubbleThemeApplier.noticeAccent(theme, Level.SEVERE));
        assertEquals(theme.accent(), BubbleThemeApplier.noticeAccent(theme, Level.FINE));
        assertNull(BubbleThemeApplier.noticeAccent(theme, null),
                "a plugin notice without a severity keeps the plain tint");
        assertNull(BubbleThemeApplier.noticeAccent(theme, Level.OFF),
                "Level.OFF keeps the plain tint");
    }

    @Test
    void noticesStartCollapsedMaterializeOnExpandAndFollowToggleAll() throws Exception {
        String body = "Background job grep-1 has completed.\nLine 2 of output.\nLine 3 of output.";
        SwingUtilities.invokeAndWait(() -> panel.addMessage(new ProcessedMessage.Builder()
                .messageType(MessageType.notice)
                .text("escaped")
                .rawText(body)
                .severity(Level.INFO)
                .build()));
        flushEdt();

        List<MessageBubble> notices = bubbles();
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(1, notices.size());
            MessageBubble bubble = notices.get(0);
            assertEquals(1, bubble.childPanes().size(), "notice must render inside a collapsible pane");
            CollapsibleNoticePane pane = assertInstanceOf(CollapsibleNoticePane.class, bubble.childPanes().get(0));
            assertFalse(pane.isExpanded(), "notice must start collapsed by default");
            assertEquals(0, pane.contentPanel.getComponentCount(),
                    "collapsed notice must not allocate a JTextArea before expansion");
            assertEquals(body, pane.getContentToCopy(), "copy text must use unescaped plain text");

            pane.setExpanded(true);
            assertTrue(pane.isExpanded());
            assertEquals(1, pane.contentPanel.getComponentCount(),
                    "expanding notice must materialize its body JTextArea");

            panel.toggleAllBlocks(false);
            assertFalse(pane.isExpanded(), "Collapse All must collapse notice panes");

            panel.toggleAllBlocks(true);
            assertTrue(pane.isExpanded(), "Expand All must expand notice panes");
        });
    }

    @Test
    void noticeHeaderUsesCommonSystemNoticeLabelWithOptionalTitleOrLineCount() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CollapsibleNoticePane explicit = new CollapsibleNoticePane(
                    CollapsibleNoticePane.buildHeaderTitle("Thinking tool warning", "Body line"),
                    "Body line", Level.WARNING, false);
            assertFalse(explicit.isThinking(), "notice title containing 'thinking' must not become a thinking pane");
            assertEquals("System Notice", explicit.headerLabel.getText());
            assertEquals(" Thinking tool warning", explicit.getParamLabel().getText(),
                    "notice title containing 'tool' must not be stripped by ToolPrefixPattern");

            String multiLine = "\n\nBackground job grep-1 completed.\nLine 2\nLine 3";
            CollapsibleNoticePane multi = new CollapsibleNoticePane(
                    CollapsibleNoticePane.buildHeaderTitle(null, multiLine),
                    multiLine, Level.INFO, false);
            assertEquals("System Notice", multi.headerLabel.getText());
            assertEquals(" (3 lines)", multi.getParamLabel().getText());
            assertEquals("Background job grep-1 completed.", multi.header.getToolTipText());

            CollapsibleNoticePane single = new CollapsibleNoticePane(
                    CollapsibleNoticePane.buildHeaderTitle(null, "queue drained"),
                    "queue drained", Level.INFO, false);
            assertEquals("System Notice", single.headerLabel.getText());
            assertNull(single.getParamLabel());
            assertEquals("queue drained", single.header.getToolTipText());
        });
    }

    private void addNotice(String text, Level severity) throws Exception {
        SwingUtilities.invokeAndWait(() -> panel.addMessage(new ProcessedMessage.Builder()
                .messageType(MessageType.notice)
                .text(text)
                .rawText(text)
                .severity(severity)
                .build()));
    }

    private void flushEdt() throws Exception {
        for (int i = 0; i < 4; i++) {
            SwingUtilities.invokeAndWait(() -> { });
            Thread.sleep(40);
        }
    }

    private List<MessageBubble> bubbles() throws Exception {
        List<MessageBubble> found = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble mb && "notice".equals(mb.getRole())) {
                    found.add(mb);
                }
            }
        });
        return found;
    }
}
