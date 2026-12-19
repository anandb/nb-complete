package github.anandb.netbeans.ui.chat;

import org.apache.commons.lang3.exception.ExceptionUtils;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.PreferenceChangeListener;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

import github.anandb.netbeans.contract.PinnedMessageControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageTransformer;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.TimingConstants;

import java.util.logging.Level;

import github.anandb.netbeans.ui.permission.PermissionBubble;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.assistant.StartupInfoBubble;
import github.anandb.netbeans.ui.assistant.OnboardingBubble;
import github.anandb.netbeans.ui.assistant.WelcomeScreen;
import github.anandb.netbeans.ui.export.ConversationExporter;
import github.anandb.netbeans.ui.export.HtmlConversationExporter;
import github.anandb.netbeans.ui.components.ScrollablePanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;

// DSL-CONTROLLER: not a view — flushTimer/messageQueue EDT bridge + trimMessages/cachedMessages.
public class ChatThreadPanel extends JPanel {

    // --- Static constants ---
    private static final Logger LOG = Logger.from(ChatThreadPanel.class);
    private static final long serialVersionUID = 1L;

    // --- UI components ---
    private final JPanel messagesContainer;
    private final JScrollPane scrollPane;
    private final JLayeredPane layeredPane;
    private final SessionLoadingBar loadingBar;

    // --- Collaborators ---
    private final transient ScrollController scrollController;
    private final transient StreamingCoordinator streamingCoordinator;
    private final transient MessageTrimmer messageTrimmer;
    private final transient ViewportBubbleFinalizer viewportBubbleFinalizer;
    private final transient MessageEntryRenderer messageRenderer;
    private final transient CachedThreadRestorer cachedThreads;
    private final transient SessionReplayCoordinator replayCoordinator;

    // --- Message queue ---
    private final ConcurrentLinkedQueue<Runnable> messageQueue = new ConcurrentLinkedQueue<>();
    /** CAS-guarded so concurrent addMessage() calls can't double-schedule the drain. */
    private final AtomicBoolean draining = new AtomicBoolean(false);
    private final transient QueuedMessageTracker queuedMessages;
    private final transient PermissionResultView permissionView;

    /** Applies scroll-speed changes to the open thread without a reload. */
    private final PreferenceChangeListener scrollSpeedListener = evt -> {
        if (PreferenceKeys.CHAT_SCROLL_SPEED.equals(evt.getKey())) {
            SwingUtilities.invokeLater(this::applyScrollSpeed);
        }
    };

    // --- State flags ---
    private volatile boolean allBlocksExpanded = false;
    private volatile boolean keepOlderMessages = false;
    private volatile boolean isBatchMode = false;
    /** Thread content the dismissable harness chooser replaced; Close puts it back. */
    private transient Component[] onboardingStash;

    // --- Session state ---
    private String currentSessionId;

    // --- Callbacks ---
    /** Debounced flush timer. Reset on each processed message, fires 300ms after last drain. */
    private final Timer flushTimer;


    public ChatThreadPanel() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        setLayout(new BorderLayout());
        setOpaque(true);
        setBackground(theme.background());
        setDoubleBuffered(true);

        MessageTransformer messageTransformer = new MessageTransformer();
        messagesContainer = new ScrollablePanel();
        queuedMessages = new QueuedMessageTracker(messagesContainer);
        messagesContainer.setLayout(new BoxLayout(messagesContainer, BoxLayout.Y_AXIS));
        messagesContainer.setOpaque(true);
        messagesContainer.setBackground(theme.sunkenBackground());
        messagesContainer.setBorder(new EmptyBorder(0, 0, 0, 0));
        messagesContainer.setDoubleBuffered(true);

        scrollPane = new JScrollPane(messagesContainer);
        // Wheel scrolling moves content without any mouse event, so a bubble
        // can come to rest under a stationary pointer with no mouseEntered
        // ever firing. Re-check the hover after each wheel step.
        scrollPane.addMouseWheelListener(e ->
                SwingUtilities.invokeLater(this::checkHoveredBubble));

        // Sunken feel border
        Color shadow = theme.isDark() ? Color.BLACK : (theme.bubbleBorder() != null ? theme.bubbleBorder() : Color.LIGHT_GRAY);
        scrollPane.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 1, 0, shadow),
            BorderFactory.createEmptyBorder(0, 0, 0, 0)
        ));
        scrollPane.setOpaque(true);
        scrollPane.setBackground(theme.sunkenBackground());
        scrollPane.getViewport().setOpaque(true);
        scrollPane.getViewport().setBackground(theme.sunkenBackground());
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getViewport().setScrollMode(JViewport.BLIT_SCROLL_MODE);
        applyScrollSpeed();

        loadingBar = new SessionLoadingBar();
        add(loadingBar, BorderLayout.NORTH);

        layeredPane = new JLayeredPane();
        add(layeredPane, BorderLayout.CENTER);

        scrollController = new ScrollController(scrollPane, this, layeredPane);
        permissionView = new PermissionResultView(messagesContainer,
                () -> scrollController.scrollToBottom(true));
        // Following a stream must stop the moment the user scrolls away.
        scrollController.setUserScrollListener(this::resetFollowStreamBottom);
        messageTrimmer = new MessageTrimmer(messagesContainer, scrollController);
        viewportBubbleFinalizer = new ViewportBubbleFinalizer(
                scrollPane.getViewport(), messagesContainer, scrollController, () -> allBlocksExpanded);

        layeredPane.add(scrollPane, JLayeredPane.DEFAULT_LAYER);

        // Fix: Mouse wheel scrolling breaks when over child components. Redirect to main scroll pane.
        messagesContainer.addMouseWheelListener(e -> {
            scrollController.redirectMouseWheel(messagesContainer, e);
        });

        // Automatically fix mouse wheel for message bubbles (skip strut spacers).
        // Removal unfixes too, so every path (trim, blank sweep, echo drop,
        // self-removal, onboarding stash) releases the strong map entry.
        messagesContainer.addContainerListener(new ContainerAdapter() {
            @Override
            public void componentAdded(ContainerEvent e) {
                Component c = e.getChild();
                if (c instanceof MessageBubble || c instanceof PermissionBubble || c instanceof StartupInfoBubble) {
                    scrollController.fixMouseWheel(c);
                }
            }

            @Override
            public void componentRemoved(ContainerEvent e) {
                Component c = e.getChild();
                if (c instanceof MessageBubble || c instanceof PermissionBubble || c instanceof StartupInfoBubble) {
                    scrollController.unfixMouseWheel(c);
                }
            }
        });
        // Listen on layeredPane so children get correct bounds at first layout.
        // Also forces a full re-layout+repaint of the scroll pane on resize,
        // which prevents the viewport backing store from going stale during
        // dock rearrange (the component gets resized without addNotify).
        layeredPane.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                int w = layeredPane.getWidth();
                int h = layeredPane.getHeight();
                scrollPane.setBounds(0, 0, w, h);
                scrollController.positionScrollDownBtn(w, h);
                scrollPane.revalidate();
                scrollPane.repaint();
            }
        });

        streamingCoordinator = new StreamingCoordinator(bubble -> {
            if (!isShowing() || bubble == null) {
                return;
            }
            // Check wasAtBottom BEFORE flushUpdate changes content height. A chunk that
            // arrived at the bottom pins the flush even if an earlier flush in the same
            // burst already pushed the viewport past the sticky zone.
            boolean wasAtBottom = isFollowingStreamBottom()
                    || scrollController.isAtBottom();
            boolean didUpdate = bubble.flushUpdate();
            if (didUpdate) {
                // No explicit revalidate — container layout pass (triggered by scrollToBottom) handles it.
                scrollController.scrollToBottom(wasAtBottom);
            }
        }, TimingConstants.STREAM_FLUSH_MS);

        // Shared flush timer for debounced finalization. Reset on each processed message so it
        flushTimer = new Timer(TimingConstants.STREAM_FLUSH_MS, e -> {
            if (isDisplayable()) {
                stopStreaming();
            }
        });
        flushTimer.setRepeats(false);
        messageRenderer = new MessageEntryRenderer(new RenderHost(), messagesContainer, scrollController,
                streamingCoordinator, viewportBubbleFinalizer, queuedMessages, permissionView);
        replayCoordinator = new SessionReplayCoordinator(new ReplayHost(), messagesContainer, loadingBar,
                scrollController, viewportBubbleFinalizer, messageTransformer);
        cachedThreads = new CachedThreadRestorer(new CacheHost(), permissionView);
    }

    public void setScrollBlocker(BooleanSupplier scrollBlocker) {
        scrollController.setScrollBlocker(scrollBlocker);
    }

    /**
     * Applies or clears the queued indicator on a message, whether the bubble is already drawn
     * or arrives later. A steer the harness queued is drawn while the turn has not consumed it,
     * and cleared when its echo lands.
     */
    public void setMessageQueued(String messageId, boolean queued) {
        queuedMessages.setQueued(messageId, queued);
    }

    /** Unregisters a message ID from the queued set (message has been posted). */
    public void removeQueuedMessageId(String messageId) {
        queuedMessages.remove(messageId);
    }

    /** Clears all queued message IDs and removes the queued indicator from bubbles. */
    public void clearQueuedMessageIds() {
        queuedMessages.clear();
    }

    /** Removes a bubble that was drawn locally but never reached the server, e.g. the echo of
     *  a failed send. Runs on the EDT; the spacer that follows the bubble is dropped with it. */
    public void removeMessageBubble(String messageId) {
        if (messageId == null) {
            return;
        }
        Component[] children = messagesContainer.getComponents();
        for (int i = 0; i < children.length; i++) {
            if (children[i] instanceof MessageBubble b && messageId.equals(b.getMessageId())) {
                messagesContainer.remove(i);
                Component next = i < messagesContainer.getComponentCount()
                        ? messagesContainer.getComponent(i) : null;
                if (next instanceof Box.Filler) {
                    messagesContainer.remove(i);
                }
                queuedMessages.forget(messageId);
                messagesContainer.revalidate();
                messagesContainer.repaint();
                return;
            }
        }
    }

    public void addMessage(ProcessedMessage pm) {
        if (pm.isIgnorable()) {
            return;
        }

        // Buffer during loading (bounded by maxMessages conversation messages and
        // 5 * maxMessages total entries) so zero bubbles are constructed until replay finishes.
        if (replayCoordinator.bufferMessageIfLoading(pm)) {
            return;
        }

        boolean replay = replayCoordinator.isSessionLoading();
        messageQueue.add(() -> messageRenderer.processMessageOnEDT(pm, replay));
        if (draining.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::drainMessageQueue);
        }
    }

    // Messages drained per EDT tick. Yield after every batch so a slow/large
    // session load or stream never blocks the EDT. Two per tick keeps the queue
    // moving during bursty SSE arrivals without letting a single tick run long
    // enough to be felt as input lag; a load replay still yields after each pair.
    private static final int MESSAGE_DRAIN_BATCH_SIZE = 2;
    private void drainMessageQueue() {
        if (replayCoordinator.isLoadRenderInProgress()) {
            // A load render is drawing history across chunks; hold live deltas
            // queued until it completes, then it kicks the drain.
            draining.set(false);
            return;
        }
        int count = 0;
        Runnable task;
        while (count < MESSAGE_DRAIN_BATCH_SIZE && (task = messageQueue.poll()) != null) {
            count++;
            try {
                task.run();
            } catch (Exception ex) {
                LOG.warn("Error processing message: {0}", ExceptionUtils.getMessage(ex));
            } finally {
                // Reset debounced flush timer — fires 300ms after last message drains.
                flushTimer.restart();
            }
        }
        if (!messageQueue.isEmpty()) {
            SwingUtilities.invokeLater(this::drainMessageQueue);
        } else {
            draining.set(false);
        }
    }

    /**
     * The startup card of the session on screen, created on first use. Call on the EDT.
     */
    public StartupInfoBubble startupCard() {
        return messageRenderer.startupCard();
    }

    /** Settles the startup card if one is on screen; never creates one. Call on the EDT. */
    public void settleStartupCard() {
        messageRenderer.settleStartupCard();
    }

    /** Ensures {@link #currentSessionId} is populated from SessionControl if needed. */
    private String ensureCurrentSessionId() {
        if (currentSessionId == null) {
            SessionControl sc = PlatformBridge.sessionControl();
            currentSessionId = sc != null ? sc.getCurrentSessionId() : null;
        }
        return currentSessionId;
    }

    private void resetFollowStreamBottom() {
        messageRenderer.resetFollowStreamBottom();
    }

    private boolean isFollowingStreamBottom() {
        return messageRenderer.isFollowingStreamBottom();
    }

    private void checkHoveredBubble() {
        messageRenderer.checkHoveredBubble();
    }

    private void trimMessages() {
        messageTrimmer.trim(currentMaxMessages(), keepOlderMessages);
    }

    /** Restart the debounced flush timer. Called when a turn-end signal arrives
     *  ({@code responding_finished}) or when a session is loaded. The timer is also
     *  restarted on every processed message in {@link #drainMessageQueue()}, so it
     *  fires 300ms after the last message drains — no extra boolean flags needed. */
    public void restartFlushTimer() {
        flushTimer.restart();
    }

    public void stopStreaming() {
        messageRenderer.stopStreaming();
    }

    public void addPermissionResult(String statusText, boolean allowed) {
        permissionView.addPermissionResult(statusText, allowed);
    }

    /**
     * Adds a permission decision to the thread. {@code optionId} is the machine-readable
     * answer (for example {@code allow_once}); the once-variant is detected from it rather
     * than from the displayed name, because the name is prose the harness chooses and may
     * be translated, renamed or absent.
     */
    public void addPermissionResult(String statusText, boolean allowed, String optionId) {
        permissionView.addPermissionResult(statusText, allowed, optionId);
    }

    /** Shows the harness onboarding bubble with an optional Close button
     *  ({@code dismissCallback == null} hides it). */
    public void addOnboardingBubble(List<BinaryResolver.FoundBinary> found,
            OnboardingBubble.SelectionCallback selectionCallback,
            Runnable dismissCallback) {
        SwingUtilities.invokeLater(() -> {
            // Keep the thread the chooser replaces so Close can put it back; a
            // non-dismissable chooser (first install) has nothing to return to.
            if (dismissCallback == null) {
                onboardingStash = null;
            } else if (onboardingStash == null) {
                stashThreadForOnboarding();
            }
            // Clear the thread so this is the only bubble shown.
            loadingBar.hideBar();
            messagesContainer.removeAll();
            OnboardingBubble bubble = new OnboardingBubble(found, selectionCallback, dismissCallback);
            messagesContainer.add(bubble);
            messagesContainer.add(Box.createVerticalStrut(4));
            messagesContainer.revalidate();
            scrollController.scrollToTop();
        });
    }

    /** Remembers the thread the harness chooser replaces, for {@link #restoreThreadAfterOnboarding}. */
    public void stashThreadForOnboarding() {
        // Finalize the open turn and stop its flush timer; the bubbles stay, they
        // are detached and re-added by the restore, not rebuilt.
        stopStreaming();
        streamingCoordinator.cleanup();
        Component[] content = messagesContainer.getComponents();
        onboardingStash = content.length == 0 ? null : content;
    }

    /**
     * Puts back the thread removed for a dismissable harness chooser. Close must not
     * depend on a session reload: the reload resumes the already-loaded session, which
     * replays no history, so the chooser stayed on screen.
     */
    public void restoreThreadAfterOnboarding() {
        Runnable restore = () -> {
            Component[] content = onboardingStash;
            onboardingStash = null;
            messagesContainer.removeAll();
            if (content != null) {
                for (Component c : content) {
                    messagesContainer.add(c);
                }
            }
            messagesContainer.revalidate();
            messagesContainer.repaint();
            scrollController.scrollToBottom(true);
        };
        if (SwingUtilities.isEventDispatchThread()) {
            restore.run();
        } else {
            SwingUtilities.invokeLater(restore);
        }
    }

    /** Called by MessageSender when a user message is actually sent via RPC. */
    public void recordUserMessageSent() {
        messageRenderer.recordUserMessageSent();
    }

    public void setSessionLoading(boolean loading) {
        replayCoordinator.setSessionLoading(loading);
    }

    public void setSessionProgress(int percent) {
        replayCoordinator.setSessionProgress(percent);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        PlatformBridge.prefStoreSafe().addChangeListener(scrollSpeedListener);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(scrollController);
        // Re-register wheel-redirect listeners for bubbles that survived a
        // close/reopen cycle. removeNotify → cleanup() clears the wheel map
        // and removes listeners; the ContainerListener only fires for NEW
        // components, so existing bubbles would otherwise have no wheel
        // redirect after restore. Re-adding is safe: the map is empty here.
        for (Component c : messagesContainer.getComponents()) {
            if (c instanceof MessageBubble || c instanceof PermissionBubble) {
                scrollController.fixMouseWheel(c);
            }
        }
        // Force full re-layout after a hide/show cycle; the component hierarchy
        // may be stale because removeNotify() tears down listeners and timers,
        // leaving the panel blank until the user manually resizes or reopens.
        cachedThreads.onAddNotify();
        revalidate();
        repaint();
        SwingUtilities.invokeLater(viewportBubbleFinalizer::recheck);
    }

    @Override
    public void removeNotify() {
        PlatformBridge.prefStoreSafe().removeChangeListener(scrollSpeedListener);
        viewportBubbleFinalizer.stopTimer();
        cachedThreads.onRemoveNotify();
        // Finalize ALL in-flight streaming bubbles before tearing down —
        // otherwise non-active streaming bubbles (interrupted by tool/thought
        // chunks that reset activeStreamBubble, or late SSE deltas) stay as
        // plain JTextArea indefinitely after a close/reopen. stopStreaming()
        // finalizes the active bubble AND scans for any remaining streaming
        // bubbles. Must run before streamingCoordinator.cleanup() stops the
        // flush timer.
        stopStreaming();
        flushTimer.stop();
        loadingBar.hideBar();
        streamingCoordinator.cleanup();
        if (scrollController != null) {
            scrollController.cleanup();
        }
        super.removeNotify();
    }

    /** Wheel step for the thread; kept in sync with the Chat Behavior preference. */
    private void applyScrollSpeed() {
        scrollPane.getVerticalScrollBar().setUnitIncrement(PluginSettings.getChatScrollSpeed());
    }

    public void scrollByBlock(boolean pageUp) {
        scrollController.scrollByBlock(pageUp);
    }

    public void scrollToTop() {
        scrollController.scrollToTop();
    }

    public void scrollToBottom() {
        scrollController.scrollToBottom();
    }

    public void scrollToBottom(boolean force) {
        scrollController.scrollToBottom(force);
    }

    public JPanel getMessagesContainer() {
        return messagesContainer;
    }

    public void toggleAllBlocks(boolean expanded) {
        LOG.info("Toggling all blocks to {0}", expanded);
        allBlocksExpanded = expanded;
        BaseCollapsiblePane.setBatchMode(true);
        try {
            for (Component c : messagesContainer.getComponents()) {
                if (c instanceof MessageBubble bubble) {
                    bubble.toggleAllBlocks(expanded);
                }
            }
        } finally {
            BaseCollapsiblePane.setBatchMode(false);
        }
        messagesContainer.revalidate();
    }

    public boolean isAllBlocksExpanded() {
        return allBlocksExpanded;
    }

    /** Sets the current session ID. Called by SessionLifecycleHandler on session start. */
    public void setSessionId(String sessionId) {
        this.currentSessionId = sessionId;
    }

    /** Returns the session ID currently displayed in this panel, or {@code null}. */
    public String getCurrentSessionId() {
        return currentSessionId;
    }

    public void setCachedRestoreFailureHandler(Consumer<String> handler) {
        cachedThreads.setFailureHandler(handler);
    }

    /**
     * Captures and GZIP-compresses the current session's messages into the 4-minute thread
     * cache so switching back avoids a full {@code session/load} replay without retaining
     * Swing components or decoded image rasters in memory. EDT only.
     *
     * @return {@code true} if the current thread was cached
     */
    public boolean cacheCurrentThread(long serverGeneration) {
        return cachedThreads.cacheCurrentThread(serverGeneration);
    }

    /** Returns {@code true} when an unexpired cached thread exists for {@code sessionId} and {@code serverGeneration}. */
    public boolean hasCachedThread(String sessionId, long serverGeneration) {
        return cachedThreads.hasCachedThread(sessionId, serverGeneration);
    }

    /**
     * Decompresses a cached session's message snapshot off-EDT, rebuilds its bubbles in chunks
     * with deferred assistant HTML rendering, and scrolls to the bottom of the thread. EDT only.
     *
     * @return {@code true} if the session was restored from cache
     */
    public boolean restoreCachedThread(String sessionId, long serverGeneration) {
        return cachedThreads.restoreCachedThread(sessionId, serverGeneration);
    }

    boolean isLoadRenderInProgressForTest() {
        return replayCoordinator.isLoadRenderInProgress();
    }

    /** Evicts a single session from the thread cache (e.g. on explicit reload). EDT only. */
    public void evictCachedThread(String sessionId) {
        cachedThreads.evictCachedThread(sessionId);
    }

    /** Clears all cached session threads. EDT only. */
    public void clearCachedThreads() {
        cachedThreads.clearCachedThreads();
    }

    static boolean hasCacheableChatContent(Component[] components) {
        if (components == null || components.length == 0) {
            return false;
        }
        boolean hasBubble = false;
        for (Component c : components) {
            if (c instanceof OnboardingBubble || c instanceof PermissionBubble) {
                return false;
            }
            if (c instanceof MessageBubble || c instanceof StartupInfoBubble) {
                hasBubble = true;
            }
        }
        return hasBubble;
    }

    public void setKeepOlderMessages(boolean keep) {
        keepOlderMessages = keep;
        if (keep) {
            // Reload current session to bring back trimmed messages. This needs
            // the full transcript, so force session/load instead of resume.
            if (currentSessionId != null) {
                PlatformBridge.sessionControl().reloadSession(currentSessionId);
            }
        } else {
            trimMessages();
            messagesContainer.revalidate();
            boolean wasAtBottom = scrollController.isAtBottom();
            if (wasAtBottom) {
                scrollController.scrollToBottom(true);
            }
        }
    }

    public boolean isKeepOlderMessages() {
        return keepOlderMessages;
    }

    /** Returns the configured max visible message bubbles — 0 means unlimited.
     *  Reads from {@link PluginSettings} so Options-panel edits take effect
     *  immediately without restarting the IDE. The in-process default (100)
     *  is used only when the preference has never been seeded. */
    private int currentMaxMessages() {
        return PluginSettings.getMaxMessages();
    }

    /**
     * Truncates to the tail holding the last {@link #currentMaxMessages()} user/assistant
     * rows, preserving pinned items before the cutoff. Activity rows travel with the
     * suffix but never consume the cap.
     */
    private <T> List<T> tailWithPinned(List<T> items, Function<T, String> idExtractor,
                                       Function<T, String> roleExtractor) {
        int max = currentMaxMessages();
        if (max <= 0 || keepOlderMessages) {
            return items;
        }
        int tailStart = tailStartForMax(items, roleExtractor, max);
        if (tailStart <= 0) {
            return items;
        }
        PinnedMessageControl pinStore = (currentSessionId != null)
                ? PlatformBridge.serviceSafe(PinnedMessageControl.class) : null;
        List<T> pinnedBefore = new ArrayList<>();
        for (int i = 0; i < tailStart; i++) {
            T item = items.get(i);
            String id = idExtractor.apply(item);
            if (id != null && pinStore != null && pinStore.isPinned(currentSessionId, id)) {
                pinnedBefore.add(item);
            }
        }
        List<T> result = new ArrayList<>(pinnedBefore.size() + (items.size() - tailStart));
        result.addAll(pinnedBefore);
        result.addAll(items.subList(tailStart, items.size()));
        return result;
    }

    /**
     * Index of the first row to keep: the row holding the {@code max}-th user/assistant
     * message counted from the end. Every row after it (activity included) stays.
     * Returns 0 when the list holds fewer than {@code max} such messages.
     */
    static <T> int tailStartForMax(List<T> items, Function<T, String> roleExtractor, int max) {
        if (max <= 0) {
            return 0;
        }
        int counted = 0;
        for (int i = items.size() - 1; i >= 0; i--) {
            String role = roleExtractor.apply(items.get(i));
            if ("user".equals(role) || "assistant".equals(role)) {
                if (++counted == max) {
                    return i;
                }
            }
        }
        return 0;
    }

    public String getConversationAsMarkdown(String sessionTitle) {
        return ConversationExporter.generateMarkdown(messagesContainer, sessionTitle);
    }

    public String getConversationAsHtml(String sessionTitle) {
        return HtmlConversationExporter.generateHtml(messagesContainer, sessionTitle);
    }

    public void applyTypeFilters() {
        TypeFilterApplier.apply(replayCoordinator.cachedMessages(), replayCoordinator::setMessages, messagesContainer);
    }

    public void clearMessages() {
        replayCoordinator.clearCachedMessages();
        // Stop the repeating flush timer off-EDT. The per-bubble streaming
        // finalization (stopStreaming) must run on EDT inside the clear body
        // to safely touch the component tree before removeAll.
        streamingCoordinator.cleanup();
        Runnable clear = () -> {
            // Clear queue/buffers on the EDT: clearing the queue off-EDT and
            // wiping the container a tick later let a racing addMessage()
            // enqueue between the two, leaving ghost bubbles on an empty panel.
            cachedThreads.cancelRestoreIfInFlight();
            messageQueue.clear();
            replayCoordinator.clearBuffers();
            viewportBubbleFinalizer.clear();
            stopStreaming();
            messagesContainer.removeAll();
            messageRenderer.clearStartupCard();
            if (!replayCoordinator.isSessionLoading()
                    && !replayCoordinator.isLoadRenderInProgress()) {
                loadingBar.hideBar();
            }
            // Chat content may be taller than the viewport; only the welcome screen tracks its height.
            messagesContainer.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
            scrollController.unfixAllMouseWheel();
            messageRenderer.resetLastUserTimestamp();
            messagesContainer.revalidate();
        };
        // Inline on the EDT: a queued wipe would land after the caller's next
        // add (e.g. WelcomeScreen.show) and erase it one tick later.
        if (SwingUtilities.isEventDispatchThread()) {
            clear.run();
        } else {
            SwingUtilities.invokeLater(clear);
        }
    }

    /** Flush buffered messages and clean stale pins. Runs for both streaming + history-load paths. */
    public void flushSessionBuffer() {
        replayCoordinator.flushSessionBuffer();
    }

    public void setMessages(List<Message> messages) {
        replayCoordinator.setMessages(messages);
    }

    public void setSessionList(List<Session> sessions, Consumer<String> onSessionSelected, Runnable onNewChat) {
        setSessionList(sessions, onSessionSelected, onNewChat, null);
    }

    /** {@code onStarterPrompt} receives an example prompt from the welcome screen; it fills the
     *  composer and starts the chat (there is no session to type into on that screen). */
    public void setSessionList(List<Session> sessions, Consumer<String> onSessionSelected, Runnable onNewChat,
                               Consumer<String> onStarterPrompt) {
        int count = sessions != null ? sessions.size() : 0;
        LOG.fine("setSessionList: received {0} sessions, onSessionSelected={1}", new Object[]{count, onSessionSelected});
        SwingUtilities.invokeLater(() -> {
            try {
                loadingBar.hideBar();
                clearMessages();
                WelcomeScreen.show(messagesContainer, sessions, onSessionSelected, onNewChat, onStarterPrompt);
            } catch (Exception ex) {
                LOG.warn("setSessionList error: {0}", ExceptionUtils.getMessage(ex));
            }
        });
    }

    /** Test seam: {@code null} defers to the harness capability, otherwise forces the
     *  id-ignoring (true) or id-strict (false) merge path. */
    void setIgnoresMessageIdForStreamingForTest(Boolean ignores) {
        messageRenderer.setIgnoresMessageIdForStreamingForTest(ignores);
    }

    /** Test seam: pins the session id so the buffered session-load path can run headless. */
    void setCurrentSessionForTest(String sessionId) {
        this.currentSessionId = sessionId;
    }

    /** Test seam: inspects the top loading bar docked below the toolbar. */
    SessionLoadingBar loadingBarForTest() {
        return loadingBar;
    }

    /** Test seam: inspects the deferred viewport-visibility assistant bubble finalizer. */
    ViewportBubbleFinalizer viewportBubbleFinalizerForTest() {
        return viewportBubbleFinalizer;
    }

    /** Test seam: replaces the session thread cache (e.g. with a fake-clock cache). */
    void setThreadCacheForTest(SessionThreadCache cache) {
        cachedThreads.setCacheForTest(cache);
    }

    /** Adapts panel state and rendering for {@link CachedThreadRestorer}. */
    private final class CacheHost implements CachedThreadRestorer.Host {

        @Override
        public JPanel messagesContainer() {
            return messagesContainer;
        }

        @Override
        public boolean isDisplayable() {
            return ChatThreadPanel.this.isDisplayable();
        }

        @Override
        public String currentSessionId() {
            return currentSessionId;
        }

        @Override
        public boolean canCacheCurrentThread() {
            if (currentSessionId == null || replayCoordinator.isSessionLoading()
                    || replayCoordinator.isLoadRenderInProgress()
                    || !messageQueue.isEmpty() || replayCoordinator.hasPendingBuffers()
                    || !queuedMessages.isEmpty()) {
                return false;
            }
            return !Boolean.TRUE.equals(messagesContainer.getClientProperty(
                    ScrollablePanel.TRACK_HEIGHT_IF_SHORTER));
        }

        @Override
        public void prepareForCacheCapture() {
            stopStreaming();
            streamingCoordinator.cleanup();
            flushTimer.stop();
        }

        @Override
        public void beginRestore(String sessionId) {
            flushTimer.stop();
            streamingCoordinator.cleanup();
            messageQueue.clear();
            stopStreaming();
            replayCoordinator.startCachedRestore();
            currentSessionId = sessionId;
        }

        @Override
        public void restoreFailed() {
            isBatchMode = false;
            replayCoordinator.failCachedRestore();
            loadingBar.hideBar();
        }

        @Override
        public void swapContainerForCachedRestore() {
            replayCoordinator.clearBuffers();
            viewportBubbleFinalizer.clear();
            isBatchMode = true;
            messageRenderer.resetFollowStreamBottom();
            onboardingStash = null;
            queuedMessages.discard();
            messageRenderer.resetLastUserTimestamp();

            messagesContainer.removeAll();
            messagesContainer.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
            scrollController.unfixAllMouseWheel();

            messageRenderer.clearStartupCard();
            replayCoordinator.clearCachedMessages();
        }

        @Override
        public void restoreEntry(SessionThreadCache.CachedEntry entry) {
            messageRenderer.restoreCachedEntry(entry);
        }

        @Override
        public void finishRestoredView(String sessionId) {
            TypeFilterApplier.applyVisibilityNow(messagesContainer);
            isBatchMode = false;
            if (!keepOlderMessages) {
                trimMessages();
            }
            // Restored snapshots are trimmed/partial views, not a full server replay:
            // drop generated IDs added during reconstruction so onSessionLoaded ->
            // flushSessionBuffer -> retainActivePins never prunes stored pins.
            replayCoordinator.removeSeen(sessionId);
            loadingBar.hideBar();
            messagesContainer.revalidate();
            messagesContainer.repaint();
            scrollController.scrollToBottom(true);
            replayCoordinator.finishCachedRestore();
            SwingUtilities.invokeLater(viewportBubbleFinalizer::recheck);
            drainMessageQueueIfIdle();
        }

        @Override
        public void cancelRestoreView() {
            isBatchMode = false;
            replayCoordinator.cancelCachedRestore();
        }
    }

    private void drainMessageQueueIfIdle() {
        if (!messageQueue.isEmpty() && draining.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::drainMessageQueue);
        }
    }

    /** Adapts panel state and rendering for {@link SessionReplayCoordinator}. */
    private final class ReplayHost implements SessionReplayCoordinator.Host {

        @Override
        public String ensureCurrentSessionId() {
            return ChatThreadPanel.this.ensureCurrentSessionId();
        }

        @Override
        public String currentSessionId() {
            return currentSessionId;
        }

        @Override
        public SessionLoadBuffer createLoadBuffer(String sessionId, Consumer<String> onSeen) {
            int cap = keepOlderMessages ? 0 : currentMaxMessages();
            PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
            return new SessionLoadBuffer(
                    sessionId,
                    cap,
                    messageRenderer.ignoresMessageIdForStreaming(),
                    messageRenderer.separateBubblesPerReplayChunk(),
                    id -> pinStore != null && pinStore.isPinned(sessionId, id),
                    onSeen);
        }

        @Override
        public List<Message> tailWithPinned(List<Message> messages) {
            return ChatThreadPanel.this.tailWithPinned(messages, Message::id, Message::type);
        }

        @Override
        public void setBatchMode(boolean batch) {
            isBatchMode = batch;
        }

        @Override
        public void resetCacheRestore() {
            cachedThreads.resetRestoreState();
        }

        @Override
        public void stopFlushTimer() {
            flushTimer.stop();
        }

        @Override
        public void restartFlushTimer() {
            ChatThreadPanel.this.restartFlushTimer();
        }

        @Override
        public StartupInfoBubble currentStartupCard() {
            return messageRenderer.currentStartupCard();
        }

        @Override
        public void addStartupInfoBubble(String text, boolean wasAtBottom) {
            messageRenderer.addStartupInfoBubble(text, wasAtBottom);
        }

        @Override
        public void renderCompactionEntry(ProcessedMessage pm) {
            messageRenderer.renderCompactionEntry(pm);
        }

        @Override
        public void processMessageSections(ProcessedMessage pm, String text, String role,
                boolean wasAtBottom, boolean replayRender) {
            messageRenderer.processMessageSections(pm, text, role, wasAtBottom, replayRender);
        }

        @Override
        public void addSingleBubble(MessageType type, String text, String messageId, String toolTitle,
                boolean streaming, boolean wasAtBottom, Level severity) {
            messageRenderer.addSingleBubble(type, text, messageId, toolTitle, streaming,
                    wasAtBottom, severity);
        }

        @Override
        public void trimMessages() {
            ChatThreadPanel.this.trimMessages();
        }

        @Override
        public void removeBlankBubbles(int recentTurns, boolean wasAtBottom) {
            messageRenderer.removeBlankBubbles(recentTurns, wasAtBottom);
        }

        @Override
        public void assignMissingMessageIds() {
            messageRenderer.assignMissingMessageIds();
        }

        @Override
        public void drainMessageQueueIfIdle() {
            ChatThreadPanel.this.drainMessageQueueIfIdle();
        }

        @Override
        public void stopStreaming() {
            messageRenderer.stopStreaming();
        }

        @Override
        public void cleanupStreaming() {
            streamingCoordinator.cleanup();
        }

        @Override
        public void resetLastUserTimestamp() {
            messageRenderer.resetLastUserTimestamp();
        }
    }

    /** Adapts panel state for {@link MessageEntryRenderer}. */
    private final class RenderHost implements MessageEntryRenderer.Host {

        @Override
        public boolean isBatchMode() {
            return isBatchMode;
        }

        @Override
        public boolean isAllBlocksExpanded() {
            return allBlocksExpanded;
        }

        @Override
        public String ensureCurrentSessionId() {
            return ChatThreadPanel.this.ensureCurrentSessionId();
        }

        @Override
        public void recordSeen(String sessionId, String messageId) {
            replayCoordinator.recordSeen(sessionId, messageId);
        }

        @Override
        public void trimMessages() {
            ChatThreadPanel.this.trimMessages();
        }
    }
}
