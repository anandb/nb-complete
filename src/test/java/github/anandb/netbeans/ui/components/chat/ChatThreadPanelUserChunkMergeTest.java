package github.anandb.netbeans.ui.components.chat;


import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.ui.TestUiUtils;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A session reload can replay one user message as several {@code user_message_chunk}
 * updates. Consecutive user chunks must stay one bubble; an intervening reply starts a
 * new one.
 */
class ChatThreadPanelUserChunkMergeTest {

    private ChatThreadPanel panel;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        SwingUtilities.invokeAndWait(() -> panel = new ChatThreadPanel());
    }

    @Test
    void consecutiveReplayChunksBecomeOneUserBubble() throws Exception {
        addChunk(MessageType.user_message_chunk, "`jsonRpcError(...)`", "u1");
        flushEdt();
        addChunk(MessageType.user_message_chunk, " That gives `\"id\": null`.", "u2");
        flushEdt();

        List<MessageBubble> users = bubbles("user");
        assertEquals(1, users.size(), "consecutive user chunks opened separate bubbles");
        assertEquals("`jsonRpcError(...)` That gives `\"id\": null`.", users.get(0).getRawText());
    }

    @Test
    void anotherRoleBetweenChunksKeepsUserBubblesApart() throws Exception {
        addChunk(MessageType.user_message_chunk, "first", "u1");
        flushEdt();
        addChunk(MessageType.agent_message_chunk, "reply", "a1");
        flushEdt();
        addChunk(MessageType.user_message_chunk, "second", "u2");
        flushEdt();

        assertEquals(2, bubbles("user").size(), "a reply between user messages merged them");
    }

    private void addChunk(MessageType type, String text, String id) throws Exception {
        SwingUtilities.invokeAndWait(() -> panel.addMessage(new ProcessedMessage.Builder()
                .messageType(type)
                .text(text)
                .rawText(text)
                .messageId(id)
                .streaming(true)
                .build()));
    }

    private void flushEdt() throws Exception {
        for (int i = 0; i < 4; i++) {
            SwingUtilities.invokeAndWait(() -> { });
            Thread.sleep(40);
        }
    }

    private List<MessageBubble> bubbles(String role) throws Exception {
        List<MessageBubble> found = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble mb && role.equals(mb.getRole())) {
                    found.add(mb);
                }
            }
        });
        return found;
    }
}
