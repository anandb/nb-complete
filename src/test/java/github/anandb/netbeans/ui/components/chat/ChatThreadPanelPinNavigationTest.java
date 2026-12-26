package github.anandb.netbeans.ui.components.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class ChatThreadPanelPinNavigationTest {

    private static MessageBubble mockBubble(int y, int height, boolean visible, boolean pinned) {
        MessageBubble real = new MessageBubble(
                MessageType.user_message_chunk, "msg", "id-" + y, null, MessageBubble.AvatarPosition.LEFT);
        real.setVisible(visible);
        MessageBubble b = Mockito.spy(real);
        Mockito.doReturn(y).when(b).getY();
        Mockito.doReturn(height).when(b).getHeight();
        Mockito.doReturn(pinned).when(b).isPinned();
        return b;
    }

    private static ChatThreadPanel createSizedPanel(int viewportHeight, int contentHeight) throws Exception {
        ChatThreadPanel[] holder = new ChatThreadPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            ChatThreadPanel panel = new ChatThreadPanel();
            panel.setSize(400, viewportHeight);
            panel.doLayout();
            JPanel container = panel.getMessagesContainer();
            container.setLayout(null);
            container.setPreferredSize(new Dimension(400, contentHeight));
            JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, container);
            scrollPane.setSize(400, viewportHeight);
            scrollPane.validate();
            scrollPane.getVerticalScrollBar().setValues(0, viewportHeight, 0, contentHeight);
            holder[0] = panel;
        });
        return holder[0];
    }

    private static int scrollValue(ChatThreadPanel panel) {
        JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(
                JScrollPane.class, panel.getMessagesContainer());
        JScrollBar bar = scrollPane.getVerticalScrollBar();
        return bar.getValue();
    }

    private static void setScrollValue(ChatThreadPanel panel, int value) {
        JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(
                JScrollPane.class, panel.getMessagesContainer());
        scrollPane.getVerticalScrollBar().setValue(value);
    }

    @Test
    void emptyThreadReturnsFalse() throws Exception {
        ChatThreadPanel panel = createSizedPanel(300, 1000);
        boolean[] result = new boolean[2];
        SwingUtilities.invokeAndWait(() -> {
            result[0] = panel.navigatePinnedMessage(true);
            result[1] = panel.navigatePinnedMessage(false);
        });
        assertFalse(result[0]);
        assertFalse(result[1]);
    }

    @Test
    void navigatesTopPinnedAndBottomWithoutWrapAroundAndSkipsHidden() throws Exception {
        ChatThreadPanel panel = createSizedPanel(300, 2000);
        MessageBubble top = mockBubble(0, 100, true, false);
        MessageBubble hiddenPinned = mockBubble(300, 100, false, true);
        MessageBubble midPinned = mockBubble(600, 100, true, true);
        MessageBubble unpinned = mockBubble(900, 100, true, false);
        MessageBubble bottom = mockBubble(1200, 100, true, false);

        SwingUtilities.invokeAndWait(() -> {
            JPanel container = panel.getMessagesContainer();
            container.add(top);
            container.add(hiddenPinned);
            container.add(midPinned);
            container.add(unpinned);
            container.add(bottom);
            setScrollValue(panel, 0);

            // At top: previous does not wrap
            assertFalse(panel.navigatePinnedMessage(false));
            assertEquals(0, scrollValue(panel));

            assertTrue(panel.navigatePinnedMessage(true));
            assertEquals(600, scrollValue(panel));

            assertTrue(panel.navigatePinnedMessage(true));
            assertEquals(1200, scrollValue(panel));

            // At bottom: next does not wrap
            assertFalse(panel.navigatePinnedMessage(true));
            assertEquals(1200, scrollValue(panel));

            assertTrue(panel.navigatePinnedMessage(false));
            assertEquals(600, scrollValue(panel));

            assertTrue(panel.navigatePinnedMessage(false));
            assertEquals(0, scrollValue(panel));

            // Back at top: previous still does not wrap
            assertFalse(panel.navigatePinnedMessage(false));
            assertEquals(0, scrollValue(panel));
        });
    }

    @Test
    void noPinnedMessagesJumpsBetweenTopAndBottom() throws Exception {
        ChatThreadPanel panel = createSizedPanel(300, 1500);
        MessageBubble top = mockBubble(0, 100, true, false);
        MessageBubble middle = mockBubble(400, 100, true, false);
        MessageBubble bottom = mockBubble(800, 100, true, false);

        SwingUtilities.invokeAndWait(() -> {
            JPanel container = panel.getMessagesContainer();
            container.add(top);
            container.add(middle);
            container.add(bottom);
            setScrollValue(panel, 0);

            assertTrue(panel.navigatePinnedMessage(true));
            assertEquals(800, scrollValue(panel));

            assertTrue(panel.navigatePinnedMessage(false));
            assertEquals(0, scrollValue(panel));
        });
    }
}
