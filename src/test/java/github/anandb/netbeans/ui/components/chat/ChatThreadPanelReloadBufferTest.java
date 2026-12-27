package github.anandb.netbeans.ui.components.chat;



import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleNoticePane;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleActivityPane;
import github.anandb.netbeans.ui.components.collapsible.BaseCollapsiblePane;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

import javax.swing.JScrollPane;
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

    @Test
    void toolAndThoughtPanesStayCollapsedOnReloadAndMaterializeOnExpand() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Even when Expand All was previously toggled on, reload starts activity collapsed.
            panel.toggleAllBlocks(true);
            panel.setSessionLoading(true);
            panel.addMessage(chunk(MessageType.user_message_chunk, "u1", "Investigate bug"));
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.agent_thought_chunk)
                    .text("Checking stack trace")
                    .rawText("Checking stack trace")
                    .toolTitle("Thinking")
                    .streaming(true)
                    .build());
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.tool_call_update)
                    .text("Found match in Foo.java")
                    .rawText("Found match in Foo.java")
                    .messageId("t1")
                    .toolTitle("Search Foo.java")
                    .status("completed")
                    .streaming(true)
                    .build());
            panel.addMessage(chunk(MessageType.agent_message_chunk, "a1", "Fixed the issue."));
            panel.flushSessionBuffer();
        });

        Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() -> {
            AtomicBoolean done = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() ->
                    done.set(!panel.loadingBarForTest().isVisible()
                            && messageBubblesOnEdt().size() >= 3));
            return done.get();
        });

        SwingUtilities.invokeAndWait(() -> {
            List<BaseCollapsiblePane> activityPanes = new ArrayList<>();
            for (MessageBubble bubble : messageBubblesOnEdt()) {
                if ("tool".equals(bubble.getRole()) || "thought".equals(bubble.getRole())) {
                    if (Boolean.TRUE.equals(bubble.getClientProperty("nb-complete.combined"))) {
                        assertTrue(bubble.childPanes().stream().noneMatch(Component::isVisible),
                                "combined tool/thought group must start collapsed on reload");
                    }
                    activityPanes.addAll(bubble.childPanes());
                }
            }
            assertFalse(activityPanes.isEmpty(), "reloaded session must include tool/thought panes");
            for (BaseCollapsiblePane pane : activityPanes) {
                assertFalse(pane.isExpanded(), "tool/thought panes must start collapsed on reload");
                if (pane instanceof CollapsibleActivityPane activity) {
                    assertEquals(0, activity.contentPanel.getComponentCount(),
                            "collapsed pane must not allocate a JTextArea before expansion");
                    assertFalse(activity.getContentToCopy().isEmpty(),
                            "copy text must remain available while collapsed");
                    activity.setExpanded(true);
                    assertEquals(1, activity.contentPanel.getComponentCount(),
                            "expanding after reload must materialize the body JTextArea");
                }
            }
        });
    }

    @Test
    void noticePanesStayCollapsedOnReloadAndMaterializeOnExpand() throws Exception {
        String rawNotice = "Background job grep-1 has completed.\nLine 2\nLine 3";
        SwingUtilities.invokeAndWait(() -> {
            // Even when Expand All was previously toggled on, reload starts notices collapsed.
            panel.toggleAllBlocks(true);
            panel.setSessionLoading(true);
            panel.addMessage(chunk(MessageType.user_message_chunk, "nu1", "Run the search"));
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.notice)
                    .text("Background job grep\\-1 has completed.\nLine 2\nLine 3")
                    .rawText(rawNotice)
                    .severity(Level.INFO)
                    .build());
            panel.addMessage(chunk(MessageType.agent_message_chunk, "na1", "Here are the matches."));
            panel.flushSessionBuffer();
        });

        Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() -> {
            AtomicBoolean done = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() ->
                    done.set(!panel.loadingBarForTest().isVisible()
                            && messageBubblesOnEdt().size() == 3));
            return done.get();
        });

        SwingUtilities.invokeAndWait(() -> {
            List<MessageBubble> noticeBubbles = messageBubblesOnEdt().stream()
                    .filter(b -> "notice".equals(b.getRole()))
                    .toList();
            assertEquals(1, noticeBubbles.size(), "reloaded session must include the notice bubble");
            List<BaseCollapsiblePane> panes = noticeBubbles.get(0).childPanes();
            assertEquals(1, panes.size(), "reloaded notice must render as a collapsible pane");
            CollapsibleNoticePane noticePane = (CollapsibleNoticePane) panes.get(0);
            assertFalse(noticePane.isExpanded(), "notice panes must start collapsed on reload");
            assertEquals(0, noticePane.contentPanel.getComponentCount(),
                    "collapsed notice must not allocate a JTextArea before expansion");
            assertEquals(rawNotice, noticePane.getContentToCopy(),
                    "reloaded notice must keep unescaped plain text for copy while collapsed");
            noticePane.setExpanded(true);
            assertEquals(1, noticePane.contentPanel.getComponentCount(),
                    "expanding a reloaded notice must materialize the body JTextArea");
        });
    }

    @Test
    void reloadedAssistantBubblesDeferHtmlUntilVisibleForDwell() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.viewportBubbleFinalizerForTest().setDwellMsForTest(150);
            panel.viewportBubbleFinalizerForTest().setShowingCheckForTest(() -> true);
            panel.setSessionLoading(true);
            panel.addMessage(chunk(MessageType.user_message_chunk, "du1", "Explain deferred rendering"));
            panel.addMessage(chunk(MessageType.agent_message_chunk, "da1", "**Deferred** assistant reply."));
            panel.flushSessionBuffer();
        });

        Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() -> {
            AtomicBoolean loaded = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() ->
                    loaded.set(!panel.loadingBarForTest().isVisible()
                            && messageBubblesOnEdt().size() == 2));
            return loaded.get();
        });

        // Immediately after reload: assistant bubble is non-streaming but still deferred (0 FitEditorPanes).
        AtomicReference<MessageBubble> assistantRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            MessageBubble assistant = messageBubblesOnEdt().get(1);
            assistantRef.set(assistant);
            assertFalse(assistant.isStreaming(), "reloaded assistant bubble must not report streaming");
            assertTrue(assistant.isHtmlDeferred(), "reloaded assistant bubble must start deferred");
            assertEquals("da1", assistant.getMessageId());
            assertEquals("**Deferred** assistant reply.", assistant.getRawText());
            assertEquals(0, countHtmlPanes(assistant), "no FitEditorPane before viewport dwell");
            // Lay out the headless scroll pane hierarchy so the viewport intersects the bubble.
            panel.doLayout();
            JScrollPane sp = (JScrollPane) SwingUtilities.getAncestorOfClass(
                    JScrollPane.class, panel.getMessagesContainer());
            sp.setBounds(0, 0, 600, 400);
            sp.doLayout();
            sp.getViewport().doLayout();
            panel.getMessagesContainer().doLayout();
            panel.viewportBubbleFinalizerForTest().recheck();
        });

        // Once continuously visible for the dwell window, HTML materializes.
        Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() -> {
            AtomicBoolean done = new AtomicBoolean();
            SwingUtilities.invokeAndWait(() -> done.set(!assistantRef.get().isHtmlDeferred()
                    && countHtmlPanes(assistantRef.get()) == 1));
            return done.get();
        });
    }

    private static int countHtmlPanes(Component c) {
        int count = "FitEditorPane".equals(c.getClass().getSimpleName()) ? 1 : 0;
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                count += countHtmlPanes(child);
            }
        }
        return count;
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
