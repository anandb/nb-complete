package github.anandb.netbeans.ui.chat;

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
import static org.junit.jupiter.api.Assertions.assertNull;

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
