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
 * Compaction entries are state, not text: one bubble per run, updated in place by
 * message id, and never folded into the tool activity group.
 */
class ChatThreadPanelCompactionEntryTest {

    private ChatThreadPanel panel;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        SwingUtilities.invokeAndWait(() -> panel = new ChatThreadPanel());
    }

    @Test
    void oneBubblePerRunIsUpdatedInPlace() throws Exception {
        // A non-empty first body makes replacement distinguishable from the delta-append
        // the streaming tool path would perform.
        add("compaction:c1", "Compacting context", "draft summary so far", "in_progress");
        flushEdt();
        add("compaction:c1", "Context compacted", "Retained: the plan.", "completed");
        flushEdt();

        List<MessageBubble> bubbles = bubbles();
        assertEquals(1, bubbles.size(), "one run opened more than one compaction bubble");
        assertEquals("Context compacted", bubbles.get(0).getToolTitle());
        assertEquals("Retained: the plan.", bubbles.get(0).getRawText(),
                "the completed update must replace the earlier body, not append to it");
    }

    @Test
    void aReloadedRunStillRendersAsOneBubble() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setCurrentSessionForTest("cmp-rel");
            panel.setSessionLoading(true);
        });
        add("compaction:c1", "Compacting context", "draft summary so far", "in_progress");
        add("compaction:c1", "Context compacted", "Retained: the plan.", "completed");
        SwingUtilities.invokeAndWait(() -> panel.flushSessionBuffer());
        flushEdt();

        List<MessageBubble> bubbles = bubbles();
        assertEquals(1, bubbles.size(), "replayed compaction updates must update one bubble in place");
        assertEquals("Retained: the plan.", bubbles.get(0).getRawText());
    }

    @Test
    void aBodyThatReadsLikeATaskStatusStillRenders() throws Exception {
        add("compaction:c1", "Context compacted", "done", "completed");
        flushEdt();

        assertEquals(1, bubbles().size(),
                "a compaction summary equal to a task-status word must not be dropped");
    }

    @Test
    void aSecondRunOpensItsOwnBubble() throws Exception {
        add("compaction:c1", "Context compacted", "first", "completed");
        flushEdt();
        add("compaction:c2", "Context compacted", "second", "completed");
        flushEdt();

        assertEquals(2, bubbles().size(), "two runs shared one compaction bubble");
    }

    @Test
    void anAssistantTurnDoesNotFoldTheEntryIntoTheActivityGroup() throws Exception {
        add("compaction:c1", "Context compacted", "retained", "completed");
        flushEdt();
        addAssistant("after compaction");
        flushEdt();

        List<MessageBubble> toolBubbles = bubbles();
        assertEquals(1, toolBubbles.size(), "the compaction entry was folded into a group");
        assertEquals("compaction:c1", toolBubbles.get(0).getMessageId());
    }

    private void add(String messageId, String title, String text, String status) throws Exception {
        SwingUtilities.invokeAndWait(() -> panel.addMessage(new ProcessedMessage.Builder()
                .messageType(MessageType.compaction_update)
                .text(text)
                .rawText(text)
                .messageId(messageId)
                .toolTitle(title)
                .status(status)
                .streaming(true)
                .build()));
    }

    private void addAssistant(String text) throws Exception {
        SwingUtilities.invokeAndWait(() -> panel.addMessage(new ProcessedMessage.Builder()
                .messageType(MessageType.agent_message_chunk)
                .text(text)
                .rawText(text)
                .messageId("a1")
                .streaming(true)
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
                if (c instanceof MessageBubble mb && "tool".equals(mb.getRole())
                        && mb.getMessageId() != null && mb.getMessageId().startsWith("compaction:")) {
                    found.add(mb);
                }
            }
        });
        return found;
    }
}
