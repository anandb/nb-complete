package github.anandb.netbeans.ui.components.chat;



import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Point;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.ui.TestUiUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link ViewportBubbleFinalizer} keeps deferred reloaded assistant bubbles as plain
 * text while off-screen or briefly scrolled past, and materializes them to HTML once continuously
 * visible in the viewport for the dwell window.
 */
class ViewportBubbleFinalizerTest {

    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    @BeforeEach
    void setUp() {
        TestUiUtils.setupTestUIManager();
    }

    @Test
    void offScreenBubbleStaysDeferredUntilScrolledIntoViewportAndDwelled() throws Exception {
        AtomicLong clock = new AtomicLong(10 * SECOND);
        AtomicBoolean showing = new AtomicBoolean(true);
        Harness h = createHarness(clock, 1_000L, showing);

        MessageBubble topBubble = deferredBubble("top-1", "**Top answer** with `code`");
        MessageBubble bottomBubble = deferredBubble("bot-1", "**Bottom answer** with `code`");

        SwingUtilities.invokeAndWait(() -> {
            topBubble.setBounds(0, 0, 380, 80);
            bottomBubble.setBounds(0, 600, 380, 80);
            h.container.add(topBubble);
            h.container.add(bottomBubble);
            h.finalizer.track(topBubble);
            h.finalizer.track(bottomBubble);
            h.finalizer.recheck();
        });

        // At t = 0: both still deferred, timer armed for topBubble.
        assertState(topBubble, true, 0);
        assertState(bottomBubble, true, 0);
        assertTrue(onEdt(h.finalizer::isTimerRunning));
        assertEquals(2, onEdt(h.finalizer::pendingCount));

        // At t = 500 ms: still deferred (dwell not yet reached).
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(500));
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        assertState(topBubble, true, 0);
        assertState(bottomBubble, true, 0);

        // At t = 1,000 ms: topBubble materializes; off-screen bottomBubble stays deferred.
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(500));
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        awaitMaterialized(topBubble);
        assertState(topBubble, false, 1);
        assertState(bottomBubble, true, 0);
        assertEquals(1, onEdt(h.finalizer::pendingCount));
        assertFalse(onEdt(h.finalizer::isTimerRunning), "no remaining visible pending bubbles");

        // Scroll bottomBubble into view: starts its 1-second dwell, still deferred initially.
        SwingUtilities.invokeAndWait(() -> {
            h.scrollPane.getViewport().setViewPosition(new Point(0, 550));
            h.finalizer.recheck();
        });
        assertState(bottomBubble, true, 0);
        assertTrue(onEdt(h.finalizer::isTimerRunning));

        // After 1 second in view: bottomBubble materializes and finalizer becomes idle.
        clock.addAndGet(SECOND);
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        awaitMaterialized(bottomBubble);
        assertState(bottomBubble, false, 1);
        assertEquals(0, onEdt(h.finalizer::pendingCount));
        assertFalse(onEdt(h.finalizer::isTimerRunning));
    }

    @Test
    void scrollingAwayBeforeOneSecondResetsDwell() throws Exception {
        AtomicLong clock = new AtomicLong(10 * SECOND);
        Harness h = createHarness(clock, 1_000L, new AtomicBoolean(true));
        MessageBubble bubble = deferredBubble("b1", "**Scroll test**");

        SwingUtilities.invokeAndWait(() -> {
            bubble.setBounds(0, 0, 380, 80);
            h.container.add(bubble);
            h.finalizer.track(bubble);
            h.finalizer.recheck();
        });

        // Visible for 800 ms, then scrolled out of viewport.
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(800));
        SwingUtilities.invokeAndWait(() -> {
            h.scrollPane.getViewport().setViewPosition(new Point(0, 400));
            h.finalizer.recheck();
        });
        assertState(bubble, true, 0);

        // Scrolled back into view 100 ms later; dwell timer must restart from zero.
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        SwingUtilities.invokeAndWait(() -> {
            h.scrollPane.getViewport().setViewPosition(new Point(0, 0));
            h.finalizer.recheck();
        });
        // 600 ms after returning (1,500 ms total, but only 600 ms continuous): still deferred.
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(600));
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        assertState(bubble, true, 0);

        // 400 ms more (1,000 ms continuous since returning): now materializes.
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(400));
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        awaitMaterialized(bubble);
        assertState(bubble, false, 1);
    }

    @Test
    void notShowingAndClearDoNotFinalizeOrLeaveTimerRunning() throws Exception {
        AtomicLong clock = new AtomicLong(10 * SECOND);
        AtomicBoolean showing = new AtomicBoolean(false);
        Harness h = createHarness(clock, 1_000L, showing);
        MessageBubble bubble = deferredBubble("b2", "**Hidden panel**");

        SwingUtilities.invokeAndWait(() -> {
            bubble.setBounds(0, 0, 380, 80);
            h.container.add(bubble);
            h.finalizer.track(bubble);
            h.finalizer.recheck();
        });
        clock.addAndGet(5 * SECOND);
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        assertState(bubble, true, 0);
        assertFalse(onEdt(h.finalizer::isTimerRunning));

        showing.set(true);
        SwingUtilities.invokeAndWait(h.finalizer::recheck);
        assertTrue(onEdt(h.finalizer::isTimerRunning));

        SwingUtilities.invokeAndWait(h.finalizer::clear);
        assertFalse(onEdt(h.finalizer::isTimerRunning));
        assertEquals(0, onEdt(h.finalizer::pendingCount));
        assertState(bubble, true, 0);
    }

    private record Harness(JPanel container, JScrollPane scrollPane, ViewportBubbleFinalizer finalizer) { }

    private static Harness createHarness(AtomicLong clock, long dwellMs, AtomicBoolean showing) throws Exception {
        AtomicReference<Harness> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel container = new JPanel(null);
            container.setPreferredSize(new Dimension(400, 1_000));
            container.setSize(400, 1_000);
            JScrollPane scrollPane = new JScrollPane(container);
            scrollPane.setSize(400, 200);
            scrollPane.getViewport().setExtentSize(new Dimension(400, 200));
            scrollPane.getViewport().setViewSize(new Dimension(400, 1_000));
            scrollPane.getViewport().setViewPosition(new Point(0, 0));
            JLayeredPane layered = new JLayeredPane();
            ScrollController scrollController = new ScrollController(scrollPane, container, layered);
            ViewportBubbleFinalizer finalizer = new ViewportBubbleFinalizer(
                    scrollPane.getViewport(), container, scrollController, () -> false,
                    clock::get, dwellMs, showing::get);
            ref.set(new Harness(container, scrollPane, finalizer));
        });
        return ref.get();
    }

    private static MessageBubble deferredBubble(String id, String text) throws Exception {
        AtomicReference<MessageBubble> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new MessageBubble(
                MessageType.agent_message_chunk, text, id, null,
                MessageBubble.AvatarPosition.NONE, false, "sess-1", null, true)));
        return ref.get();
    }

    private static void awaitMaterialized(MessageBubble bubble) {
        Awaitility.await().atMost(5, TimeUnit.SECONDS).until(() -> !onEdt(bubble::isHtmlDeferred));
    }

    private static void assertState(MessageBubble bubble, boolean expectedDeferred, int expectedHtmlPanes)
            throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(expectedDeferred, bubble.isHtmlDeferred(), "deferred state mismatch");
            assertFalse(bubble.isStreaming(), "deferred bubble must not report streaming");
            assertEquals(expectedHtmlPanes, countHtmlPanes(bubble), "FitEditorPane count mismatch");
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

    private static <T> T onEdt(Supplier<T> supplier) throws Exception {
        AtomicReference<T> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(supplier.get()));
        return ref.get();
    }
}
