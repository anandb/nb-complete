package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.common.UIUtils;

import github.anandb.netbeans.ui.components.messagebubble.BubbleContentRenderer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.contract.PinnedMessageControl;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageTransformer;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.ToolDataExtractor;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.common.ScrollablePanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Buffers session replay while loading, drains it in bounded EDT chunks, and cleans
 * up stored pins afterwards.
 */
final class SessionReplayCoordinator {

    interface Host {
        String ensureCurrentSessionId();

        String currentSessionId();

        SessionLoadBuffer createLoadBuffer(String sessionId, Consumer<String> onSeen);

        List<Message> tailWithPinned(List<Message> messages);

        void setBatchMode(boolean batch);

        void resetCacheRestore();

        void stopFlushTimer();

        void restartFlushTimer();

        StartupInfoBubble currentStartupCard();

        void addStartupInfoBubble(String text, boolean wasAtBottom);

        void renderCompactionEntry(ProcessedMessage pm);

        void processMessageSections(ProcessedMessage pm, String text, String role,
                boolean wasAtBottom, boolean replayRender);

        void addSingleBubble(MessageType type, String text, String messageId, String toolTitle,
                boolean streaming, boolean wasAtBottom, Level severity);

        void trimMessages();

        void removeBlankBubbles(int recentTurns, boolean wasAtBottom);

        void assignMissingMessageIds();

        void drainMessageQueueIfIdle();

        void stopStreaming();

        void cleanupStreaming();

        void resetLastUserTimestamp();
    }

    private static final Logger LOG = Logger.from(SessionReplayCoordinator.class);
    static final int LOAD_RENDER_BATCH_SIZE = 4;
    private static final int RECENT_TURNS = 4;

    private final Host host;
    private final JPanel messagesContainer;
    private final SessionLoadingBar loadingBar;
    private final ScrollController scrollController;
    private final ViewportBubbleFinalizer viewportBubbleFinalizer;
    private final MessageTransformer messageTransformer;

    private final Map<String, SessionLoadBuffer> pendingBuffersBySession = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> seenMessageIdsBySession = new ConcurrentHashMap<>();
    private volatile boolean sessionLoading;
    private volatile boolean loadRenderInProgress;
    private transient volatile List<Message> cachedMessages;

    SessionReplayCoordinator(Host host,
                             JPanel messagesContainer,
                             SessionLoadingBar loadingBar,
                             ScrollController scrollController,
                             ViewportBubbleFinalizer viewportBubbleFinalizer,
                             MessageTransformer messageTransformer) {
        this.host = host;
        this.messagesContainer = messagesContainer;
        this.loadingBar = loadingBar;
        this.scrollController = scrollController;
        this.viewportBubbleFinalizer = viewportBubbleFinalizer;
        this.messageTransformer = messageTransformer;
    }

    boolean isSessionLoading() {
        return sessionLoading;
    }

    boolean isLoadRenderInProgress() {
        return loadRenderInProgress;
    }

    boolean hasPendingBuffers() {
        return !pendingBuffersBySession.isEmpty();
    }

    List<Message> cachedMessages() {
        return cachedMessages;
    }

    void clearCachedMessages() {
        cachedMessages = null;
    }

    void clearBuffers() {
        pendingBuffersBySession.clear();
        seenMessageIdsBySession.clear();
    }

    void removeSeen(String sessionId) {
        seenMessageIdsBySession.remove(sessionId);
    }

    void recordSeen(String sessionId, String messageId) {
        if (sessionId == null || messageId == null) {
            return;
        }
        seenMessageIdsBySession.computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet())
                .add(messageId);
    }

    void setSessionLoading(boolean loading) {
        sessionLoading = loading;
        Runnable update = () -> {
            if (loading) {
                loadingBar.showBuffering();
            } else if (!loadRenderInProgress) {
                loadingBar.hideBar();
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    void setSessionProgress(int percent) {
        SwingUtilities.invokeLater(() -> loadingBar.setProgress(percent));
    }

    void startCachedRestore() {
        loadRenderInProgress = true;
        sessionLoading = false;
    }

    void finishCachedRestore() {
        loadRenderInProgress = false;
    }

    void failCachedRestore() {
        loadRenderInProgress = false;
    }

    void cancelCachedRestore() {
        loadRenderInProgress = false;
    }

    /**
     * Buffers a message while a session load is in progress.
     *
     * @return true when the message was buffered, false when normal draining should run
     */
    boolean bufferMessageIfLoading(ProcessedMessage pm) {
        if (!sessionLoading) {
            return false;
        }
        String sid = host.ensureCurrentSessionId();
        if (sid != null) {
            SessionLoadBuffer buffer = pendingBuffersBySession.computeIfAbsent(sid,
                    id -> host.createLoadBuffer(id, seen -> recordSeen(id, seen)));
            buffer.offer(pm);
            int tokens = buffer.totalTokens();
            if (SwingUtilities.isEventDispatchThread()) {
                loadingBar.updateBufferedTokens(tokens);
            } else {
                SwingUtilities.invokeLater(() -> loadingBar.updateBufferedTokens(tokens));
            }
            return true;
        }
        LOG.warn("sessionLoading=true, but sessionId is null — falling through to unbuffered path");
        return false;
    }

    /** Flush buffered messages and clean stale pins. Runs for both streaming + history-load paths. */
    void flushSessionBuffer() {
        String sid = host.ensureCurrentSessionId();
        if (sid == null) {
            LOG.warn("flushSessionBuffer: sessionId is null, cannot flush buffer");
            return;
        }

        sessionLoading = false;
        SessionLoadBuffer buffer = pendingBuffersBySession.remove(sid);
        SessionLoadBuffer.DrainResult drained = buffer != null ? buffer.drain() : null;
        if (drained != null && !drained.messages().isEmpty()) {
            // Pin cleanup must wait until every assistant hash is in `seen`.
            // User/history messages often carry an id; assistants often do not
            // until addSingleBubble/assignMissingMessageIds. Cleaning immediately
            // would retain only those user ids and drop stored assistant pins.
            renderLoadedInChunks(drained.messages(), drained.firstUserEvicted(),
                    () -> retainActivePins(sid));
        } else if (!loadRenderInProgress) {
            if (SwingUtilities.isEventDispatchThread()) {
                loadingBar.hideBar();
            } else {
                SwingUtilities.invokeLater(loadingBar::hideBar);
            }
            retainActivePins(sid);
        }
    }

    /** Drop stored pins whose message IDs were not seen in this session load/render. */
    private void retainActivePins(String sid) {
        if (sid == null) {
            // setMessages() renders before a session exists; ConcurrentHashMap
            // rejects a null key, and there are no pins to retain anyway.
            return;
        }
        Set<String> seen = seenMessageIdsBySession.remove(sid);
        if (seen != null && !seen.isEmpty()) {
            PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
            if (pinStore != null) {
                pinStore.retainPinned(sid, seen);
            }
        }
    }

    public void setMessages(List<Message> messages) {
        cachedMessages = (messages != null) ? new ArrayList<>(messages) : null;

        // Populate seen IDs for flushSessionBuffer() stale-pin cleanup (same EDT tick).
        String currentSessionId = host.currentSessionId();
        if (messages != null && currentSessionId != null) {
            for (Message m : messages) {
                if (m.id() != null) {
                    recordSeen(currentSessionId, m.id());
                }
            }
        }

        // Stop the repeating flush timer off-EDT. Actual per-bubble
        // streaming finalization happens inside invokeLater before removeAll.
        host.cleanupStreaming();
        final String sid = currentSessionId;
        if (messages != null) {
            // Hold flushSessionBuffer pin cleanup until chunked render assigns
            // generated assistant IDs (see retainActivePins).
            loadRenderInProgress = true;
        }

        SwingUtilities.invokeLater(() -> {
            host.stopStreaming();
            viewportBubbleFinalizer.clear();
            messagesContainer.removeAll();
            messagesContainer.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
            scrollController.unfixAllMouseWheel();
            host.resetLastUserTimestamp();

            if (messages != null) {
                // Convert to ProcessedMessage first, then render in chunks so a
                // large history doesn't freeze the EDT in one layout pass.
                List<Message> toRender = host.tailWithPinned(messages);
                List<ProcessedMessage> converted = new ArrayList<>(toRender.size());
                for (Message m : toRender) {
                    ProcessedMessage pm = messageTransformer.convert(m);
                    if (!pm.isIgnorable()) {
                        converted.add(pm);
                    }
                }
                renderLoadedInChunks(converted, () -> retainActivePins(sid));
            } else {
                host.trimMessages();
                messagesContainer.revalidate();
                scrollController.scrollToBottom(true);
            }
        });
    }

    /**
     * Renders a list of loaded messages across multiple EDT ticks so a large
     * history doesn't freeze the IDE in a single monolithic layout pass.
     */
    private void renderLoadedInChunks(List<ProcessedMessage> toRender, Runnable onDone) {
        renderLoadedInChunks(toRender, false, onDone);
    }

    private void renderLoadedInChunks(List<ProcessedMessage> toRender,
                                      boolean skipFirstUserPreambleCheck,
                                      Runnable onDone) {
        if (toRender == null) {
            loadingBar.hideBar();
            if (onDone != null) onDone.run();
            return;
        }
        // Park the debounced flush timer so it can't fire between chunks and
        // prematurely finalize. Re-armed unconditionally once the render
        // settles so a reloaded streaming tail bubble is always finalized
        // (the drain path restarts it per-message, so this only matters for
        // the load/reload render path).
        host.stopFlushTimer();
        host.resetCacheRestore();
        loadRenderInProgress = true;
        host.setBatchMode(true);
        if (!toRender.isEmpty()) {
            loadingBar.showRendering(0, toRender.size());
        }
        final int[] offset = {0};
        final boolean[] seenFirstUserMsg = {skipFirstUserPreambleCheck};
        final String criticalRules = PluginSettings.getCriticalRules().trim();
        final Runnable[] chunk = new Runnable[1];
        chunk[0] = () -> {
            int end = Math.min(offset[0] + LOAD_RENDER_BATCH_SIZE, toRender.size());
            // Start parsing the next batch's markdown on a worker now, so it runs while this
            // batch is drawn; the chunk chain below then waits only for what is left of it.
            int warmEnd = Math.min(end + LOAD_RENDER_BATCH_SIZE, toRender.size());
            CompletableFuture<Void> warmed = end < toRender.size()
                    ? BubbleContentRenderer.warmAsync(warmableTexts(toRender, end, warmEnd))
                    : CompletableFuture.completedFuture(null);
            for (; offset[0] < end; offset[0]++) {
                ProcessedMessage pm = toRender.get(offset[0]);
                if (pm.isIgnorable()) continue;
                String text = displayTextFor(pm);
                // Strip preamble markers and injected editor context on replay; drop the
                // bubble if nothing remains (a prompt that was only editor context).
                if (pm.messageType().isUser() && !pm.streaming()) {
                    text = ToolDataExtractor.stripEditorContext(
                            PreambleBlockPattern.stripFrom(text));
                    if (isBlank(ToolDataExtractor.stripMessageNoise(text))) {
                        continue;
                    }
                }
                // Replace first user message if it matches critical rules verbatim, or drop it
                // when a live startup card already marks the startup prompt for this session.
                if (!seenFirstUserMsg[0] && pm.messageType().isUser() && text.trim().startsWith(criticalRules)) {
                    seenFirstUserMsg[0] = true;
                    StartupInfoBubble activeCard = host.currentStartupCard();
                    if (activeCard != null && activeCard.phase() != StartupInfoBubble.Phase.NONE) {
                        continue;
                    }
                    pm = ProcessedMessage.createInfo(UIUtils.msg("INFO_PostingPreamble"));
                    text = pm.text();
                } else if (pm.messageType().isUser()) {
                    seenFirstUserMsg[0] = true;
                }
                // Fold buffered agent startup banners into the startup card rather than raw markdown.
                if (pm.messageType().isAssistant() && StartupInfoBubble.isStartupMessage(text)) {
                    host.addStartupInfoBubble(text, false);
                    continue;
                }
                // Per-message guard: one malformed bubble must not abort the
                // chunk chain — an uncaught throw here would leave
                // loadRenderInProgress/isBatchMode stuck and freeze the drain.
                try {
                    if (pm.messageType().isCompaction()) {
                        host.renderCompactionEntry(pm);
                    } else if (pm.streaming()) {
                        host.processMessageSections(pm, text, pm.messageType().roleName(), false, true);
                    } else {
                        host.addSingleBubble(pm.messageType(), text, pm.messageId(), pm.toolTitle(),
                                false, false, pm.severity());
                    }
                } catch (Exception ex) {
                    LOG.warn("Error rendering loaded message: {0}", ExceptionUtils.getMessage(ex));
                }
            }
            if (offset[0] < toRender.size()) {
                if (loadingBar.isVisible()) {
                    loadingBar.showRendering(offset[0], toRender.size());
                }
                // Resume once the next batch's markdown is parsed — a cold parse of a long
                // message is the most expensive part of the load render.
                warmed.whenComplete((r, ex) -> SwingUtilities.invokeLater(chunk[0]));
            } else {
                host.setBatchMode(false);
                host.trimMessages();
                // Batch adds deferred blank-bubble cleanup per-message; do the
                // single finalize pass now so loaded history drops empty
                // assistant/thought bubbles like the streaming path does.
                // Scan a few recent turns only — blanks can precede the last
                // user turn in multi-turn history, but we bound to recent turns.
                host.removeBlankBubbles(RECENT_TURNS, true);
                // Assign messageId to assistant bubbles that lack one after reload.
                host.assignMissingMessageIds();
                loadingBar.hideBar();
                messagesContainer.revalidate();
                scrollController.scrollToBottom(true);
                loadRenderInProgress = false;
                SwingUtilities.invokeLater(viewportBubbleFinalizer::recheck);
                // Always re-arm finalization (300ms after the last chunk) so the
                // tail streaming bubble is finalized even when the render was not
                // entered with the flush timer already running.
                host.restartFlushTimer();
                if (onDone != null) onDone.run();
                // Drain any live deltas that queued (but couldn't drain) while
                // the render was in flight — ordering preserved: full history,
                // then the new delta(s).
                host.drainMessageQueueIfIdle();
            }
        };
        int firstEnd = Math.min(LOAD_RENDER_BATCH_SIZE, toRender.size());
        List<String> firstWarm = warmableTexts(toRender, 0, firstEnd);
        if (firstWarm.isEmpty()) {
            chunk[0].run();
        } else {
            BubbleContentRenderer.warmAsync(firstWarm)
                    .whenComplete((r, ex) -> SwingUtilities.invokeLater(chunk[0]));
        }
    }

    /** Plain text for collapsible notice cards (avoiding markdown escapes); normal text otherwise. */
    static String displayTextFor(ProcessedMessage pm) {
        if (pm.messageType() == MessageType.notice && !isBlank(pm.rawText())) {
            return pm.rawText();
        }
        return pm.text() == null ? "" : pm.text();
    }

    /**
     * Texts of the messages the next render batch will draw whose markdown the EDT would parse.
     * User bubbles render into a plain text area, tool/thought/notice panes render plain text on
     * expand, and reloaded assistant bubbles defer HTML until visible in the viewport, so only
     * errors and info go through the markdown renderer during chunked reload.
     */
    private static List<String> warmableTexts(List<ProcessedMessage> toRender, int from, int to) {
        List<String> texts = new ArrayList<>(Math.max(0, to - from));
        for (int i = from; i < to; i++) {
            ProcessedMessage pm = toRender.get(i);
            if (pm.isIgnorable()) {
                continue;
            }
            String role = pm.messageType().roleName();
            if ("user".equals(role) || "assistant".equals(role)
                    || "tool".equals(role) || "thought".equals(role) || "notice".equals(role)) {
                continue;
            }
            String text = pm.text();
            if (text != null && !text.isEmpty()) {
                texts.add(text);
            }
        }
        return texts;
    }
}
