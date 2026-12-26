package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.components.messagebubble.BubbleFactory;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

import javax.swing.Box;
import javax.swing.JPanel;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.pattern.SectionSplitPattern;
import github.anandb.netbeans.support.MessageIdGenerator;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.platform.PlatformBridge;

import static org.apache.commons.lang3.StringUtils.defaultString;
import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Renders streamed and replayed messages into bubbles and manages streaming
 * finalization, blank-bubble cleanup, startup cards and compaction entries.
 */
final class MessageEntryRenderer {

    interface Host {
        boolean isBatchMode();

        boolean isAllBlocksExpanded();

        String ensureCurrentSessionId();

        void recordSeen(String sessionId, String messageId);

        void trimMessages();
    }

    /** Tight within one speaker's run, open across a speaker change. */
    private static final int SAME_GROUP_GAP = 2;
    private static final int TURN_GAP = 8;

    private final Host host;
    private final JPanel messagesContainer;
    private final ScrollController scrollController;
    private final StreamingCoordinator streamingCoordinator;
    private final ViewportBubbleFinalizer viewportBubbleFinalizer;
    private final QueuedMessageTracker queuedMessages;
    private final PermissionResultView permissionView;

    /** The startup card of the session on screen; EDT only. */
    private StartupInfoBubble sessionStartCard;
    private boolean followStreamBottom;
    private long lastUserTimestamp = -1L;

    /** Test seam for {@link #ignoresMessageIdForStreaming()}. */
    private Boolean ignoresMessageIdForStreamingForTest;

    MessageEntryRenderer(Host host,
                         JPanel messagesContainer,
                         ScrollController scrollController,
                         StreamingCoordinator streamingCoordinator,
                         ViewportBubbleFinalizer viewportBubbleFinalizer,
                         QueuedMessageTracker queuedMessages,
                         PermissionResultView permissionView) {
        this.host = host;
        this.messagesContainer = messagesContainer;
        this.scrollController = scrollController;
        this.streamingCoordinator = streamingCoordinator;
        this.viewportBubbleFinalizer = viewportBubbleFinalizer;
        this.queuedMessages = queuedMessages;
        this.permissionView = permissionView;
    }

    boolean isFollowingStreamBottom() {
        return followStreamBottom;
    }

    void resetFollowStreamBottom() {
        followStreamBottom = false;
    }

    void recordUserMessageSent() {
        lastUserTimestamp = System.currentTimeMillis();
    }

    void resetLastUserTimestamp() {
        lastUserTimestamp = -1L;
    }

    void clearStartupCard() {
        sessionStartCard = null;
    }

    void processMessageOnEDT(ProcessedMessage pm, boolean replay) {
        String text = SessionReplayCoordinator.displayTextFor(pm);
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
            host.trimMessages();
            return;
        }

        if (pm.messageType().isCompaction()) {
            renderCompactionEntry(pm);
            host.trimMessages();
            return;
        }

        if (pm.streaming()) {
            // Unbuffered loading (no trimming cap) drains replay chunks through this
            // path too; the flag captured at enqueue marks them as history, not live output.
            processMessageSections(pm, text, role, wasAtBottom, replay);
        } else {
            stopStreaming();
            if (pm.messageType().isAssistant() && MessageMergePolicy.isDotPlaceholder(text)) {
                return;
            }
            addSingleBubble(pm.messageType(), text, pm.messageId(), pm.toolTitle(), false, wasAtBottom,
                    pm.severity());
        }
        host.trimMessages();
    }

    /**
     * Shows the agent's own startup banner on the session's startup card. The banner folds into the
     * card the session already has; a replayed session has none yet, so it gets a banner-only card.
     */
    void addStartupInfoBubble(String text, boolean wasAtBottom) {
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
    StartupInfoBubble startupCard() {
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
    void settleStartupCard() {
        StartupInfoBubble card = currentStartupCard();
        if (card != null) {
            card.markReady();
        }
    }

    /** The startup card still on screen, or {@code null} once the thread was cleared or rebuilt. */
    StartupInfoBubble currentStartupCard() {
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
    void processMessageSections(ProcessedMessage pm, String text, String role, boolean wasAtBottom,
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
                        canMerge = MessageMergePolicy.canMergeMessages(pm.messageId(), lastBubble.getMessageId())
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
                            canMerge = MessageMergePolicy.canMergeMessages(pm.messageId(), lastBubble.getMessageId());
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
                } else if (MessageMergePolicy.isDotPlaceholder(part)) {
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
                    lastBubble.finalizeStreaming(!host.isBatchMode() && host.isAllBlocksExpanded());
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

    void addSingleBubble(MessageType type, String text, String messageId, String toolTitle,
            boolean streaming, boolean wasAtBottom, Level severity) {

        // Permission grouping is resolved at addPermissionResult() time by
        // scanning the container for the last visible permission wrapper, so
        // no reset is needed here — bubbles that are later hidden, blank-swept
        // or combined no longer break consecutive permission results.
        boolean visible = !MessageFilterManager.isTypeHidden(type.roleName());

        // Sweep orphaned streaming JTextAreas before creating new bubble. Skip in batch mode.
        if (!host.isBatchMode()) {
            sweepStreamingBubbles(wasAtBottom);
        }

        // Tool/thought messages create individual bubbles immediately (not accumulated).
        // On session reload (isBatchMode), keep tool/thought panes collapsed so their
        // bodies stay unmaterialized until the user expands them after reload.
        if (type.isTool() || type.isThought()) {
            MessageBubble bubble = BubbleFactory.createToolThoughtBubble(type, text, messageId, toolTitle, streaming);
            if (!streaming && host.isAllBlocksExpanded() && !host.isBatchMode()) {
                bubble.toggleAllBlocks(true);
            }
            addBubbleWithGap(bubble, visible);

            // Non-streaming: run the same finalize step the streaming path gets,
            // so both agree on which bubbles survive. Streaming defers to
            // deferred-finalize/removeBlankBubbles at stopStreaming().
            if (!streaming) {
                finalizeNonStreaming(wasAtBottom);
            } else if (wasAtBottom && !host.isBatchMode()) {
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
            ToolThoughtCombiner.combine(messagesContainer, !host.isBatchMode() && host.isAllBlocksExpanded(),
                    scrollController);
            permissionView.mergeAdjacent();
        }

        String sid = host.ensureCurrentSessionId();

        // Generate messageId for non-streaming assistant messages that lack one.
        // Streaming messages get their ID assigned after finalization in assignMissingMessageIds().
        boolean generatedId = false;
        if (type.isAssistant() && messageId == null && !streaming && sid != null) {
            messageId = MessageIdGenerator.generate(sid, text);
            generatedId = true;
            // Add to seen set so retainPinned() doesn't remove pins for this ID
            host.recordSeen(sid, messageId);
        }

        boolean deferHtml = host.isBatchMode() && !streaming && type.isAssistant();
        MessageBubble bubble = BubbleFactory.createRoleBubble(type, text, messageId, toolTitle, streaming, sid,
                severity, deferHtml);
        bubble.setGeneratedMessageId(generatedId);
        if (deferHtml) {
            viewportBubbleFinalizer.track(bubble);
        } else if (!streaming && host.isAllBlocksExpanded()
                && (type.isAssistant() || (type == MessageType.notice && !host.isBatchMode()))) {
            bubble.toggleAllBlocks(true);
        }

        // A user message can be nothing but harness-injected metadata (a bare
        // <metadata> echo or a replayed preamble); never draw it. User text
        // renders immediately, so decide here rather than waiting for a finalize
        // that may never come. Standalone <system-reminder>/<system-notice> echoes
        // arrive as tool messages already (MessageTypeRegistry reclassifies them).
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
        if ("user".equals(type.roleName()) && queuedMessages.isQueued(messageId)) {
            bubble.setQueued(true);
            queuedMessages.track(messageId, bubble);
        }

        addBubbleWithGap(bubble, visible);
        // Non-streaming: run the same finalize step as the streaming path.
        // Streaming: deferred-finalize handles layout/blanks at stopStreaming().
        if (!streaming) {
            finalizeNonStreaming(wasAtBottom);
        } else if (wasAtBottom && !host.isBatchMode()) {
            scrollController.scrollToBottom(true);
        }
        // User bubbles always pin to bottom — the user just sent a message,
        // so the latest content must be visible regardless of prior scroll.
        if (type.isUser() && !host.isBatchMode()) {
            scrollController.scrollToBottom(true);
        }
        if (streaming) {
            startStreamingWithCooldown(bubble);
        }
    }

    /**
     * Shows the action icons of any assistant bubble currently under the
     * pointer. Wheel scrolling (and programmatic scrolls) move content without
     * mouse events, so a bubble can hover under a stationary pointer with no
     * {@code mouseEntered}; each bubble's own check is a cheap bounds test and
     * only the bubble actually under the pointer reacts.
     */
    void checkHoveredBubble() {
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
    void renderCompactionEntry(ProcessedMessage pm) {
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
        if (!host.isBatchMode() && scrollController.isAtBottom()) {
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
        bubble.scheduleStreamingCooldown(host.isAllBlocksExpanded());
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
     * a single pass at the end of the chunked replay render.
     */
    private void finalizeNonStreaming(boolean wasAtBottom) {
        if (!host.isBatchMode()) {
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

    void stopStreaming() {
        // Already on EDT — do NOT wrap in invokeLater (creates race with late SSE deltas).
        boolean anyFinalized = false;
        boolean wasAtBottom = followStreamBottom || scrollController.isAtBottom();

        MessageBubble activeBubble = streamingCoordinator.stopStreaming();
        // The turn is over: following must not force-scroll the next turn's first flush.
        followStreamBottom = false;
        if (activeBubble != null) {
            activeBubble.flushUpdate(true);
            if (activeBubble.streamingFlagsSet()) {
                activeBubble.finalizeStreaming(host.isAllBlocksExpanded(), true);
            } else if (activeBubble.hasStreamingTextArea()) {
                // Boolean flags corrupted mid-finalize; force finalize via JTextArea presence.
                activeBubble.forceFinalize(host.isAllBlocksExpanded());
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
    boolean removeBlankBubbles(int recentTurns, boolean wasAtBottom) {
        Component[] all = messagesContainer.getComponents();
        // Only recent turns (after the last few user bubbles) can contain blanks.
        int start = currentTurnStartIndex(all, recentTurns);
        List<MessageBubble> blankBubbles = new ArrayList<>();
        for (int i = start; i < all.length; i++) {
            if (all[i] instanceof MessageBubble mb) {
                String role = mb.getRole();
                String raw = mb.getRawText();
                if (("assistant".equals(role) || "thought".equals(role))
                        && (isBlank(raw) || ("assistant".equals(role)
                        && MessageMergePolicy.isDotPlaceholder(raw)))) {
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
                    mb.finalizeStreaming(host.isAllBlocksExpanded(), true);
                } else {
                    // Flags corrupted — finalizeStreaming would short-circuit
                    // because it checks the private isStreaming flag directly.
                    mb.forceFinalize(host.isAllBlocksExpanded());
                }
                anyFinalized = true;
            } else if (flagSaysStreaming) {
                // No JTextArea (tool/thought content-updater path),
                // but flags still say streaming. Normal finalize.
                mb.flushUpdate(true);
                mb.finalizeStreaming(host.isAllBlocksExpanded(), true);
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

    void restoreCachedEntry(SessionThreadCache.CachedEntry entry) {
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
            case PERMISSION -> permissionView.appendPermissionResultBubble(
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

    /** The assistant bubble already rendered for {@code messageId}, if any. */
    private MessageBubble findAssistantBubble(String messageId) {
        Component[] comps = messagesContainer.getComponents();
        for (int i = comps.length - 1; i >= currentTurnStartIndex(comps, 1); i--) {
            if (comps[i] instanceof MessageBubble mb
                    && "assistant".equals(mb.getRole())
                    && !mb.isGeneratedMessageId()
                    && MessageMergePolicy.canMergeMessages(messageId, mb.getMessageId())) {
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

    /** Assigns messageId to assistant bubbles that lack one after streaming finalization. */
    void assignMissingMessageIds() {
        String sid = host.ensureCurrentSessionId();
        if (sid == null) return;
        Component[] all = messagesContainer.getComponents();
        for (Component c : all) {
            if (c instanceof MessageBubble mb && mb.getMessageId() == null
                    && "assistant".equals(mb.getRole())) {
                String text = mb.getRawText();
                if (text != null && !text.isEmpty()) {
                    String generatedId = MessageIdGenerator.generate(sid, text);
                    mb.setMessageId(generatedId);
                    mb.setGeneratedMessageId(true);
                    host.recordSeen(sid, generatedId);
                }
            }
        }
    }

    /**
     * Returns true if the current agent sends streaming chunks with
     * inconsistent or changing messageIds, requiring us to ignore the
     * messageId check during merge decisions.
     */
    boolean ignoresMessageIdForStreaming() {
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

    /** True when a loaded history must draw every {@code agent_message_chunk} in its
     *  own bubble instead of merging one turn's chunks (Jcode). */
    boolean separateBubblesPerReplayChunk() {
        ProcessControl pc = PlatformBridge.processControl();
        Harness caps = pc != null ? pc.getCapabilities() : null;
        return caps != null && caps.separateBubblesPerReplayChunk();
    }
}
