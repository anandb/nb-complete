package github.anandb.netbeans.ui.chat;

import org.apache.commons.lang3.exception.ExceptionUtils;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.KeyboardFocusManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.PreferenceChangeListener;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;

import org.openide.util.NbBundle;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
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
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.pattern.SectionSplitPattern;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.MessageIdGenerator;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.TimingConstants;

import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

import static org.apache.commons.lang3.StringUtils.defaultString;
import static org.apache.commons.lang3.StringUtils.isBlank;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.permission.PermissionBubble;
import github.anandb.netbeans.ui.permission.PermissionOption;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.assistant.StartupInfoBubble;
import github.anandb.netbeans.ui.assistant.OnboardingBubble;
import github.anandb.netbeans.ui.assistant.WelcomeScreen;
import github.anandb.netbeans.ui.export.ConversationExporter;
import github.anandb.netbeans.ui.export.HtmlConversationExporter;
import github.anandb.netbeans.ui.components.ScrollablePanel;
import github.anandb.netbeans.ui.components.RoundedPanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.model.Harness;

// DSL-CONTROLLER: not a view — flushTimer/messageQueue EDT bridge + trimMessages/cachedMessages.
public class ChatThreadPanel extends JPanel {

    // --- Static constants ---
    private static final Logger LOG = Logger.from(ChatThreadPanel.class);
    private static final long serialVersionUID = 1L;
    /** Test seam for {@link #ignoresMessageIdForStreaming()}. */
    private Boolean ignoresMessageIdForStreamingForTest;

    // --- UI components ---
    private final JPanel messagesContainer;
    /** The startup card of the session on screen; EDT only, see {@link #startupCard()}. */
    private StartupInfoBubble sessionStartCard;
    private final JScrollPane scrollPane;
    private final JLayeredPane layeredPane;
    private final SessionLoadingBar loadingBar;

    // --- Collaborators ---
    private final transient ScrollController scrollController;
    private final transient MessageTransformer messageTransformer;
    private final transient StreamingCoordinator streamingCoordinator;
    private final transient MessageTrimmer messageTrimmer;
    private final transient ViewportBubbleFinalizer viewportBubbleFinalizer;

    // --- Message queue ---
    private final ConcurrentLinkedQueue<Runnable> messageQueue = new ConcurrentLinkedQueue<>();
    /** CAS-guarded so concurrent addMessage() calls can't double-schedule the drain. */
    private final AtomicBoolean draining = new AtomicBoolean(false);
    /** Message IDs that are queued (not yet posted to the server). Used to
     *  apply the "queued" visual indicator (amber accent + label) on bubbles. */
    private final Set<String> queuedMessageIds = ConcurrentHashMap.newKeySet();
    /** Queued user bubbles, keyed by message ID, so the indicator can be
     *  removed when the message is actually posted or the queue is cancelled. */
    private final Map<String, MessageBubble> queuedBubbles = new ConcurrentHashMap<>();

    /** Sweep cadence for releasing expired cached session snapshots. */
    private static final int THREAD_CACHE_SWEEP_MS = 60_000;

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
    /**
     * True while the view is following the live stream. Set when a streaming chunk arrives while
     * the view is anchored at the bottom; cleared when the user scrolls away or the turn ends.
     * Needed because growth can land outside the flush tick — tool/thought chunks dump their full
     * text (no drip cap) and the bubble's cooldown finalizer can render after the tick laid out —
     * and measuring {@code isAtBottom()} after that growth reports "not at bottom", which would
     * silently stop auto-scroll for the rest of the turn.
     */
    private boolean followStreamBottom;
    /** True while a chunked load/refresh render is in flight; blocks live
     *  {@link #drainMessageQueue()} so arriving deltas can't interleave with
     *  half-drawn history (order correctness). */
    private volatile boolean loadRenderInProgress = false;
    private volatile boolean sessionLoading = false;
    private long cachedRestoreGeneration;
    private boolean cachedRestoreInFlight;
    /** Invoked on the EDT when off-EDT cached snapshot decode fails so the caller can fall back to full load. */
    private transient Consumer<String> cachedRestoreFailureHandler;
    /** Thread content the dismissable harness chooser replaced; Close puts it back. */
    private transient Component[] onboardingStash;

    // --- Session state ---
    private String currentSessionId;
    private long lastUserTimestamp = -1L;
    /** Max visible user/assistant messages via PluginSettings.getMaxMessages(); 0 = unlimited. */
    private transient volatile List<Message> cachedMessages;
    /** Session-keyed bounded replay buffer for loading; switch-session-safe. */
    private final transient Map<String, SessionLoadBuffer> pendingBuffersBySession = new ConcurrentHashMap<>();
    /** Seen message IDs during loading, for stale-pin cleanup in flushSessionBuffer(). */
    private final transient Map<String, Set<String>> seenMessageIdsBySession = new ConcurrentHashMap<>();
    /** Short-lived (4-minute) cache of detached chat components for switched-away sessions (EDT only). */
    private transient SessionThreadCache threadCache = new SessionThreadCache();
    /** Periodic EDT sweep that drops expired thread cache entries so detached bubbles can be GC'd. */
    private final Timer threadCacheSweepTimer;

    // --- Message spacing ---
    /** Tight within one speaker's run, open across a speaker change. */
    private static final int SAME_GROUP_GAP = 2;
    private static final int TURN_GAP = 8;

    // --- Permission state ---
    /** Client-property keys stored on permission result labels. */
    private static final String PERM_ALLOWED_KEY = "permission.allowed";
    private static final String PERM_COUNT_KEY = "permission.count";

    // --- Callbacks ---
    /** Debounced flush timer. Reset on each processed message, fires 300ms after last drain. */
    private final Timer flushTimer;


    public ChatThreadPanel() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        setLayout(new BorderLayout());
        setOpaque(true);
        setBackground(theme.background());
        setDoubleBuffered(true);

        messageTransformer = new MessageTransformer();
        messagesContainer = new ScrollablePanel();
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
        // Following a stream must stop the moment the user scrolls away.
        scrollController.setUserScrollListener(() -> followStreamBottom = false);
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
            boolean wasAtBottom = followStreamBottom || scrollController.isAtBottom();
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

        threadCacheSweepTimer = new Timer(THREAD_CACHE_SWEEP_MS, e -> {
            threadCache.evictExpired();
            if (threadCache.isEmpty()) {
                ((Timer) e.getSource()).stop();
            }
        });
        threadCacheSweepTimer.setRepeats(true);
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
        if (messageId == null) {
            return;
        }
        if (!queued) {
            removeQueuedMessageId(messageId);
            return;
        }
        queuedMessageIds.add(messageId);
        for (Component child : messagesContainer.getComponents()) {
            if (child instanceof MessageBubble bubble && messageId.equals(bubble.getMessageId())) {
                bubble.setQueued(true);
                queuedBubbles.put(messageId, bubble);
            }
        }
    }

    /** Unregisters a message ID from the queued set (message has been posted). */
    public void removeQueuedMessageId(String messageId) {
        if (messageId != null) {
            queuedMessageIds.remove(messageId);
            MessageBubble b = queuedBubbles.remove(messageId);
            if (b != null) {
                b.setQueued(false);
            }
        }
    }

    /** Clears all queued message IDs and removes the queued indicator from bubbles. */
    public void clearQueuedMessageIds() {
        for (MessageBubble bubble : queuedBubbles.values()) {
            bubble.setQueued(false);
        }
        queuedBubbles.clear();
        queuedMessageIds.clear();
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
                queuedBubbles.remove(messageId);
                queuedMessageIds.remove(messageId);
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
        if (sessionLoading) {
            String sid = ensureCurrentSessionId();
            if (sid != null) {
                SessionLoadBuffer buffer = pendingBuffersBySession.computeIfAbsent(sid, this::newSessionLoadBuffer);
                buffer.offer(pm);
                int tokens = buffer.totalTokens();
                if (SwingUtilities.isEventDispatchThread()) {
                    loadingBar.updateBufferedTokens(tokens);
                } else {
                    SwingUtilities.invokeLater(() -> loadingBar.updateBufferedTokens(tokens));
                }
                return;
            }
            LOG.warn("sessionLoading=true, but sessionId is null — falling through to unbuffered path");
        }

        boolean replay = sessionLoading;
        messageQueue.add(() -> processMessageOnEDT(pm, replay));
        if (draining.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::drainMessageQueue);
        }
    }

    // Messages drained per EDT tick. Yield after every batch so a slow/large
    // session load or stream never blocks the EDT. Two per tick keeps the queue
    // moving during bursty SSE arrivals without letting a single tick run long
    // enough to be felt as input lag; a load replay still yields after each pair.
    private static final int MESSAGE_DRAIN_BATCH_SIZE = 2;
    // Max pre-warmed bubbles rendered per EDT tick during a session load, keeping
    // the IDE responsive while avoiding excessive EDT round-trips.
    private static final int LOAD_RENDER_BATCH_SIZE = 4;
    // How many user turns back (from the tail) blank-bubble cleanup inspects
    // after a session load. Blanks can precede the last user turn in loaded
    // history, but we bound the scan to recent turns instead of sweeping the
    // whole thread on a large history.
    private static final int RECENT_TURNS = 4;

    private void drainMessageQueue() {
        if (loadRenderInProgress) {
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

    private void processMessageOnEDT(ProcessedMessage pm, boolean replay) {
        String text = displayTextFor(pm);
        final String role = pm.messageType().roleName();
        // Capture scroll position BEFORE any mutations (stopStreaming, addSingleBubble, etc.)
        boolean wasAtBottom = scrollController.isAtBottom();
        // Follow mode: a streaming chunk that arrives while the view is anchored keeps it
        // anchored through the flush and the bubble's cooldown finalize, even if a burst grows
        // the content past the sticky zone first. User scrolling and turn end clear it.
        if (wasAtBottom && pm.streaming() && !replay) {
            followStreamBottom = true;
        }

        // Detect startup info message early — it arrives with streaming=true
        // but should be rendered as a compact card, not a regular message bubble.
        if (pm.messageType().isAssistant() && StartupInfoBubble.isStartupMessage(text)) {
            stopStreaming();
            addStartupInfoBubble(text, wasAtBottom);
            trimMessages();
            return;
        }

        if (pm.messageType().isCompaction()) {
            renderCompactionEntry(pm);
            trimMessages();
            return;
        }

        if (pm.streaming()) {
            // Unbuffered loading (no trimming cap) drains replay chunks through this
            // path too; the flag captured at enqueue marks them as history, not live output.
            processMessageSections(pm, text, role, wasAtBottom, replay);
        } else {
            stopStreaming();
            if (pm.messageType().isAssistant() && isDotPlaceholder(text)) {
                return;
            }
            addSingleBubble(pm.messageType(), text, pm.messageId(), pm.toolTitle(), false, wasAtBottom,
                    pm.severity());
        }
        trimMessages();
    }

    /**
     * Shows the agent's own startup banner on the session's startup card. The banner folds into the
     * card the session already has; a replayed session has none yet, so it gets a banner-only card.
     */
    private void addStartupInfoBubble(String text, boolean wasAtBottom) {
        StartupInfoBubble existing = currentStartupCard();
        if (existing != null) {
            existing.setBanner(text);
            return;
        }
        StartupInfoBubble bubble = new StartupInfoBubble(text);
        bubble.setVisible(!MessageFilterManager.isTypeHidden("assistant"));
        placeStartupCard(bubble, wasAtBottom);
    }

    /**
     * The startup card of the session on screen, created on first use. Call on the EDT. A
     * card already holding only the agent's banner is turned into the session's card, so the
     * session and the agent share one card whichever of them speaks first.
     */
    public StartupInfoBubble startupCard() {
        StartupInfoBubble card = currentStartupCard();
        if (card == null) {
            card = new StartupInfoBubble();
            placeStartupCard(card, scrollController.isAtBottom());
        } else {
            card.beginSession();
            card.setVisible(true);
        }
        return card;
    }

    /** Settles the startup card if one is on screen; never creates one. Call on the EDT. */
    public void settleStartupCard() {
        StartupInfoBubble card = currentStartupCard();
        if (card != null) {
            card.markReady();
        }
    }

    /** The startup card still on screen, or {@code null} once the thread was cleared or rebuilt. */
    private StartupInfoBubble currentStartupCard() {
        StartupInfoBubble card = sessionStartCard;
        return card != null && card.getParent() == messagesContainer ? card : null;
    }

    private void placeStartupCard(StartupInfoBubble card, boolean wasAtBottom) {
        sessionStartCard = card;
        messagesContainer.add(card);
        messagesContainer.add(Box.createVerticalStrut(4));
        messagesContainer.revalidate();
        if (wasAtBottom) {
            scrollController.scrollToBottom(true);
        }
    }

    /** Process message sections on EDT (shared by addMessage and setMessages). */
    private void processMessageSections(ProcessedMessage pm, String text, String role, boolean wasAtBottom,
            boolean replayRender) {
        if (text == null) return;
        String[] parts = SectionSplitPattern.split(text);
        MessageBubble lastBubble = findLastNonIgnorableBubble();

        for (String part : parts) {
            if (isBlank(part) && parts.length > 1) {
                continue;
            }

            boolean canMerge = (lastBubble != null && role.equals(lastBubble.getRole()));
            // A replaying harness that reports chunks independently gets one bubble
            // per agent chunk, never a turn's chunks merged into one bubble.
            if (canMerge && replayRender && pm.messageType() == MessageType.agent_message_chunk
                    && separateBubblesPerReplayChunk()) {
                canMerge = false;
            }
            if (canMerge) {
                switch (role) {
                    case "thought" -> canMerge = true;
                    case "notice" -> canMerge = false;
                    case "tool" -> {
                        /**
                            Merge if message IDs match (incl. streaming prefixes) OR
                            if the toolTitle is the same (same tool call in flight).
                            Also merge when the current fragment has a title but the
                            last bubble didn't (first fragment lacked a toolTitle).
                        */
                        String lastTitle = defaultString(lastBubble.getToolTitle());
                        canMerge = canMergeMessages(pm.messageId(), lastBubble.getMessageId())
                                || (pm.toolTitle() != null && pm.toolTitle().equals(lastTitle))
                                || (pm.toolTitle() != null && pm.streaming() && (isBlank(lastTitle)));
                    }
                    default -> {
                        if ("user".equals(role)) {
                            // A replay may split one user message into chunks: merge them
                            // while nothing but user bubbles sits between (checked above).
                            canMerge = pm.streaming();
                        } else if (pm.streaming() && ignoresMessageIdForStreaming()) {
                            // pi-agent sends streaming chunks with inconsistent
                            // messageIds — bypass the ID check for this agent.
                            canMerge = true;
                        } else {
                            canMerge = canMergeMessages(pm.messageId(), lastBubble.getMessageId());
                        }
                    }
                }
            }

            // An assistant message can continue after interleaved tool or thought
            // blocks: resolve its own bubble by message id instead of opening a
            // second one. A dot-only chunk with no such message is the
            // empty-message placeholder harnesses emit between tool calls.
            if (!canMerge && "assistant".equals(role) && pm.messageId() != null) {
                MessageBubble owner = findAssistantBubble(pm.messageId());
                if (owner != null) {
                    lastBubble = owner;
                    canMerge = true;
                } else if (isDotPlaceholder(part)) {
                    continue;
                }
            }

            if (lastBubble != null && canMerge) {
                lastBubble.appendText(part, pm.toolTitle());
                // If the bubble was already finalized (not streaming), put it back
                // into streaming mode so late deltas are debounced via the coordinator.
                if (!lastBubble.isStreaming()) {
                    streamingCoordinator.startStreaming(lastBubble);
                }
            } else {
                if (lastBubble != null) {
                    if (lastBubble == streamingCoordinator.getActiveStreamBubble()) {
                        streamingCoordinator.stopStreaming();
                    }
                    lastBubble.flushUpdate(true);
                    lastBubble.finalizeStreaming(!isBatchMode && allBlocksExpanded);
                }

                addSingleBubble(pm.messageType(), part, pm.messageId(), pm.toolTitle(), pm.streaming(), wasAtBottom,
                        pm.severity());
                lastBubble = findLastNonIgnorableBubble();
                // Force-scroll if user was at bottom before finalize; addSingleBubble may have seen a post-shrink viewport.
                if (wasAtBottom) {
                    scrollController.scrollToBottom(true);
                }
            }
        }
    }

    /** Ensures {@link #currentSessionId} is populated from SessionControl if needed. */
    private String ensureCurrentSessionId() {
        if (currentSessionId == null) {
            SessionControl sc = PlatformBridge.sessionControl();
            currentSessionId = sc != null ? sc.getCurrentSessionId() : null;
        }
        return currentSessionId;
    }

    private void addSingleBubble(MessageType type, String text, String messageId, String toolTitle,
            boolean streaming, boolean wasAtBottom, Level severity) {

        // Permission grouping is resolved at addPermissionResult() time by
        // scanning the container for the last visible permission wrapper, so
        // no reset is needed here — bubbles that are later hidden, blank-swept
        // or combined no longer break consecutive permission results.
        boolean visible = !MessageFilterManager.isTypeHidden(type.roleName());

        // Sweep orphaned streaming JTextAreas before creating new bubble. Skip in batch mode.
        if (!isBatchMode) {
            sweepStreamingBubbles(wasAtBottom);
        }

        // Tool/thought messages create individual bubbles immediately (not accumulated).
        // On session reload (isBatchMode), keep tool/thought panes collapsed so their
        // bodies stay unmaterialized until the user expands them after reload.
        if (type.isTool() || type.isThought()) {
            MessageBubble bubble = BubbleFactory.createToolThoughtBubble(type, text, messageId, toolTitle, streaming);
            if (!streaming && allBlocksExpanded && !isBatchMode) {
                bubble.toggleAllBlocks(true);
            }
            addBubbleWithGap(bubble, visible);

            // Non-streaming: run the same finalize step the streaming path gets,
            // so both agree on which bubbles survive. Streaming defers to
            // deferred-finalize/removeBlankBubbles at stopStreaming().
            if (!streaming) {
                finalizeNonStreaming(wasAtBottom);
            } else if (wasAtBottom && !isBatchMode) {
                scrollController.scrollToBottom(true);
            }

            if (streaming) {
                startStreamingWithCooldown(bubble);
            }
            return;
        }

        // Combine tool/thought bubbles before user/assistant. Batch-safe (scanStart limits per-call).
        // Keep combined groups collapsed during session reload (isBatchMode).
        if (type.isUser() || type.isAssistant()) {
            ToolThoughtCombiner.combine(messagesContainer, !isBatchMode && allBlocksExpanded, scrollController);
        }

        String sid = ensureCurrentSessionId();

        // Generate messageId for non-streaming assistant messages that lack one.
        // Streaming messages get their ID assigned after finalization in assignMissingMessageIds().
        boolean generatedId = false;
        if (type.isAssistant() && messageId == null && !streaming && sid != null) {
            messageId = MessageIdGenerator.generate(sid, text);
            generatedId = true;
            // Add to seen set so retainPinned() doesn't remove pins for this ID
            seenMessageIdsBySession.computeIfAbsent(sid, k -> ConcurrentHashMap.newKeySet()).add(messageId);
        }

        boolean deferHtml = isBatchMode && !streaming && type.isAssistant();
        MessageBubble bubble = BubbleFactory.createRoleBubble(type, text, messageId, toolTitle, streaming, sid,
                severity, deferHtml);
        bubble.setGeneratedMessageId(generatedId);
        if (deferHtml) {
            viewportBubbleFinalizer.track(bubble);
        } else if (!streaming && allBlocksExpanded
                && (type.isAssistant() || (type == MessageType.notice && !isBatchMode))) {
            bubble.toggleAllBlocks(true);
        }

        // A user message can be nothing but harness-injected metadata (a bare
        // <metadata> echo or a replayed preamble); never draw it. User text
        // renders immediately, so decide here rather than waiting for a finalize
        // that may never come. Standalone <system-reminder>/<system-notice> echoes
        // arrive as tool messages already (StrategyRegistry reclassifies them).
        if (type.isUser() && bubble.getRawText().isBlank()) {
            return;
        }

        if (lastUserTimestamp > 0 && !"user".equals(type.roleName())) {
            long elapsed = System.currentTimeMillis() - lastUserTimestamp;
            bubble.setResponseTimeMs(elapsed);
            lastUserTimestamp = -1L;
        }

        // Apply queued indicator (amber accent bar + "Queued" label) if this
        // message is in the pending queue — user bubble shown before turn ends.
        if ("user".equals(type.roleName()) && messageId != null && queuedMessageIds.contains(messageId)) {
            bubble.setQueued(true);
            queuedBubbles.put(messageId, bubble);
        }

        addBubbleWithGap(bubble, visible);
        // Non-streaming: run the same finalize step as the streaming path.
        // Streaming: deferred-finalize handles layout/blanks at stopStreaming().
        if (!streaming) {
            finalizeNonStreaming(wasAtBottom);
        } else if (wasAtBottom && !isBatchMode) {
            scrollController.scrollToBottom(true);
        }
        // User bubbles always pin to bottom — the user just sent a message,
        // so the latest content must be visible regardless of prior scroll.
        if (type.isUser() && !isBatchMode) {
            scrollController.scrollToBottom(true);
        }
        if (streaming) {
            startStreamingWithCooldown(bubble);
        }
    }

    /**
     * Starts the stream and arms the bubble's own deferred finalization. A turn-end may already
     * have run (a late SSE chunk arrives after the queue drained), so without this the bubble
     * would keep its streaming {@code JTextArea} until the next turn. Appends restart the
     * cooldown; a quiet stream converts to HTML.
     */
    /**
     * Shows the action icons of any assistant bubble currently under the
     * pointer. Wheel scrolling (and programmatic scrolls) move content without
     * mouse events, so a bubble can hover under a stationary pointer with no
     * {@code mouseEntered}; each bubble's own check is a cheap bounds test and
     * only the bubble actually under the pointer reacts.
     */
    private void checkHoveredBubble() {
        for (Component c : messagesContainer.getComponents()) {
            if (c instanceof MessageBubble bubble && bubble.isShowing()) {
                bubble.checkHover();
            }
        }
    }

    /**
     * One bubble per compaction run: the first update creates a tool-style bubble, later
     * updates replace its title and body in place. Never processed as streaming deltas.
     */
    private void renderCompactionEntry(ProcessedMessage pm) {
        String text = pm.text() == null ? "" : pm.text();
        MessageBubble existing = findCompactionBubble(pm.messageId());
        if (existing != null) {
            existing.replaceCompaction(pm.toolTitle(), text);
            scrollIfPinnedToBottom();
            return;
        }
        // Compaction entries are tool bubbles: they follow the tool filter like the rest.
        boolean visible = !MessageFilterManager.isTypeHidden(MessageType.compaction_update.roleName());
        MessageBubble bubble = BubbleFactory.createToolThoughtBubble(
                MessageType.compaction_update, text, pm.messageId(), pm.toolTitle(), pm.streaming());
        addBubbleWithGap(bubble, visible);
        scrollIfPinnedToBottom();
        if (pm.streaming()) {
            startStreamingWithCooldown(bubble);
        }
    }

    /** Keeps the thread pinned to the bottom when the user was already there. */
    private void scrollIfPinnedToBottom() {
        if (!isBatchMode && scrollController.isAtBottom()) {
            scrollController.scrollToBottom(true);
        }
    }

    /** The compaction bubble for a message id, if it is still a direct container child. */
    private MessageBubble findCompactionBubble(String messageId) {
        if (messageId == null) {
            return null;
        }
        for (Component c : messagesContainer.getComponents()) {
            if (c instanceof MessageBubble bubble && messageId.equals(bubble.getMessageId())) {
                return bubble;
            }
        }
        return null;
    }

    private void startStreamingWithCooldown(MessageBubble bubble) {
        streamingCoordinator.startStreaming(bubble);
        // The bubble's own cooldown finalize can render a whole burst into the pane after the
        // flush tick laid it out; keep a following view pinned through that growth too.
        bubble.setPostFinalizeListener(() -> {
            if (followStreamBottom) {
                scrollController.scrollToBottom(true);
            }
        });
        bubble.scheduleStreamingCooldown(allBlocksExpanded);
    }

    /**
     * Adds the bubble and sizes the spacer that precedes it: {@link #SAME_GROUP_GAP} inside one
     * speaker's run, {@link #TURN_GAP} across a speaker change. The spacer belongs to the
     * previous bubble, so {@link #removeMessageBubble(String)} still removes the right component.
     */
    private void addBubbleWithGap(MessageBubble bubble, boolean visible) {
        MessageBubble previous = findLastNonIgnorableBubble();
        resizePreviousSpacer(previous == null || sameTurnGroup(previous.getRole(), bubble.getRole())
                ? SAME_GROUP_GAP : TURN_GAP);
        bubble.setVisible(visible);
        Component strut = Box.createVerticalStrut(SAME_GROUP_GAP);
        strut.setVisible(visible);
        messagesContainer.add(bubble);
        messagesContainer.add(strut);
    }

    private void resizePreviousSpacer(int height) {
        int count = messagesContainer.getComponentCount();
        if (count > 0 && messagesContainer.getComponent(count - 1) instanceof Box.Filler filler) {
            Dimension size = new Dimension(0, height);
            filler.changeShape(size, size, size);
        }
    }

    /** Tool and thought bubbles both belong to the activity run of a turn. */
    private static boolean sameTurnGroup(String a, String b) {
        return a == null ? b == null : a.equals(b) || isActivityRole(a) && isActivityRole(b);
    }

    private static boolean isActivityRole(String role) {
        return "tool".equals(role) || "thought".equals(role);
    }

    /**
     * Shared finalize step for non-streamed bubbles, mirroring the streaming
     * finalize ({@link #removeBlankBubbles}) so both paths keep the same set of
     * bubbles. Runs eagerly for live adds; session loads (isBatchMode=true) defer to
     * a single pass at the end of {@link #renderLoadedInChunks}.
     */
    private void finalizeNonStreaming(boolean wasAtBottom) {
        if (!isBatchMode) {
            // Live adds: only the current turn is unfinalized, so scan its tail.
            removeBlankBubbles(1, wasAtBottom);
            // Force layout so FitEditorPane (and other components added by
            // addSingleBubble) get their real width on first paint. Without
            // this the preferred height is computed before the container has
            // validated, leaving user bubbles stuck at one line.
            messagesContainer.revalidate();
            // Always scroll after adding a non-streaming bubble if user was at bottom.
            // removeBlankBubbles only scrolls when it removes blanks — user and
            // thought bubbles are rarely blank, so scroll would never fire.
            if (wasAtBottom) {
                scrollController.scrollToBottom(true);
            }
        }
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
        // Already on EDT — do NOT wrap in invokeLater (creates race with late SSE deltas).
        boolean anyFinalized = false;
        boolean wasAtBottom = followStreamBottom || scrollController.isAtBottom();

        MessageBubble activeBubble = streamingCoordinator.stopStreaming();
        // The turn is over: following must not force-scroll the next turn's first flush.
        followStreamBottom = false;
        if (activeBubble != null) {
            activeBubble.flushUpdate(true);
            if (activeBubble.streamingFlagsSet()) {
                activeBubble.finalizeStreaming(allBlocksExpanded, true);
            } else if (activeBubble.hasStreamingTextArea()) {
                // Boolean flags corrupted mid-finalize; force finalize via JTextArea presence.
                activeBubble.forceFinalize(allBlocksExpanded);
            }
            anyFinalized = true;
        }
        // Failsafe sweep for remaining streaming bubbles (missed by activeStreamBubble).
        anyFinalized |= sweepStreamingBubbles(wasAtBottom);
        // After finalization, assign messageId to assistant bubbles that lack one.
        // Must run after sweep so getRawText() has the complete text.
        assignMissingMessageIds();
        // Now that all bubbles are finalized, drop any whose complete message is
        // blank (e.g. an agent_message_chunk of just "\n\n"). Runs after the sweep
        // so getRawText() reflects the finished text. Only the streamed turn (the
        // last one) can hold blanks here.
        boolean anyRemoved = removeBlankBubbles(1, wasAtBottom);
        if (anyFinalized || anyRemoved) {
            messagesContainer.revalidate();
            if (wasAtBottom) {
                scrollController.scrollToBottom(true);
            }
        }
        // Combine NOT done here — triggered by addSingleBubble on user/assistant messages.
    }

    /**
     * Returns the component index marking the start of the most recent {@code
     * recentTurns} turns' bubbles: one past the {@code recentTurns}-th user
     * bubble (counting from the end of {@code children}), or 0 if fewer than
     * {@code recentTurns} user bubbles exist. Streaming and blank bubbles can
     * only be produced by recent turns, so callers bound their tail-only scans
     * to this index instead of sweeping the whole thread.
     */
    private static int currentTurnStartIndex(Component[] children, int recentTurns) {
        int usersSeen = 0;
        // Scan backward: recent user bubbles are near the end, so break quickly —
        // O(recent turns' bubbles) rather than O(whole thread).
        for (int i = children.length - 1; i >= 0; i--) {
            if (children[i] instanceof MessageBubble mb && "user".equals(mb.getRole())) {
                usersSeen++;
                if (usersSeen >= recentTurns) {
                    return i + 1;
                }
            }
        }
        return 0;
    }

    /**
     * Removes assistant/thought bubbles whose complete final text is blank or
     * whitespace-only (e.g. an {@code agent_message_chunk} whose content is just
     * "\n\n" before a tool call). Must run only AFTER streaming finalization so
     * {@link MessageBubble#getRawText()} reflects the whole message — blankness is
     * judged per message, never per chunk, so whitespace between real content
     * ("Hello\n\nWorld") is preserved and only truly empty bubbles are dropped.
     *
     * @param recentTurns how many turns back (from the tail) to scan for blanks;
     *                    pass {@code 1} to scan only the current turn
     * @param wasAtBottom whether the scroll was at bottom before this removal
     * @return true if any bubble was removed
     */
    private boolean removeBlankBubbles(int recentTurns, boolean wasAtBottom) {
        Component[] all = messagesContainer.getComponents();
        // Only recent turns (after the last few user bubbles) can contain blanks.
        int start = currentTurnStartIndex(all, recentTurns);
        List<MessageBubble> blankBubbles = new ArrayList<>();
        for (int i = start; i < all.length; i++) {
            if (all[i] instanceof MessageBubble mb) {
                String role = mb.getRole();
                String raw = mb.getRawText();
                if (("assistant".equals(role) || "thought".equals(role))
                        && (isBlank(raw) || ("assistant".equals(role) && isDotPlaceholder(raw)))) {
                    blankBubbles.add(mb);
                }
            }
        }
        if (blankBubbles.isEmpty()) {
            return false;
        }
        // Remove by component identity, pairing each bubble with its trailing
        // strut via the snapshot — no index arithmetic, so removals can't
        // shift positions under us.
        for (int i = 0; i < all.length; i++) {
            Component c = all[i];
            if (c instanceof MessageBubble mb && blankBubbles.contains(mb)) {
                Container parent = mb.getParent();
                if (parent != null) {
                    parent.remove(mb);
                }
                // Each bubble was added with a trailing vertical strut; drop it
                // too so no gap remains.
                if (i + 1 < all.length && all[i + 1] instanceof Box.Filler) {
                    Component strut = all[i + 1];
                    Container strutParent = strut.getParent();
                    if (strutParent != null) {
                        strutParent.remove(strut);
                    }
                }
            }
        }
        messagesContainer.revalidate();
        messagesContainer.repaint();
        if (wasAtBottom) {
            scrollController.scrollToBottom(true);
        }
        return true;
    }

    /**
     * Sweeps the current turn's bubbles for orphaned streaming JTextAreas (dual
     * source of truth). Streaming bubbles only exist after the last user bubble;
     * earlier turns are already finalized, so only the tail is scanned.
     * <p>
     * Three cases:
     * <ol>
     *   <li><b>Flags say streaming, no JTextArea</b> — tool/thought bubble
     *       with content-updater streaming (no JTextArea). Normal finalize.
     *   <li><b>Flags say streaming, has JTextArea</b> — normal assistant
     *       stream bubble. Normal finalize works.
     *   <li><b>Flags say NOT streaming, has JTextArea</b> — flag corruption.
     *       {@link MessageBubble#finalizeStreaming} would short-circuit
     *       because it checks the private {@code isStreaming} field directly.
     *       Use {@link MessageBubble#forceFinalize} to bypass the flag check.
     * </ol>
     *
     * @param wasAtBottom whether the scroll was at bottom before this sweep
     * @return true if any bubble was finalized
     */
    private boolean sweepStreamingBubbles(boolean wasAtBottom) {
        // Collect first, finalize after: finalizeStreaming()/flushUpdate() can
        // mutate the container, so deciding from the snapshot and acting in a
        // second pass keeps the sweep safe against tree changes.
        Component[] all = messagesContainer.getComponents();
        // Streaming bubbles only exist in the current turn (after the last user
        // bubble); earlier turns are already finalized, so skip the thread prefix.
        int start = currentTurnStartIndex(all, 1);
        List<MessageBubble> streaming = new ArrayList<>();
        for (int i = start; i < all.length; i++) {
            if (all[i] instanceof MessageBubble mb) {
                if (mb.hasStreamingTextArea() || mb.streamingFlagsSet()) {
                    streaming.add(mb);
                }
            }
        }
        boolean anyFinalized = false;
        for (MessageBubble mb : streaming) {
            boolean flagSaysStreaming = mb.streamingFlagsSet();
            if (mb.hasStreamingTextArea()) {
                mb.flushUpdate(true);
                if (flagSaysStreaming) {
                    mb.finalizeStreaming(allBlocksExpanded, true);
                } else {
                    // Flags corrupted — finalizeStreaming would short-circuit
                    // because it checks the private isStreaming flag directly.
                    mb.forceFinalize(allBlocksExpanded);
                }
                anyFinalized = true;
            } else if (flagSaysStreaming) {
                // No JTextArea (tool/thought content-updater path),
                // but flags still say streaming. Normal finalize.
                mb.flushUpdate(true);
                mb.finalizeStreaming(allBlocksExpanded, true);
                anyFinalized = true;
            }
        }
        if (anyFinalized) {
            messagesContainer.revalidate();
            if (wasAtBottom) {
                scrollController.scrollToBottom(true);
            }
        }
        return anyFinalized;
    }

    public void addPermissionResult(String statusText, boolean allowed) {
        addPermissionResult(statusText, allowed, null);
    }

    /**
     * Adds a permission decision to the thread. {@code optionId} is the machine-readable
     * answer (for example {@code allow_once}); the once-variant is detected from it rather
     * than from the displayed name, because the name is prose the harness chooses and may
     * be translated, renamed or absent.
     */
    public void addPermissionResult(String statusText, boolean allowed, String optionId) {
        final String displayStatusText = PermissionOption.isAllowOnceId(optionId)
                ? NbBundle.getMessage(UIBundle.class, "MSG_PermissionAllowedOnce")
                : statusText;

        SwingUtilities.invokeLater(() -> {
            ColorTheme theme = ThemeManager.getCurrentTheme();
            // Match the collapsed tool/thought header style: neutral sunken
            // background, muted foreground, plain smaller font. The icon (check
            // vs x) distinguishes allow from deny without colored bars.
            Color bg = theme.sunkenBackground();
            Color fg = theme.secondary2();

            // Merge consecutive same-allowed results into a single bubble.
            // Resolved by scanning the container (not by a cached label
            // reference): intermediate messages that are later hidden,
            // blank-swept or combined no longer break the grouping. A visible
            // user/assistant bubble between two results still prevents merge;
            // tool/thought activity does not.
            JLabel lastLabel = findLastPermissionLabel();
            Boolean lastAllowed = lastLabel == null ? null : (Boolean) lastLabel.getClientProperty(PERM_ALLOWED_KEY);
            boolean sameAllowed = lastAllowed != null && lastAllowed == allowed;
            if (lastLabel != null && sameAllowed) {
                int count = (Integer) lastLabel.getClientProperty(PERM_COUNT_KEY) + 1;
                lastLabel.putClientProperty(PERM_COUNT_KEY, count);
                lastLabel.setText(displayStatusText + " \u00D7" + count);
                lastLabel.getParent().revalidate();
                scrollController.scrollToBottom(true);
                return;
            }

            appendPermissionResultBubble(displayStatusText, allowed, 1);
            messagesContainer.revalidate();
            scrollController.scrollToBottom(true);
        });
    }

    /** Appends a permission-result bubble synchronously on the EDT without revalidating or scrolling. */
    private void appendPermissionResultBubble(String displayStatusText, boolean allowed, int count) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color bg = theme.sunkenBackground();
        Color fg = theme.secondary2();

        JLabel lbl = new JLabel(displayStatusText,
                ThemeManager.getIcon(allowed ? "check.svg" : "x.svg", 16),
                SwingConstants.LEFT);
        lbl.setIconTextGap(8);
        lbl.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN,
                ThemeManager.getFont().getSize() - 1f));
        lbl.setForeground(fg);
        lbl.setOpaque(true);
        lbl.setBackground(bg);

        lbl.putClientProperty(PERM_ALLOWED_KEY, allowed);
        lbl.putClientProperty(PERM_COUNT_KEY, Math.max(1, count));

        RoundedPanel rp = new RoundedPanel(12);
        rp.setLayout(new BorderLayout());
        rp.setBackground(bg);
        rp.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 10));
        rp.add(lbl, BorderLayout.CENTER);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.setBorder(BorderFactory.createEmptyBorder(4, 20, 4, 20));
        wrapper.setAlignmentX(Component.LEFT_ALIGNMENT);
        wrapper.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        wrapper.add(rp, BorderLayout.CENTER);

        messagesContainer.add(wrapper);
        messagesContainer.add(Box.createVerticalStrut(4));
    }

    /**
     * Scans the message container backwards and returns the label of the
     * closest preceding permission-result bubble, or {@code null} when the
     * merge should not happen.
     *
     * <p>Invisible components (filtered/blank-swept bubbles, struts) are
     * skipped. Any visible message bubble stops the scan — its content
     * belongs between the two permission results.</p>
     */
    private JLabel findLastPermissionLabel() {
        Component[] comps = messagesContainer.getComponents();
        for (int i = comps.length - 1; i >= 0; i--) {
            Component c = comps[i];
            if (c instanceof Box.Filler || !c.isVisible()) {
                continue;
            }
            JLabel lbl = findPermissionLabel(c);
            if (lbl != null) {
                return lbl;
            }
            if (c instanceof MessageBubble) {
                return null;
            }
        }
        return null;
    }

    /** Unwraps the tagged permission label from a container component, if any. */
    private static JLabel findPermissionLabel(Component c) {
        if (c instanceof JPanel p && p.getComponentCount() == 1) {
            Component inner = p.getComponent(0);
            if (inner instanceof RoundedPanel rp && rp.getComponentCount() == 1
                    && rp.getComponent(0) instanceof JLabel lbl
                    && lbl.getClientProperty(PERM_ALLOWED_KEY) != null) {
                return lbl;
            }
        }
        return null;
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
        lastUserTimestamp = System.currentTimeMillis();
    }

    public void setSessionLoading(boolean loading) {
        this.sessionLoading = loading;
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

    private SessionLoadBuffer newSessionLoadBuffer(String sid) {
        int cap = keepOlderMessages ? 0 : currentMaxMessages();
        PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
        Set<String> seen = seenMessageIdsBySession.computeIfAbsent(sid, k -> ConcurrentHashMap.newKeySet());
        return new SessionLoadBuffer(
                sid,
                cap,
                ignoresMessageIdForStreaming(),
                separateBubblesPerReplayChunk(),
                id -> pinStore != null && pinStore.isPinned(sid, id),
                seen::add);
    }

    public void setSessionProgress(int percent) {
        SwingUtilities.invokeLater(() -> loadingBar.setProgress(percent));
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
        if (!threadCache.isEmpty() && !threadCacheSweepTimer.isRunning()) {
            threadCacheSweepTimer.start();
        }
        revalidate();
        repaint();
        SwingUtilities.invokeLater(viewportBubbleFinalizer::recheck);
    }

    @Override
    public void removeNotify() {
        PlatformBridge.prefStoreSafe().removeChangeListener(scrollSpeedListener);
        viewportBubbleFinalizer.stopTimer();
        threadCacheSweepTimer.stop();
        threadCache.clear();
        cancelCachedRestoreIfInFlight();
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
        this.cachedRestoreFailureHandler = handler;
    }

    /**
     * Captures and GZIP-compresses the current session's messages into the 4-minute thread
     * cache so switching back avoids a full {@code session/load} replay without retaining
     * Swing components or decoded image rasters in memory. EDT only.
     *
     * @return {@code true} if the current thread was cached
     */
    public boolean cacheCurrentThread(long serverGeneration) {
        if (currentSessionId == null || sessionLoading || loadRenderInProgress
                || !messageQueue.isEmpty() || !pendingBuffersBySession.isEmpty()
                || !queuedBubbles.isEmpty() || !queuedMessageIds.isEmpty()) {
            return false;
        }
        if (Boolean.TRUE.equals(messagesContainer.getClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER))) {
            return false;
        }
        Component[] initial = messagesContainer.getComponents();
        if (!hasCacheableChatContent(initial)) {
            return false;
        }
        stopStreaming();
        streamingCoordinator.cleanup();
        flushTimer.stop();
        Component[] content = messagesContainer.getComponents();
        if (!hasCacheableChatContent(content)) {
            return false;
        }
        List<SessionThreadCache.CachedEntry> entries = captureThreadEntries(content);
        if (entries.isEmpty()) {
            return false;
        }
        boolean stored = threadCache.put(currentSessionId,
                new SessionThreadCache.ThreadSnapshot(entries), serverGeneration);
        if (stored && isDisplayable() && !threadCacheSweepTimer.isRunning()) {
            threadCacheSweepTimer.start();
        }
        return stored;
    }

    /** Returns {@code true} when an unexpired cached thread exists for {@code sessionId} and {@code serverGeneration}. */
    public boolean hasCachedThread(String sessionId, long serverGeneration) {
        boolean valid = threadCache.hasValid(sessionId, serverGeneration);
        if (threadCache.isEmpty()) {
            threadCacheSweepTimer.stop();
        }
        return valid;
    }

    /**
     * Decompresses a cached session's message snapshot off-EDT, rebuilds its bubbles in chunks
     * with deferred assistant HTML rendering, and scrolls to the bottom of the thread. EDT only.
     *
     * @return {@code true} if the session was restored from cache
     */
    public boolean restoreCachedThread(String sessionId, long serverGeneration) {
        SessionThreadCache.TakenEntry taken = threadCache.takeRaw(sessionId, serverGeneration);
        if (taken == null) {
            if (threadCache.isEmpty()) {
                threadCacheSweepTimer.stop();
            }
            return false;
        }
        if (threadCache.isEmpty()) {
            threadCacheSweepTimer.stop();
        }

        flushTimer.stop();
        streamingCoordinator.cleanup();
        messageQueue.clear();
        stopStreaming();

        final long restoreGen = ++cachedRestoreGeneration;
        cachedRestoreInFlight = true;
        loadRenderInProgress = true;
        sessionLoading = false;
        currentSessionId = sessionId;

        if (taken.pendingSnapshot() != null) {
            swapContainerForCachedRestore();
            renderRestoredInChunks(taken.pendingSnapshot().entries(), sessionId, restoreGen);
        } else {
            threadCache.decodeAsync(taken.compressedPayload()).whenComplete((snapshot, ex) ->
                    SwingUtilities.invokeLater(() -> {
                        if (restoreGen != cachedRestoreGeneration) {
                            return;
                        }
                        if (ex != null || snapshot == null) {
                            cachedRestoreInFlight = false;
                            isBatchMode = false;
                            loadRenderInProgress = false;
                            loadingBar.hideBar();
                            Consumer<String> failureHandler = cachedRestoreFailureHandler;
                            if (failureHandler != null) {
                                failureHandler.accept(sessionId);
                            }
                            return;
                        }
                        swapContainerForCachedRestore();
                        renderRestoredInChunks(snapshot.entries(), sessionId, restoreGen);
                    }));
        }
        return true;
    }

    private void swapContainerForCachedRestore() {
        pendingBuffersBySession.clear();
        seenMessageIdsBySession.clear();
        viewportBubbleFinalizer.clear();
        isBatchMode = true;
        followStreamBottom = false;
        onboardingStash = null;
        queuedBubbles.clear();
        queuedMessageIds.clear();
        lastUserTimestamp = -1L;

        messagesContainer.removeAll();
        messagesContainer.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
        scrollController.unfixAllMouseWheel();

        sessionStartCard = null;
        cachedMessages = null;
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
            int end = Math.min(offset[0] + LOAD_RENDER_BATCH_SIZE, entries.size());
            for (; offset[0] < end; offset[0]++) {
                try {
                    restoreCachedEntry(entries.get(offset[0]));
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
        TypeFilterApplier.applyVisibilityNow(messagesContainer);
        isBatchMode = false;
        cachedRestoreInFlight = false;
        if (!keepOlderMessages) {
            trimMessages();
        }
        // Restored snapshots are trimmed/partial views, not a full server replay:
        // drop generated IDs added during reconstruction so onSessionLoaded ->
        // flushSessionBuffer -> retainActivePins never prunes stored pins.
        seenMessageIdsBySession.remove(sessionId);
        loadingBar.hideBar();
        messagesContainer.revalidate();
        messagesContainer.repaint();
        scrollController.scrollToBottom(true);
        loadRenderInProgress = false;
        SwingUtilities.invokeLater(viewportBubbleFinalizer::recheck);
        if (!messageQueue.isEmpty() && draining.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::drainMessageQueue);
        }
    }

    private void cancelCachedRestoreIfInFlight() {
        cachedRestoreGeneration++;
        if (cachedRestoreInFlight) {
            cachedRestoreInFlight = false;
            isBatchMode = false;
            loadRenderInProgress = false;
        }
    }

    boolean isLoadRenderInProgressForTest() {
        return loadRenderInProgress;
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
                JLabel permLabel = findPermissionLabel(c);
                if (permLabel != null) {
                    Boolean allowed = (Boolean) permLabel.getClientProperty(PERM_ALLOWED_KEY);
                    Integer count = (Integer) permLabel.getClientProperty(PERM_COUNT_KEY);
                    entries.add(SessionThreadCache.CachedEntry.permission(
                            permLabel.getText(), Boolean.TRUE.equals(allowed), count != null ? count : 1));
                }
            }
        }
        return entries;
    }

    private void restoreCachedEntry(SessionThreadCache.CachedEntry entry) {
        if (entry == null || entry.kind() == null) {
            return;
        }
        switch (entry.kind()) {
            case STARTUP_CARD -> {
                if (entry.startupCard() != null) {
                    StartupInfoBubble card = StartupInfoBubble.fromSnapshot(entry.startupCard());
                    card.setVisible(!MessageFilterManager.isTypeHidden("assistant"));
                    placeStartupCard(card, false);
                }
            }
            case PERMISSION -> appendPermissionResultBubble(
                    defaultString(entry.text()), entry.permissionAllowed(), entry.permissionCount());
            case COMBINED_ACTIVITY -> {
                MessageBubble combined = ToolThoughtCombiner.buildCombinedBubble(
                        entry.segments(), entry.expanded());
                if (combined != null) {
                    addBubbleWithGap(combined, combined.isVisible());
                }
            }
            case MESSAGE -> {
                MessageType type = parseMessageType(entry.messageType());
                Level severity = parseSeverity(entry.severity());
                String text = defaultString(entry.text());
                if (type.isCompaction()) {
                    renderCompactionEntry(new ProcessedMessage.Builder()
                            .messageType(type)
                            .text(text)
                            .messageId(entry.messageId())
                            .toolTitle(entry.toolTitle())
                            .rawText(text)
                            .build());
                } else {
                    // For generated assistant IDs, pass null so addSingleBubble re-derives the
                    // deterministic hash and marks generatedMessageId=true identically.
                    String msgId = entry.generatedMessageId() ? null : entry.messageId();
                    addSingleBubble(type, text, msgId, entry.toolTitle(), false, false, severity);
                }
            }
        }
    }

    private static MessageType parseMessageType(String name) {
        if (name == null || name.isBlank()) {
            return MessageType.agent_message_chunk;
        }
        try {
            return MessageType.valueOf(name);
        } catch (IllegalArgumentException e) {
            return MessageType.agent_message_chunk;
        }
    }

    private static Level parseSeverity(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        try {
            return Level.parse(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Evicts a single session from the thread cache (e.g. on explicit reload). EDT only. */
    public void evictCachedThread(String sessionId) {
        threadCache.evict(sessionId);
        if (threadCache.isEmpty()) {
            threadCacheSweepTimer.stop();
        }
    }

    /** Clears all cached session threads. EDT only. */
    public void clearCachedThreads() {
        threadCache.clear();
        threadCacheSweepTimer.stop();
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
        TypeFilterApplier.apply(cachedMessages, this::setMessages, messagesContainer);
    }

    public void clearMessages() {
        cachedMessages = null;
        // Stop the repeating flush timer off-EDT. The per-bubble streaming
        // finalization (stopStreaming) must run on EDT inside the clear body
        // to safely touch the component tree before removeAll.
        streamingCoordinator.cleanup();
        Runnable clear = () -> {
            // Clear queue/buffers on the EDT: clearing the queue off-EDT and
            // wiping the container a tick later let a racing addMessage()
            // enqueue between the two, leaving ghost bubbles on an empty panel.
            cancelCachedRestoreIfInFlight();
            messageQueue.clear();
            pendingBuffersBySession.clear();
            seenMessageIdsBySession.clear();
            viewportBubbleFinalizer.clear();
            stopStreaming();
            messagesContainer.removeAll();
            sessionStartCard = null;
            if (!sessionLoading && !loadRenderInProgress) {
                loadingBar.hideBar();
            }
            // Chat content may be taller than the viewport; only the welcome screen tracks its height.
            messagesContainer.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
            scrollController.unfixAllMouseWheel();
            lastUserTimestamp = -1L;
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
        String sid = ensureCurrentSessionId();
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

    /**
     * Renders a list of loaded messages across multiple EDT ticks so a large
     * history doesn't freeze the IDE in a single monolithic layout pass.
     * Each tick draws {@link #LOAD_RENDER_BATCH_SIZE} bubbles, then schedules the
     * next chunk via invokeLater. Batch mode stays on across all chunks, so only
     * one revalidate + scroll happens at the very end (avoids O(N^2)).
     * <p>
     * While the chunked render is in flight, live {@link #drainMessageQueue()}
     * is blocked so freshly-arrived SSE deltas can't interleave with the
     * half-drawn history (they're drained right after the render settles). The
     * debounced {@link #flushTimer} is parked for the same reason.
     *
     * @param toRender messages to render (already filtered via tailWithPinned);
     *                 empty list is fine — finalize still runs.
     * @param onDone   run on the EDT after the final chunk (may be null)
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
        flushTimer.stop();
        cachedRestoreGeneration++;
        cachedRestoreInFlight = false;
        loadRenderInProgress = true;
        isBatchMode = true;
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
                // Replace first user message if it matches critical rules verbatim, or drop it
                // when a live startup card already marks the startup prompt for this session.
                if (!seenFirstUserMsg[0] && pm.messageType().isUser() && text.trim().startsWith(criticalRules)) {
                    seenFirstUserMsg[0] = true;
                    StartupInfoBubble activeCard = currentStartupCard();
                    if (activeCard != null && activeCard.phase() != StartupInfoBubble.Phase.NONE) {
                        continue;
                    }
                    pm = ProcessedMessage.createInfo(
                            NbBundle.getMessage(UIBundle.class, "INFO_PostingPreamble"));
                    text = pm.text();
                } else if (pm.messageType().isUser()) {
                    seenFirstUserMsg[0] = true;
                }
                // Fold buffered agent startup banners into the startup card rather than raw markdown.
                if (pm.messageType().isAssistant() && StartupInfoBubble.isStartupMessage(text)) {
                    addStartupInfoBubble(text, false);
                    continue;
                }
                // Per-message guard: one malformed bubble must not abort the
                // chunk chain — an uncaught throw here would leave
                // loadRenderInProgress/isBatchMode stuck and freeze the drain.
                try {
                    if (pm.messageType().isCompaction()) {
                        renderCompactionEntry(pm);
                    } else if (pm.streaming()) {
                        processMessageSections(pm, text, pm.messageType().roleName(), false, true);
                    } else {
                        addSingleBubble(pm.messageType(), text, pm.messageId(), pm.toolTitle(), false, false,
                                pm.severity());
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
                isBatchMode = false;
                trimMessages();
                // Batch adds deferred blank-bubble cleanup per-message; do the
                // single finalize pass now so loaded history drops empty
                // assistant/thought bubbles like the streaming path does.
                // Scan a few recent turns only — blanks can precede the last
                // user turn in multi-turn history, but we bound to recent turns.
                removeBlankBubbles(RECENT_TURNS, true);
                // Assign messageId to assistant bubbles that lack one after reload.
                assignMissingMessageIds();
                loadingBar.hideBar();
                messagesContainer.revalidate();
                scrollController.scrollToBottom(true);
                loadRenderInProgress = false;
                SwingUtilities.invokeLater(viewportBubbleFinalizer::recheck);
                // Always re-arm finalization (300ms after the last chunk) so the
                // tail streaming bubble is finalized even when the render was not
                // entered with the flush timer already running.
                restartFlushTimer();
                if (onDone != null) onDone.run();
                // Drain any live deltas that queued (but couldn't drain) while
                // the render was in flight — ordering preserved: full history,
                // then the new delta(s).
                if (!messageQueue.isEmpty() && draining.compareAndSet(false, true)) {
                    SwingUtilities.invokeLater(this::drainMessageQueue);
                }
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
    private static String displayTextFor(ProcessedMessage pm) {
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

    public void setMessages(List<Message> messages) {
        cachedMessages = (messages != null) ? new ArrayList<>(messages) : null;

        // Populate seen IDs for flushSessionBuffer() stale-pin cleanup (same EDT tick).
        if (messages != null && currentSessionId != null) {
            Set<String> seen = seenMessageIdsBySession
                    .computeIfAbsent(currentSessionId, k -> ConcurrentHashMap.newKeySet());
            for (Message m : messages) {
                if (m.id() != null) seen.add(m.id());
            }
        }

        // Stop the repeating flush timer off-EDT. Actual per-bubble
        // streaming finalization happens inside invokeLater before removeAll.
        streamingCoordinator.cleanup();

        final String sid = currentSessionId;
        if (messages != null) {
            // Hold flushSessionBuffer pin cleanup until chunked render assigns
            // generated assistant IDs (see retainActivePins).
            loadRenderInProgress = true;
        }

        SwingUtilities.invokeLater(() -> {
            // Finalize any in-flight streaming bubbles before removing content.
            stopStreaming();
            // Clear synchronously — avoid clearMessages()'s own invokeLater
            // which would add an extra EDT tick.
            viewportBubbleFinalizer.clear();
            messagesContainer.removeAll();
            messagesContainer.putClientProperty(ScrollablePanel.TRACK_HEIGHT_IF_SHORTER, null);
            scrollController.unfixAllMouseWheel();
            lastUserTimestamp = -1L;

            if (messages != null) {
                // Convert to ProcessedMessage first, then render in chunks so a
                // large history doesn't freeze the EDT in one layout pass.
                List<Message> toRender = tailWithPinned(messages, Message::id, Message::type);
                List<ProcessedMessage> converted = new ArrayList<>(toRender.size());
                for (Message m : toRender) {
                    ProcessedMessage pm = messageTransformer.convert(m);
                    if (!pm.isIgnorable()) {
                        converted.add(pm);
                    }
                }
                renderLoadedInChunks(converted, () -> retainActivePins(sid));
            } else {
                trimMessages();
                messagesContainer.revalidate();
                scrollController.scrollToBottom(true);
            }
        });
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

    /** The assistant bubble already rendered for {@code messageId}, if any (a dot chunk
     *  continues that message rather than starting one of its own). Only harness ids
     *  qualify: a generated id is a text hash, so equal-text messages would collide. */
    private MessageBubble findAssistantBubble(String messageId) {
        Component[] comps = messagesContainer.getComponents();
        for (int i = comps.length - 1; i >= currentTurnStartIndex(comps, 1); i--) {
            if (comps[i] instanceof MessageBubble mb
                    && "assistant".equals(mb.getRole())
                    && !mb.isGeneratedMessageId()
                    && canMergeMessages(messageId, mb.getMessageId())) {
                return mb;
            }
        }
        return null;
    }

    private MessageBubble findLastNonIgnorableBubble() {
        int count = messagesContainer.getComponentCount();
        for (int i = count - 1; i >= 0; i--) {
            Component c = messagesContainer.getComponent(i);
            if (c instanceof MessageBubble mb) {
                if (ProcessedMessage.isIgnorable(mb.getRole(), mb.getRawText())) {
                    continue;
                }

                return mb;
            }
        }

        return null;
    }

    /** Assigns messageId to assistant bubbles that lack one after streaming finalization.
     *  The ID is an XXHash64 hash of (sessionId + fullText), providing
     *  a stable identifier for pinning across reloads. Must run AFTER finalization so
     *  getRawText() returns the complete message text. */
    private void assignMissingMessageIds() {
        String sid = ensureCurrentSessionId();
        if (sid == null) return;
        Set<String> seen = seenMessageIdsBySession.computeIfAbsent(sid, k -> ConcurrentHashMap.newKeySet());
        Component[] all = messagesContainer.getComponents();
        for (Component c : all) {
            if (c instanceof MessageBubble mb && mb.getMessageId() == null
                    && "assistant".equals(mb.getRole())) {
                String text = mb.getRawText();
                if (text != null && !text.isEmpty()) {
                    String generatedId = MessageIdGenerator.generate(sid, text);
                    mb.setMessageId(generatedId);
                    mb.setGeneratedMessageId(true);
                    seen.add(generatedId);
                }
            }
        }
    }

    /**
     * True when the whole text is nothing but dots — the empty-message
     * placeholder some harnesses/models emit between tool calls ("."), which
     * must never become its own bubble. A dot continuing real text is not a
     * placeholder: that bubble already exists and is merged instead.
     */
    static boolean isDotPlaceholder(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) != '.') {
                return false;
            }
        }
        return true;
    }

    static boolean canMergeMessages(String messageId, String existingMessageId) {
        if (messageId == null || existingMessageId == null) {
            return (messageId == null && existingMessageId == null);
        }
        if (messageId.equals(existingMessageId)) {
            return true;
        }
        // Handle streaming suffix IDs like "msg1_0"/"msg1_1" or "msg1-0"/"msg1-1".
        // If one is a strict prefix of the other followed by a separator, merge.
        return messageId.startsWith(existingMessageId + "-") || existingMessageId.startsWith(messageId + "-")
            || messageId.startsWith(existingMessageId + "_") || existingMessageId.startsWith(messageId + "_");
    }

    /**
     * Returns true if the current agent sends streaming chunks with
     * inconsistent or changing messageIds, requiring us to ignore the
     * messageId check during merge decisions.
     */
    private boolean ignoresMessageIdForStreaming() {
        if (ignoresMessageIdForStreamingForTest != null) {
            return ignoresMessageIdForStreamingForTest;
        }
        ProcessControl pc = PlatformBridge.processControl();
        Harness caps = pc != null ? pc.getCapabilities() : null;
        return caps != null && !caps.supportsMessageIds();
    }

    /** Test seam: {@code null} defers to the harness capability, otherwise forces the
     *  id-ignoring (true) or id-strict (false) merge path. */
    void setIgnoresMessageIdForStreamingForTest(Boolean ignores) {
        this.ignoresMessageIdForStreamingForTest = ignores;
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
        this.threadCache = cache;
    }

    /** True when a loaded history must draw every {@code agent_message_chunk} in its
     *  own bubble instead of merging one turn's chunks (Jcode). */
    private boolean separateBubblesPerReplayChunk() {
        ProcessControl pc = PlatformBridge.processControl();
        Harness caps = pc != null ? pc.getCapabilities() : null;
        return caps != null && caps.separateBubblesPerReplayChunk();
    }
}
