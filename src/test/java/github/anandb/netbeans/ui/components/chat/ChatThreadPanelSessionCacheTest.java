package github.anandb.netbeans.ui.components.chat;





import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.messagebubble.BubbleFactory;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleToolPane;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.MockedStatic;

import github.anandb.netbeans.contract.PinnedMessageControl;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.TimingConstants;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.components.permission.PermissionBubble;
import github.anandb.netbeans.ui.platform.PlatformBridge;

class ChatThreadPanelSessionCacheTest {

    private ChatThreadPanel panel;
    private AtomicLong clock;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        MessageFilterManager.setTypeHidden("tool", false);
        MessageFilterManager.setTypeHidden("thought", false);
        clock = new AtomicLong(1_000_000L);
        SwingUtilities.invokeAndWait(() -> {
            panel = new ChatThreadPanel();
            panel.setSize(600, 300);
            panel.doLayout();
            panel.setThreadCacheForTest(new SessionThreadCache(
                    clock::get, TimingConstants.SESSION_PANEL_CACHE_TTL_MS, 5));
        });
    }

    @AfterEach
    void tearDown() {
        MessageFilterManager.setTypeHidden("tool", false);
        MessageFilterManager.setTypeHidden("thought", false);
        await().atMost(2, TimeUnit.SECONDS).until(() -> !MessageFilterManager.isTypeHidden("tool"));
    }

    @Test
    void cacheAndRestoreRebuildsMessagesFromCompressedCacheAndScrollsToBottom() throws Exception {
        AtomicReference<MessageBubble> originalFirstBubble = new AtomicReference<>();
        AtomicBoolean cached = new AtomicBoolean();
        AtomicBoolean restored = new AtomicBoolean();

        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            for (int i = 0; i < 15; i++) {
                panel.addMessage(msg(MessageType.agent_message_chunk, "Message " + i + "\n\nLine two", "m-" + i));
            }
            panel.addPermissionResult("Allowed once", true, "allow_once");
        });
        flushEdt(20);

        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble b) {
                    originalFirstBubble.set(b);
                    break;
                }
            }
            cached.set(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(4);

        assertTrue(cached.get(), "non-empty settled thread should be cached");
        assertTrue(originalFirstBubble.get() != null);

        SwingUtilities.invokeAndWait(() -> panel.addMessage(
                msg(MessageType.user_message_chunk, "Session 2 message", "u-2")));
        flushEdt(4);

        // Advance 2 minutes (still within 4-minute TTL) and restore s1.
        clock.addAndGet(TimeUnit.MINUTES.toNanos(2));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.hasCachedThread("s1", 1L));
            restored.set(panel.restoreCachedThread("s1", 1L));
        });
        awaitRestoreDone();

        assertTrue(restored.get());
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("s1", panel.getCurrentSessionId());
            List<MessageBubble> bubbles = new ArrayList<>();
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble b) {
                    bubbles.add(b);
                }
            }
            assertEquals(15, bubbles.size(), "all cached messages must be restored");
            assertNotSame(originalFirstBubble.get(), bubbles.get(0),
                    "cache must store compressed message data rather than retaining Swing component instances");
            assertEquals("Message 0\n\nLine two", bubbles.get(0).getRawText());
            assertEquals("Message 14\n\nLine two", bubbles.get(14).getRawText());
            assertTrue(panel.viewportBubbleFinalizerForTest().pendingCount() > 0,
                    "restored assistant bubbles must defer HTML rendering until viewport dwell");
            JScrollPane scrollPane = findScrollPane(panel);
            int max = scrollPane.getVerticalScrollBar().getMaximum();
            int extent = scrollPane.getVerticalScrollBar().getModel().getExtent();
            int val = scrollPane.getVerticalScrollBar().getValue();
            assertTrue(val + extent >= max - 5,
                    "restored thread must scroll to bottom (val=" + val + ", extent=" + extent + ", max=" + max + ")");
        });
    }

    @Test
    void expiredOrDifferentGenerationCacheIsNotRestored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(msg(MessageType.user_message_chunk, "Hello", "u-1"));
        });
        flushEdt(4);

        SwingUtilities.invokeAndWait(() -> assertTrue(panel.cacheCurrentThread(1L)));

        // Wrong server generation misses.
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(panel.hasCachedThread("s1", 2L));
            assertFalse(panel.restoreCachedThread("s1", 2L));
        });

        // Re-cache and expire after 4 minutes.
        SwingUtilities.invokeAndWait(() -> assertTrue(panel.cacheCurrentThread(1L)));
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(TimingConstants.SESSION_PANEL_CACHE_TTL_MS));
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(panel.hasCachedThread("s1", 1L));
            assertFalse(panel.restoreCachedThread("s1", 1L));
        });
    }

    @Test
    void doesNotCacheWhileLoadingEmptyOrShowingOnboardingOrWelcome() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            // Empty panel is not cached.
            assertFalse(panel.cacheCurrentThread(1L));

            panel.addMessage(msg(MessageType.user_message_chunk, "Hello", "u-1"));
        });
        flushEdt(4);

        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionLoading(true);
            assertFalse(panel.cacheCurrentThread(1L), "loading thread must not be cached");
            panel.setSessionLoading(false);
        });

        SwingUtilities.invokeAndWait(() -> panel.addOnboardingBubble(List.of(), (id, p) -> { }, null));
        flushEdt(3);
        SwingUtilities.invokeAndWait(() -> assertFalse(panel.cacheCurrentThread(1L),
                "onboarding bubble must not be cached"));

        SwingUtilities.invokeAndWait(() -> panel.setSessionList(List.of(), id -> { }, () -> { }));
        flushEdt(3);
        SwingUtilities.invokeAndWait(() -> assertFalse(panel.cacheCurrentThread(1L),
                "welcome screen must not be cached"));
    }

    @Test
    void restoreAppliesMessageTypeFiltersAndDefersAssistantHtml() throws Exception {
        AtomicInteger deferredPendingAfterRestore = new AtomicInteger();
        AtomicInteger restoredToolCount = new AtomicInteger();
        AtomicBoolean anyVisibleTool = new AtomicBoolean(false);

        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            MessageBubble assistant = BubbleFactory.createRoleBubble(
                    MessageType.agent_message_chunk, "Deferred **markdown**", "a-1", null, false, "s1", null, true);
            MessageBubble toolBubble = BubbleFactory.createToolThoughtBubble(
                    MessageType.tool_call, "read file", "t-1", "read_file", false);
            panel.getMessagesContainer().add(assistant);
            panel.getMessagesContainer().add(toolBubble);
            panel.viewportBubbleFinalizerForTest().track(assistant);
            assertTrue(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(3);

        // User hides tool bubbles while viewing another session.
        MessageFilterManager.setTypeHidden("tool", true);
        await().atMost(2, TimeUnit.SECONDS).until(() -> MessageFilterManager.isTypeHidden("tool"));

        SwingUtilities.invokeAndWait(() -> assertTrue(panel.restoreCachedThread("s1", 1L)));
        awaitRestoreDone();
        SwingUtilities.invokeAndWait(() -> {
            deferredPendingAfterRestore.set(panel.viewportBubbleFinalizerForTest().pendingCount());
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble b && "tool".equals(b.getRole())) {
                    restoredToolCount.incrementAndGet();
                    if (b.isVisible()) {
                        anyVisibleTool.set(true);
                    }
                }
            }
        });

        assertEquals(1, deferredPendingAfterRestore.get(),
                "restored assistant bubble must defer HTML rendering and register with ViewportBubbleFinalizer");
        assertEquals(1, restoredToolCount.get(), "tool bubble must remain in container for later filter un-hide");
        assertFalse(anyVisibleTool.get(),
                "active message-type filter must be applied when restoring cached bubbles");
    }

    @Test
    void restoreFollowedByFlushSessionBufferDoesNotPruneStoredPins() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(msg(MessageType.user_message_chunk, "Pinned user message", "u-1"));
            panel.addMessage(msg(MessageType.agent_message_chunk, "Generated id assistant", null));
        });
        flushEdt(6);

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(3);

        PinnedMessageControl pinStore = mock(PinnedMessageControl.class);
        SwingUtilities.invokeAndWait(() -> assertTrue(panel.restoreCachedThread("s1", 1L)));
        awaitRestoreDone();
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PlatformBridge> bridge = mockStatic(PlatformBridge.class)) {
                bridge.when(() -> PlatformBridge.serviceSafe(PinnedMessageControl.class)).thenReturn(pinStore);
                panel.flushSessionBuffer();
            }
        });

        verify(pinStore, never()).retainPinned(eq("s1"), any());
    }

    @Test
    void restorePreservesEmptyBodyReadSegmentsInCombinedActivity() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.tool_call)
                    .text("file contents")
                    .rawText("file contents")
                    .messageId("t-read")
                    .toolTitle("read /tmp/example.java")
                    .build());
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.tool_call)
                    .text("search hit")
                    .rawText("search hit")
                    .messageId("t-search")
                    .toolTitle("Search symbol")
                    .build());
            panel.addMessage(msg(MessageType.agent_message_chunk, "Done.", "a-1"));
        });
        flushEdt(8);

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(3);

        AtomicInteger restoredSegmentCount = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> assertTrue(panel.restoreCachedThread("s1", 1L)));
        awaitRestoreDone();
        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble b
                        && Boolean.TRUE.equals(b.getClientProperty("nb-complete.combined"))) {
                    @SuppressWarnings("unchecked")
                    List<CollapsibleToolPane.ToolSegment> segs =
                            (List<CollapsibleToolPane.ToolSegment>) b.getClientProperty("nb-complete.segments");
                    restoredSegmentCount.set(segs != null ? segs.size() : 0);
                }
            }
        });

        assertEquals(2, restoredSegmentCount.get(),
                "header-only read segment with empty body must survive cached restore alongside other segments");
    }

    @Test
    void restoreWhileActivityFiltersHiddenPreservesCombinedSegmentsForLaterUnhide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.agent_thought_chunk)
                    .text("step thought")
                    .rawText("step thought")
                    .toolTitle("Thinking")
                    .build());
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.tool_call)
                    .text("step output")
                    .rawText("step output")
                    .messageId("t-1")
                    .toolTitle("Search")
                    .build());
            panel.addMessage(msg(MessageType.agent_message_chunk, "Answer", "a-1"));
        });
        flushEdt(8);

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(3);

        MessageFilterManager.setTypeHidden("tool", true);
        MessageFilterManager.setTypeHidden("thought", true);
        await().atMost(2, TimeUnit.SECONDS).until(
                () -> MessageFilterManager.isTypeHidden("tool") && MessageFilterManager.isTypeHidden("thought"));

        AtomicReference<MessageBubble> combinedRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> assertTrue(panel.restoreCachedThread("s1", 1L)));
        awaitRestoreDone();
        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble b
                        && Boolean.TRUE.equals(b.getClientProperty("nb-complete.combined"))) {
                    combinedRef.set(b);
                }
            }
            assertTrue(combinedRef.get() != null, "combined activity bubble must remain in container while hidden");
            assertFalse(combinedRef.get().isVisible(), "combined activity bubble must be hidden under active filters");
        });

        MessageFilterManager.setTypeHidden("tool", false);
        MessageFilterManager.setTypeHidden("thought", false);
        await().atMost(2, TimeUnit.SECONDS).until(
                () -> !MessageFilterManager.isTypeHidden("tool") && !MessageFilterManager.isTypeHidden("thought"));

        SwingUtilities.invokeAndWait(() -> TypeFilterApplier.applyVisibilityNow(panel.getMessagesContainer()));
        AtomicBoolean visibleAfterUnhide = new AtomicBoolean();
        AtomicInteger paneCount = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            visibleAfterUnhide.set(combinedRef.get().isVisible());
            paneCount.set(combinedRef.get().childPanes().size());
        });
        assertTrue(visibleAfterUnhide.get(), "un-hiding filters must reveal the restored combined activity bubble");
        assertEquals(2, paneCount.get());
    }

    @Test
    void doesNotCacheWhenPendingPermissionBubbleOrQueuedMessageExists() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(msg(MessageType.user_message_chunk, "Run tool", "u-1"));
        });
        flushEdt(4);

        SwingUtilities.invokeAndWait(() -> {
            panel.setMessageQueued("u-1", true);
            assertFalse(panel.cacheCurrentThread(1L), "queued messages must prevent caching");
            panel.setMessageQueued("u-1", false);
            assertTrue(panel.cacheCurrentThread(1L));
            panel.evictCachedThread("s1");

            PermissionBubble perm = mock(PermissionBubble.class);
            Component[] withPerm = new Component[]{panel.getMessagesContainer().getComponent(0), perm};
            assertFalse(ChatThreadPanel.hasCacheableChatContent(withPerm),
                    "active PermissionBubble must prevent caching");
        });
    }

    @Test
    void removeNotifyClearsCachedThreads() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(msg(MessageType.user_message_chunk, "Cached before close", "u-1"));
        });
        flushEdt(6);

        SwingUtilities.invokeAndWait(() -> {
            panel.addNotify();
            assertTrue(panel.cacheCurrentThread(1L));
            assertTrue(panel.hasCachedThread("s1", 1L));
            panel.removeNotify();
            assertFalse(panel.hasCachedThread("s1", 1L),
                    "removeNotify must clear cached thread snapshots");
        });
    }

    @Test
    void restoreRendersLargeSnapshotInChunksAndCancelsOnClearMessages() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            for (int i = 0; i < 12; i++) {
                panel.addMessage(msg(MessageType.user_message_chunk, "Chunked message " + i, "u-" + i));
            }
        });
        flushEdt(15);

        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(3);

        // Start restore and immediately cancel with clearMessages() on the same EDT tick.
        AtomicBoolean inProgressRightAfterStart = new AtomicBoolean();
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.restoreCachedThread("s1", 1L));
            inProgressRightAfterStart.set(panel.isLoadRenderInProgressForTest());
            panel.clearMessages();
        });
        flushEdt(10);

        assertTrue(inProgressRightAfterStart.get(),
                "large cached restore must yield across EDT ticks via chunked rendering");
        AtomicInteger countAfterCancel = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(panel.isLoadRenderInProgressForTest());
            countAfterCancel.set(panel.getMessagesContainer().getComponentCount());
        });
        assertEquals(0, countAfterCancel.get(),
                "clearMessages during chunked restore must cancel remaining chunks cleanly");
    }

    @Test
    void cacheAndRestorePreservesStartupCardPermissionLabelAndExpandedCombinedActivity() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.startupCard().setBanner("pi v1.0");
            panel.settleStartupCard();
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.tool_call)
                    .text("tool body")
                    .rawText("tool body")
                    .messageId("t-1")
                    .toolTitle("Search files")
                    .build());
            panel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.agent_thought_chunk)
                    .text("thought body")
                    .rawText("thought body")
                    .toolTitle("Thinking")
                    .build());
            panel.addMessage(msg(MessageType.agent_message_chunk, "Final answer", "a-1"));
            panel.addPermissionResult("Allowed once", true, null);
        });
        flushEdt(10);

        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof MessageBubble b && Boolean.TRUE.equals(b.getClientProperty("nb-complete.combined"))) {
                    b.setCompositeExpanded(true);
                }
            }
            assertTrue(panel.cacheCurrentThread(1L));
            panel.setSessionId("s2");
            panel.clearMessages();
        });
        flushEdt(4);

        SwingUtilities.invokeAndWait(() -> assertTrue(panel.restoreCachedThread("s1", 1L)));
        awaitRestoreDone();

        AtomicBoolean foundStartupBanner = new AtomicBoolean(false);
        AtomicBoolean foundPermissionLabel = new AtomicBoolean(false);
        AtomicBoolean combinedExpanded = new AtomicBoolean(false);
        SwingUtilities.invokeAndWait(() -> {
            for (Component c : panel.getMessagesContainer().getComponents()) {
                if (c instanceof StartupInfoBubble card) {
                    if (collectLabelTexts(card).stream().anyMatch(t -> t.contains("pi v1.0"))) {
                        foundStartupBanner.set(true);
                    }
                } else if (c instanceof MessageBubble b
                        && Boolean.TRUE.equals(b.getClientProperty("nb-complete.combined"))) {
                    combinedExpanded.set(b.isCompositeExpanded());
                } else if (c instanceof Container container) {
                    JLabel perm = findPermissionLabel(container);
                    if (perm != null && Boolean.TRUE.equals(perm.getClientProperty("permission.allowed"))
                            && "Allowed once".equals(perm.getText())) {
                        foundPermissionLabel.set(true);
                    }
                }
            }
        });

        assertTrue(foundStartupBanner.get(), "StartupInfoBubble banner must survive cached round-trip");
        assertTrue(foundPermissionLabel.get(), "permission result label must survive cached round-trip");
        assertTrue(combinedExpanded.get(), "expanded combined activity state must survive cached round-trip");
    }

    @Test
    void doesNotCacheWhenPendingLoadBufferOrMessageQueueIsNonEmpty() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.setSessionId("s1");
            panel.addMessage(msg(MessageType.user_message_chunk, "Settled message", "u-1"));
        });
        flushEdt(6);

        SwingUtilities.invokeAndWait(() -> {
            // Enqueue a live message that has not drained yet.
            panel.addMessage(msg(MessageType.agent_message_chunk, "Not yet drained", "a-2"));
            assertFalse(panel.cacheCurrentThread(1L),
                    "non-empty messageQueue must prevent caching incomplete thread");
        });
        flushEdt(6);

        SwingUtilities.invokeAndWait(() -> assertTrue(panel.cacheCurrentThread(1L),
                "once queue drains, caching must succeed"));
    }

    @Test
    void corruptCompressedPayloadDoesNotBlankContainerAndFiresFailureHandler() throws Exception {
        SessionThreadCache cache = new SessionThreadCache(
                clock::get, TimingConstants.SESSION_PANEL_CACHE_TTL_MS, 5);
        cache.putCompressedForTest("s1", new byte[]{1, 2, 3, 4}, 1L);
        AtomicReference<String> failedSession = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            panel.setThreadCacheForTest(cache);
            panel.setCachedRestoreFailureHandler(failedSession::set);
            panel.setSessionId("s2");
            panel.addMessage(msg(MessageType.user_message_chunk, "Keep visible until decode succeeds", "u-2"));
        });
        flushEdt(6);

        AtomicInteger countBefore = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            countBefore.set(panel.getMessagesContainer().getComponentCount());
            assertTrue(panel.restoreCachedThread("s1", 1L));
        });
        await().atMost(5, TimeUnit.SECONDS).until(() -> "s1".equals(failedSession.get()));
        flushEdt(4);

        AtomicInteger countAfter = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(panel.isLoadRenderInProgressForTest());
            countAfter.set(panel.getMessagesContainer().getComponentCount());
        });
        assertTrue(countBefore.get() > 0);
        assertEquals(countBefore.get(), countAfter.get(),
                "failed async decode must not wipe container before fallback load runs");
    }

    private static List<String> collectLabelTexts(Container root) {
        List<String> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (c instanceof JLabel lbl && lbl.getText() != null) {
                out.add(lbl.getText());
            } else if (c instanceof Container child) {
                out.addAll(collectLabelTexts(child));
            }
        }
        return out;
    }

    private static JLabel findPermissionLabel(Container root) {
        for (Component c : root.getComponents()) {
            if (c instanceof JLabel lbl && lbl.getClientProperty("permission.allowed") != null) {
                return lbl;
            } else if (c instanceof Container child) {
                JLabel found = findPermissionLabel(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void awaitRestoreDone() throws Exception {
        await().atMost(5, TimeUnit.SECONDS).until(() -> !panel.isLoadRenderInProgressForTest());
        flushEdt(4);
    }

    private static ProcessedMessage msg(MessageType type, String text, String id) {
        return new ProcessedMessage.Builder()
                .messageType(type)
                .text(text)
                .messageId(id)
                .rawText(text)
                .build();
    }

    private static JScrollPane findScrollPane(Component root) {
        if (root instanceof JScrollPane sp) {
            return sp;
        }
        if (root instanceof java.awt.Container c) {
            for (Component child : c.getComponents()) {
                JScrollPane found = findScrollPane(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void flushEdt(int rounds) throws Exception {
        for (int i = 0; i < rounds; i++) {
            SwingUtilities.invokeAndWait(() -> { });
        }
    }
}
