package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleToolPane;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;

/**
 * Owns the short-lived per-session thread cache and restores cached threads in chunks.
 */
final class CachedThreadRestorer {

    interface Host {
        JPanel messagesContainer();

        boolean isDisplayable();

        String currentSessionId();

        boolean canCacheCurrentThread();

        void prepareForCacheCapture();

        void beginRestore(String sessionId);

        void restoreFailed();

        void swapContainerForCachedRestore();

        void restoreEntry(SessionThreadCache.CachedEntry entry);

        void finishRestoredView(String sessionId);

        void cancelRestoreView();
    }

    private static final Logger LOG = Logger.from(CachedThreadRestorer.class);
    private static final int THREAD_CACHE_SWEEP_MS = 60_000;

    private final Host host;
    private final PermissionResultView permissionView;
    private SessionThreadCache threadCache = new SessionThreadCache();
    private final Timer sweepTimer;
    private long cachedRestoreGeneration;
    private boolean cachedRestoreInFlight;
    private Consumer<String> cachedRestoreFailureHandler;

    CachedThreadRestorer(Host host, PermissionResultView permissionView) {
        this.host = host;
        this.permissionView = permissionView;
        sweepTimer = new Timer(THREAD_CACHE_SWEEP_MS, e -> {
            threadCache.evictExpired();
            if (threadCache.isEmpty()) {
                ((Timer) e.getSource()).stop();
            }
        });
        sweepTimer.setRepeats(true);
    }

    void setFailureHandler(Consumer<String> handler) {
        this.cachedRestoreFailureHandler = handler;
    }

    void setCacheForTest(SessionThreadCache cache) {
        this.threadCache = cache;
    }

    void onAddNotify() {
        if (!threadCache.isEmpty() && !sweepTimer.isRunning()) {
            sweepTimer.start();
        }
    }

    void onRemoveNotify() {
        sweepTimer.stop();
        threadCache.clear();
        cancelRestoreIfInFlight();
    }

    void resetRestoreState() {
        cachedRestoreGeneration++;
        cachedRestoreInFlight = false;
    }

    /**
     * Captures and GZIP-compresses the current session's messages into the 4-minute thread
     * cache so switching back avoids a full {@code session/load} replay without retaining
     * Swing components or decoded image rasters in memory. EDT only.
     */
    boolean cacheCurrentThread(long serverGeneration) {
        if (!host.canCacheCurrentThread()) {
            return false;
        }
        Component[] initial = host.messagesContainer().getComponents();
        if (!ChatThreadPanel.hasCacheableChatContent(initial)) {
            return false;
        }
        host.prepareForCacheCapture();
        Component[] content = host.messagesContainer().getComponents();
        if (!ChatThreadPanel.hasCacheableChatContent(content)) {
            return false;
        }
        List<SessionThreadCache.CachedEntry> entries = captureThreadEntries(content);
        if (entries.isEmpty()) {
            return false;
        }
        boolean stored = threadCache.put(host.currentSessionId(),
                new SessionThreadCache.ThreadSnapshot(entries), serverGeneration);
        if (stored && host.isDisplayable() && !sweepTimer.isRunning()) {
            sweepTimer.start();
        }
        return stored;
    }

    /** Returns {@code true} when an unexpired cached thread exists for the session and generation. */
    boolean hasCachedThread(String sessionId, long serverGeneration) {
        boolean valid = threadCache.hasValid(sessionId, serverGeneration);
        if (threadCache.isEmpty()) {
            sweepTimer.stop();
        }
        return valid;
    }

    /**
     * Decompresses a cached session's message snapshot off-EDT, rebuilds its bubbles in chunks
     * with deferred assistant HTML rendering, and scrolls to the bottom of the thread. EDT only.
     */
    boolean restoreCachedThread(String sessionId, long serverGeneration) {
        SessionThreadCache.TakenEntry taken = threadCache.takeRaw(sessionId, serverGeneration);
        if (taken == null) {
            if (threadCache.isEmpty()) {
                sweepTimer.stop();
            }
            return false;
        }
        if (threadCache.isEmpty()) {
            sweepTimer.stop();
        }

        long restoreGen = ++cachedRestoreGeneration;
        cachedRestoreInFlight = true;
        host.beginRestore(sessionId);

        if (taken.pendingSnapshot() != null) {
            host.swapContainerForCachedRestore();
            renderRestoredInChunks(taken.pendingSnapshot().entries(), sessionId, restoreGen);
        } else {
            threadCache.decodeAsync(taken.compressedPayload()).whenComplete((snapshot, ex) ->
                    SwingUtilities.invokeLater(() -> {
                        if (restoreGen != cachedRestoreGeneration) {
                            return;
                        }
                        if (ex != null || snapshot == null) {
                            cachedRestoreInFlight = false;
                            host.restoreFailed();
                            Consumer<String> failureHandler = cachedRestoreFailureHandler;
                            if (failureHandler != null) {
                                failureHandler.accept(sessionId);
                            }
                            return;
                        }
                        host.swapContainerForCachedRestore();
                        renderRestoredInChunks(snapshot.entries(), sessionId, restoreGen);
                    }));
        }
        return true;
    }

    private void renderRestoredInChunks(List<SessionThreadCache.CachedEntry> entries,
                                        String sessionId,
                                        long restoreGen) {
        if (restoreGen != cachedRestoreGeneration) {
            return;
        }
        final int[] offset = {0};
        final Runnable[] chunk = new Runnable[1];
        chunk[0] = () -> {
            if (restoreGen != cachedRestoreGeneration) {
                return;
            }
            int end = Math.min(offset[0] + SessionReplayCoordinator.LOAD_RENDER_BATCH_SIZE, entries.size());
            for (; offset[0] < end; offset[0]++) {
                try {
                    host.restoreEntry(entries.get(offset[0]));
                } catch (Exception ex) {
                    LOG.warn("Error restoring cached entry: {0}", ExceptionUtils.getMessage(ex));
                }
            }
            if (offset[0] < entries.size()) {
                SwingUtilities.invokeLater(chunk[0]);
            } else {
                finishCachedRestore(sessionId);
            }
        };
        chunk[0].run();
    }

    private void finishCachedRestore(String sessionId) {
        cachedRestoreInFlight = false;
        permissionView.mergeAdjacent();
        host.finishRestoredView(sessionId);
    }

    void cancelRestoreIfInFlight() {
        cachedRestoreGeneration++;
        if (cachedRestoreInFlight) {
            cachedRestoreInFlight = false;
            host.cancelRestoreView();
        }
    }

    @SuppressWarnings("unchecked")
    private List<SessionThreadCache.CachedEntry> captureThreadEntries(Component[] components) {
        List<SessionThreadCache.CachedEntry> entries = new ArrayList<>(components.length);
        for (Component c : components) {
            if (c instanceof StartupInfoBubble card) {
                entries.add(SessionThreadCache.CachedEntry.startupCard(card.toSnapshot()));
            } else if (c instanceof MessageBubble bubble) {
                List<CollapsibleToolPane.ToolSegment> segments =
                        (List<CollapsibleToolPane.ToolSegment>) bubble.getClientProperty("nb-complete.segments");
                if (segments != null && !segments.isEmpty()) {
                    entries.add(SessionThreadCache.CachedEntry.combinedActivity(
                            segments, bubble.isCompositeExpanded()));
                } else {
                    entries.add(SessionThreadCache.CachedEntry.message(
                            bubble.getMessageType(),
                            bubble.getRawText(),
                            bubble.getMessageId(),
                            bubble.isGeneratedMessageId(),
                            bubble.getToolTitle(),
                            bubble.getSeverity()));
                }
            } else {
                PermissionResultView.PermissionSnapshot perm = permissionView.snapshot(c);
                if (perm != null) {
                    entries.add(SessionThreadCache.CachedEntry.permission(
                            perm.text(), perm.allowed(), perm.count()));
                }
            }
        }
        return entries;
    }

    /** Evicts a single session from the thread cache (e.g. on explicit reload). EDT only. */
    void evictCachedThread(String sessionId) {
        threadCache.evict(sessionId);
        if (threadCache.isEmpty()) {
            sweepTimer.stop();
        }
    }

    /** Clears all cached session threads. EDT only. */
    void clearCachedThreads() {
        threadCache.clear();
        sweepTimer.stop();
    }
}
