package github.anandb.netbeans.ui.components.chat;


import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.messagebubble.BubbleContentRenderer;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import javax.swing.JPanel;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Defers HTML/Markdown finalization of reloaded assistant bubbles until each bubble has remained
 * continuously visible inside the chat viewport for {@link #DEFAULT_DWELL_MS} milliseconds.
 *
 * <p>Uses a single shared one-shot Swing {@link Timer} scheduled for the earliest pending dwell
 * deadline. Bubbles that scroll out of the viewport before reaching the dwell threshold have their
 * timer reset so fast scrolling past old history never pays HTML layout cost.</p>
 */
final class ViewportBubbleFinalizer {

    /** Continuous viewport visibility required before finalizing a deferred assistant bubble. */
    static final long DEFAULT_DWELL_MS = 1_000L;

    private final JViewport viewport;
    private final JPanel messagesContainer;
    private final ScrollController scrollController;
    private final BooleanSupplier expandedSupplier;
    private final LongSupplier nanoClock;
    private BooleanSupplier showingCheck;
    private long dwellNanos;

    private final Set<MessageBubble> pending = new LinkedHashSet<>();
    private final Map<MessageBubble, Long> visibleSinceNanos = new HashMap<>();
    private final Set<MessageBubble> warming = new HashSet<>();
    private final Timer dwellTimer;

    /** Incremented on clear so in-flight background markdown warm callbacks are dropped. */
    private long generation;

    ViewportBubbleFinalizer(JViewport viewport, JPanel messagesContainer,
                            ScrollController scrollController, BooleanSupplier expandedSupplier) {
        this(viewport, messagesContainer, scrollController, expandedSupplier,
                System::nanoTime, DEFAULT_DWELL_MS, messagesContainer::isShowing);
    }

    ViewportBubbleFinalizer(JViewport viewport, JPanel messagesContainer,
                            ScrollController scrollController, BooleanSupplier expandedSupplier,
                            LongSupplier nanoClock, long dwellMs, BooleanSupplier showingCheck) {
        this.viewport = viewport;
        this.messagesContainer = messagesContainer;
        this.scrollController = scrollController;
        this.expandedSupplier = expandedSupplier;
        this.nanoClock = nanoClock;
        this.dwellNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, dwellMs));
        this.showingCheck = showingCheck;

        this.dwellTimer = new Timer((int) Math.max(1L, Math.min(dwellMs, Integer.MAX_VALUE)),
                e -> recheck());
        this.dwellTimer.setRepeats(false);

        this.viewport.addChangeListener(e -> {
            if (!pending.isEmpty()) {
                recheck();
            }
        });
    }

    /** Registers a deferred assistant bubble to be finalized once visible for the dwell window. */
    void track(MessageBubble bubble) {
        if (bubble == null || !bubble.isHtmlDeferred()) {
            return;
        }
        pending.add(bubble);
    }

    /** Evaluates current viewport visibility, finalizes due bubbles, and arms the shared timer. */
    void recheck() {
        if (pending.isEmpty()) {
            stopTimer();
            return;
        }
        pruneDetachedOrFinalized();
        if (pending.isEmpty()) {
            stopTimer();
            return;
        }
        if (!showingCheck.getAsBoolean()) {
            stopTimer();
            return;
        }
        Rectangle viewRect = viewport.getViewRect();
        if (viewRect.width <= 0 || viewRect.height <= 0) {
            stopTimer();
            return;
        }

        long now = nanoClock.getAsLong();
        List<MessageBubble> due = new ArrayList<>();
        long earliestRemainingNanos = Long.MAX_VALUE;

        for (MessageBubble bubble : pending) {
            if (warming.contains(bubble)) {
                continue;
            }
            boolean visibleInViewport = bubble.isVisible() && viewRect.intersects(bubble.getBounds());
            if (!visibleInViewport) {
                visibleSinceNanos.remove(bubble);
                continue;
            }
            long since = visibleSinceNanos.computeIfAbsent(bubble, k -> now);
            long elapsed = Math.max(0L, now - since);
            if (elapsed >= dwellNanos) {
                due.add(bubble);
            } else {
                earliestRemainingNanos = Math.min(earliestRemainingNanos, dwellNanos - elapsed);
            }
        }

        if (!due.isEmpty()) {
            finalizeDue(due);
        }

        if (earliestRemainingNanos < Long.MAX_VALUE) {
            int delayMs = (int) Math.max(1L,
                    Math.min(TimeUnit.NANOSECONDS.toMillis(earliestRemainingNanos) + 1L, Integer.MAX_VALUE));
            dwellTimer.stop();
            dwellTimer.setInitialDelay(delayMs);
            dwellTimer.start();
        } else {
            dwellTimer.stop();
        }
    }

    /** Stops the timer and resets visibility dwell timestamps while retaining pending bubbles. */
    void stopTimer() {
        dwellTimer.stop();
        visibleSinceNanos.clear();
    }

    /** Clears all tracked bubbles, stops the timer, and invalidates any in-flight warm tasks. */
    void clear() {
        generation++;
        dwellTimer.stop();
        pending.clear();
        visibleSinceNanos.clear();
        warming.clear();
    }

    /** Test seam: overrides the visibility dwell duration. */
    void setDwellMsForTest(long dwellMs) {
        this.dwellNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, dwellMs));
    }

    /** Test seam: overrides {@code isShowing()} so headless tests can drive viewport dwell. */
    void setShowingCheckForTest(BooleanSupplier showingCheck) {
        this.showingCheck = showingCheck;
    }

    /** Test seam: number of assistant bubbles still awaiting HTML finalization. */
    int pendingCount() {
        return pending.size();
    }

    /** Test seam: whether the shared dwell timer is currently running. */
    boolean isTimerRunning() {
        return dwellTimer.isRunning();
    }

    private void pruneDetachedOrFinalized() {
        Iterator<MessageBubble> it = pending.iterator();
        while (it.hasNext()) {
            MessageBubble bubble = it.next();
            if (!bubble.isHtmlDeferred() || bubble.getParent() != messagesContainer) {
                it.remove();
                visibleSinceNanos.remove(bubble);
                warming.remove(bubble);
            }
        }
    }

    private void finalizeDue(List<MessageBubble> due) {
        long gen = generation;
        List<String> texts = new ArrayList<>(due.size());
        for (MessageBubble bubble : due) {
            warming.add(bubble);
            String raw = bubble.getRawText();
            if (raw != null && !raw.isEmpty()) {
                texts.add(raw);
            }
        }
        if (texts.isEmpty()) {
            applyMaterialized(gen, due);
            return;
        }
        BubbleContentRenderer.warmAsync(texts)
                .whenComplete((r, ex) -> SwingUtilities.invokeLater(() -> applyMaterialized(gen, due)));
    }

    private void applyMaterialized(long gen, List<MessageBubble> due) {
        for (MessageBubble bubble : due) {
            warming.remove(bubble);
        }
        if (gen != generation) {
            return;
        }

        boolean wasAtBottom = scrollController.isAtBottom();
        Point viewPos = viewport.getViewPosition();
        int viewTopY = viewPos.y;
        boolean expanded = expandedSupplier.getAsBoolean();

        Map<MessageBubble, Integer> beforeHeightsAboveTop = new HashMap<>();
        boolean materializedAny = false;

        for (MessageBubble bubble : due) {
            if (!pending.remove(bubble)) {
                continue;
            }
            visibleSinceNanos.remove(bubble);
            if (!bubble.isHtmlDeferred() || bubble.getParent() != messagesContainer) {
                continue;
            }
            if (bubble.getY() < viewTopY) {
                beforeHeightsAboveTop.put(bubble, bubble.getHeight());
            }
            bubble.materializeHtml(expanded);
            materializedAny = true;
        }

        if (materializedAny) {
            messagesContainer.revalidate();
            messagesContainer.validate();
            if (wasAtBottom) {
                scrollController.scrollToBottom(true);
            } else if (!beforeHeightsAboveTop.isEmpty()) {
                int deltaY = 0;
                for (Map.Entry<MessageBubble, Integer> entry : beforeHeightsAboveTop.entrySet()) {
                    deltaY += entry.getKey().getHeight() - entry.getValue();
                }
                if (deltaY != 0) {
                    int maxY = Math.max(0, messagesContainer.getHeight() - viewport.getExtentSize().height);
                    int newY = Math.max(0, Math.min(viewTopY + deltaY, maxY));
                    viewport.setViewPosition(new Point(viewPos.x, newY));
                }
            }
            messagesContainer.repaint();
        }

        recheck();
    }
}
