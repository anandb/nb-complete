package github.anandb.netbeans.ui.components.composer;



import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.support.ShortcutUtils;
import github.anandb.netbeans.ui.components.assistant.ChatLayoutBuilder;

class HistorySearchDialogTest {

    @Test
    void footerPlacesClearTrashButtonOnRightOfShortcutHints() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger clicks = new AtomicInteger();
            JButton clearButton = HistorySearchDialog.createClearButton(true, clicks::incrementAndGet);
            JPanel footer = HistorySearchDialog.createFooter(clearButton);

            BorderLayout layout = (BorderLayout) footer.getLayout();
            assertTrue(layout.getLayoutComponent(BorderLayout.CENTER) instanceof JLabel,
                    "shortcut hints must occupy footer CENTER");
            assertSame(clearButton, layout.getLayoutComponent(BorderLayout.EAST),
                    "clear trash button must sit at footer EAST on the same row as hints");
            assertNotNull(clearButton.getIcon(), "clear button must carry stash_drop.svg icon");
            assertTrue(clearButton.isEnabled());

            clearButton.doClick();
            assertEquals(1, clicks.get());

            JButton disabledClear = HistorySearchDialog.createClearButton(false, () -> { });
            assertFalse(disabledClear.isEnabled(), "clear button must be disabled when history is empty");
        });
    }

    @Test
    void inputPlaceholderShowsConfiguredShowHistoryShortcutOrDefaultCtrlR() {
        try (MockedStatic<ShortcutUtils> shortcuts = Mockito.mockStatic(ShortcutUtils.class)) {
            shortcuts.when(() -> ShortcutUtils.resolveShortcut(ShowHistoryAction.ACTION_ID))
                    .thenReturn("");
            String fallback = ChatLayoutBuilder.inputPlaceholderText();
            assertTrue(fallback.contains("Ctrl+R"),
                    "placeholder must fall back to Ctrl+R when unassigned: " + fallback);

            shortcuts.when(() -> ShortcutUtils.resolveShortcut(ShowHistoryAction.ACTION_ID))
                    .thenReturn("Ctrl+Shift+H");
            String configured = ChatLayoutBuilder.inputPlaceholderText();
            assertTrue(configured.contains("Ctrl+Shift+H"),
                    "placeholder must show configured Show History shortcut: " + configured);
            assertFalse(configured.contains("Ctrl+R"),
                    "placeholder must not keep Ctrl+R when rebound: " + configured);
        }
    }
}
