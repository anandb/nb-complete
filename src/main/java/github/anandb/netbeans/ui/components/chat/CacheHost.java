package github.anandb.netbeans.ui.components.chat;


import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.ui.common.ScrollablePanel;

/**
 * Adapts panel state and rendering for {@link CachedThreadRestorer}.
 */
final class CacheHost implements CachedThreadRestorer.Host {

    private final ChatThreadPanel panel;
    private final SessionReplayCoordinator replayCoordinator;
    private final MessageEntryRenderer renderer;
    private final QueuedMessageTracker queuedMessages;

    CacheHost(ChatThreadPanel panel,
              SessionReplayCoordinator replayCoordinator,
              MessageEntryRenderer renderer,
              QueuedMessageTracker queuedMessages) {
        this.panel = panel;
        this.replayCoordinator = replayCoordinator;
        this.renderer = renderer;
        this.queuedMessages = queuedMessages;
    }

    @Override
    public JPanel messagesContainer() {
        return panel.getMessagesContainer();
    }

    @Override
    public boolean isDisplayable() {
        return panel.isDisplayable();
    }

    @Override
    public String currentSessionId() {
        return panel.getCurrentSessionId();
    }

    @Override
    public boolean canCacheCurrentThread() {
        if (panel.getCurrentSessionId() == null || replayCoordinator.isSessionLoading()
                || replayCoordinator.isLoadRenderInProgress()
                || !panel.isMessageQueueEmpty() || replayCoordinator.hasPendingBuffers()
                || !queuedMessages.isEmpty()) {
            return false;
        }
        return !Boolean.TRUE.equals(panel.getMessagesContainer().getClientProperty(
                ScrollablePanel.TRACK_HEIGHT_IF_SHORTER));
    }

    @Override
    public void prepareForCacheCapture() {
        panel.stopStreaming();
        panel.cleanupStreaming();
        panel.stopFlushTimer();
    }

    @Override
    public void beginRestore(String sessionId) {
        panel.stopFlushTimer();
        panel.cleanupStreaming();
        panel.clearMessageQueue();
        panel.stopStreaming();
        replayCoordinator.startCachedRestore();
        panel.setSessionId(sessionId);
    }

    @Override
    public void restoreFailed() {
        panel.setBatchMode(false);
        replayCoordinator.failCachedRestore();
        panel.hideLoadingBar();
    }

    @Override
    public void swapContainerForCachedRestore() {
        replayCoordinator.clearBuffers();
        panel.clearViewportBubbleFinalizer();
        panel.setBatchMode(true);
        renderer.resetFollowStreamBottom();
        panel.clearOnboardingStash();
        queuedMessages.discard();
        renderer.resetLastUserTimestamp();

        JPanel container = panel.getMessagesContainer();
        container.removeAll();
        container.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
        panel.unfixAllMouseWheel();

        renderer.clearStartupCard();
        replayCoordinator.clearCachedMessages();
    }

    @Override
    public void restoreEntry(SessionThreadCache.CachedEntry entry) {
        renderer.restoreCachedEntry(entry);
    }

    @Override
    public void finishRestoredView(String sessionId) {
        JPanel container = panel.getMessagesContainer();
        TypeFilterApplier.applyVisibilityNow(container);
        panel.setBatchMode(false);
        if (!panel.isKeepOlderMessages()) {
            panel.trimMessages();
        }
        // Restored snapshots are trimmed/partial views, not a full server replay:
        // drop generated IDs added during reconstruction so onSessionLoaded ->
        // flushSessionBuffer -> retainActivePins never prunes stored pins.
        replayCoordinator.removeSeen(sessionId);
        panel.hideLoadingBar();
        container.revalidate();
        container.repaint();
        panel.scrollToBottom(true);
        replayCoordinator.finishCachedRestore();
        SwingUtilities.invokeLater(panel::recheckViewportFinalizer);
        panel.drainMessageQueueIfIdle();
    }

    @Override
    public void cancelRestoreView() {
        panel.setBatchMode(false);
        replayCoordinator.cancelCachedRestore();
    }
}
