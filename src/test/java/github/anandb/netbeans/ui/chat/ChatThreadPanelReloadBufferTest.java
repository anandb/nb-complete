package github.anandb.netbeans.ui.chat;

import java.awt.BorderLayout;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.SwingUtilities;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.TestUiUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that session reload buffers messages (counting user/assistant messages
 * separately from tool/thought rows, with a 5x hard ceiling) while showing the top
 * loading bar docked at {@link BorderLayout#NORTH} below the toolbar (never over the
 * bubbles), and only renders finalized bubbles once {@link ChatThreadPanel#flushSessionBuffer()} runs.
 */
class ChatThreadPanelReloadBufferTest {

    private ChatThreadPanel panel;
    private int savedMaxMessages;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        savedMaxMessages = PluginSettings.getMaxMessages();
        PluginSettings.setMaxMessages(4);
        SwingUtilities.invokeAndWait(() -> {
            panel = new ChatThreadPanel();
            panel.setSize(600, 400);
            panel.setCurrentSessionForTest("reload-session-1");
            panel.setIgnoresMessageIdForStreamingForTest(false);
        });
    }

    @AfterEach
    void tearDown() {
        PluginSettings.setMaxMessages(savedMaxMessages);
    }

    @Test
    void progressBarIsDockedAtNorthBelowToolbarNotOverBubbles() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SessionLoadingBar bar = panel.loadingBarForTest();
            assertSame(panel, bar.getParent(), "loading bar must be a direct child of ChatThreadPanel");
            BorderLayout layout = (BorderLayout) panel.getLayout();
            assertEquals(BorderLayout.NORTH, layout.getConstraints(bar),
                    "loading bar must sit at NORTH below the toolbar, not layered over bubbles");
        });
    }

    @Test
    void buffersUntilFlushShowsTokenCounterAndRendersBoundedFinalizedBubbles() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionLoading(true);
            panel.setSessionProgress(10);
        });

        // Feed 6 conversation turns (12 user/assistant messages), with multi-chunk assistant replies.
        for (int turn = 1; turn <= 6; turn++) {
            final int t = turn;
            SwingUtilities.invokeAndWait(() -> {
                panel.addMessage(chunk(MessageType.user_message_chunk, "u" + t, "Question number " + t));
                panel.addMessage(chunk(MessageType.agent_message_chunk, "a" + t, "Answer part one "));
                panel.addMessage(chunk(MessageType.agent_message_chunk, "a" + t, "for turn " + t));
            });
        }

        // While loading: zero bubbles created, top loading bar is visible with live token count.
        AtomicBoolean barVisible = new AtomicBoolean();
        AtomicBoolean barIndeterminate = new AtomicBoolean();
        AtomicReference<String> detailText = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            barVisible.set(panel.loadingBarForTest().isVisible());
            barIndeterminate.set(panel.loadingBarForTest().isIndeterminate());
            detailText.set(panel.loadingBarForTest().detailText());
        });
        assertEquals(0, messageBubbles().size(), "no bubbles may be created while sessionLoading is true");
        assertTrue(barVisible.get(), "loading bar must be visible while buffering");
        assertTrue(barIndeterminate.get(), "progress bar must stay indeterminate while buffering");
        assertTrue(detailText.get().contains("tokens"), "loading bar must show buffered token count: " + detailText.get());

        // Flush buffer: now render only the bounded last 4 conversation bubbles, finalized.
        SwingUtilities.invokeAndWait(() -> panel.flushSessionBuffer());

        Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() -> {
            AtomicBoolean done = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() ->
                    done.set(!panel.loadingBarForTest().isVisible()
                            && messageBubblesOnEdt().size() == 4));
            return done.get();
        });

        List<MessageBubble> bubbles = messageBubbles();
        assertEquals(4, bubbles.size(), "only maxMessages (4) conversation bubbles should be rendered");
        assertEquals("Question number 5", bubbles.get(0).getRawText());
        assertEquals("Answer part one for turn 5", bubbles.get(1).getRawText());
        assertEquals("Question number 6", bubbles.get(2).getRawText());
        assertEquals("Answer part one for turn 6", bubbles.get(3).getRawText());
        for (MessageBubble bubble : bubbles) {
            assertFalse(bubble.isStreaming(), "reloaded bubbles must be rendered finalized, not streaming");
        }
    }

    @Test
    void emptySessionFlushHidesLoadingBar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionLoading(true);
            assertTrue(panel.loadingBarForTest().isVisible());
            panel.flushSessionBuffer();
            assertFalse(panel.loadingBarForTest().isVisible(),
                    "loading bar must hide after flushing an empty session");
        });
    }

    private static ProcessedMessage chunk(MessageType type, String id, String text) {
        return new ProcessedMessage.Builder()
                .messageType(type)
                .text(text)
                .rawText(text)
                .messageId(id)
                .streaming(true)
                .build();
    }

    private List<MessageBubble> messageBubbles() throws Exception {
        AtomicReference<List<MessageBubble>> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(messageBubblesOnEdt()));
        return ref.get();
    }

    private List<MessageBubble> messageBubblesOnEdt() {
        List<MessageBubble> list = new ArrayList<>();
        for (Component c : panel.getMessagesContainer().getComponents()) {
            if (c instanceof MessageBubble mb) {
                list.add(mb);
            }
        }
        return list;
    }
}
