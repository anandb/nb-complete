package github.anandb.netbeans.ui.components.session;

import github.anandb.netbeans.ui.common.UIUtils;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.contract.PinnedMessageControl;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.UpdateDispatcher;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ConfigOptionConverter;
import github.anandb.netbeans.model.ModeAgentMapping;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnEndDecision;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TempImageDir;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.plan.PlanPanel;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.components.assistant.ChatLayoutBuilder;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.platform.ProcessService;
import github.anandb.netbeans.ui.platform.ProjectContext;
import github.anandb.netbeans.ui.components.welcome.McpStatusText;

/**
 * Handles all SessionListener callbacks, updating the chat panel, session dropdown,
 * status bar, and config controls. Replaces the corresponding methods in AssistantTopComponent.
 */
// DSL-CONTROLLER: not a view — session lifecycle bridge (refresh / load / new /
// rename / archive). Stays imperative; the toolbar buttons it toggles are
// kept imperative.
public class SessionLifecycleHandler implements SessionListener {

    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();
    private final ProjectContext projectContext = PlatformBridge.projectContextSafe();
    private final ProcessService processService = PlatformBridge.processServiceSafe();

    private static final Logger LOG = Logger.from(SessionLifecycleHandler.class);

    /** How long a harness status notice stays on the status label when idle. */
    private static final int STATUS_NOTICE_MS = 5000;

    private final ChatThreadPanel chatPanel;
    private final JComboBox<SessionItem> sessionDropdown;
    private final JButton hideBtn;
    private final JButton newSessionBtn;
    private final JButton renameSessionBtn;
    private final ConfigPanelController configPanelController;
    private final PlaceholderTextArea inputArea;
    private final StatusController statusController;

    /** Live plan slideout docked above the message thread. */
    private final PlanPanel planPanel;

    // Callbacks to AssistantTopComponent for operations kept there
    private final Consumer<JComponent> newSessionStarter;
    private final Consumer<String> tabNameUpdater;
    private final Consumer<String> cwdLabelUpdater;
    private final Consumer<Boolean> sessionStateHandler;
    private final Consumer<Boolean> optionsPanelToggler;

    // Dismisses stuck permission/config-confirm panels on session error (server
    // crash) so the chat input is never left disabled.
    private final Runnable pendingUiCleanup;

    // Shared mutable state
    private boolean optionsPanelCollapsed = true;
    private boolean isSwitchingSessionDropdown = false;
    private volatile boolean turnEnded = false;
    private Supplier<Boolean> onTurnEndedCallback;

    /**
     * True while a user {@code session/prompt} is in flight. Cursor (interleaved)
     * accepts a new prompt while the previous one is still running and then
     * completes the old RPC with {@code stopReason=cancelled}. That completion
     * must not re-enable the input: SSE for the live prompt is still streaming.
     */
    private volatile boolean userPromptInFlight = false;
    private volatile String userPromptSessionId;

    /** True while waiting for the preamble response on a new session.
     *  Keeps the progress bar visible until the preamble turn ends. */
    private volatile boolean pendingPreambleResponse = false;

    /** True while the WelcomeScreen (session-list view) is displayed instead of chat messages.
     *  Set when onSessionListUpdated shows the WelcomeScreen; cleared when a session is loaded.
     *  Used to restore the chat panel when archived sessions become visible via the toggle. */
    private boolean showingWelcomeScreen = false;

    /** Session id of the most recent fallback auto-load attempt. A failed
     *  auto-load re-triggers onSessionListUpdated (via the load-failure
     *  re-sync), which would re-select the same dead session forever; the
     *  fallback skip condition breaks that loop. Reset when a load succeeds. */
    private String lastAutoLoadSessionId;

    /** Outgoing session already stashed or skipped by {@link #switchToSession(String)},
     *  so the subsequent {@link #onSessionStarted(String)} does not reverse the decision. */
    private String handledOutgoingSessionId;

    public SessionLifecycleHandler(
            ChatThreadPanel chatPanel,
            JComboBox<SessionItem> sessionDropdown,
            JButton hideBtn,
            JButton newSessionBtn,
            JButton renameSessionBtn,
            ConfigPanelController configPanelController,
            PlaceholderTextArea inputArea,
            StatusController statusController,
            PlanPanel planPanel,
            Consumer<JComponent> newSessionStarter,
            Consumer<String> tabNameUpdater,
            Consumer<String> cwdLabelUpdater,
            Consumer<Boolean> sessionStateHandler,
            Consumer<Boolean> optionsPanelToggler,
            Runnable pendingUiCleanup) {
        this.chatPanel = chatPanel;
        this.sessionDropdown = sessionDropdown;
        this.hideBtn = hideBtn;
        this.newSessionBtn = newSessionBtn;
        this.renameSessionBtn = renameSessionBtn;
        this.configPanelController = configPanelController;
        this.inputArea = inputArea;
        this.statusController = statusController;
        this.planPanel = planPanel;
        this.newSessionStarter = newSessionStarter;
        this.tabNameUpdater = tabNameUpdater;
        this.cwdLabelUpdater = cwdLabelUpdater;
        this.sessionStateHandler = sessionStateHandler;
        this.optionsPanelToggler = optionsPanelToggler;
        this.pendingUiCleanup = pendingUiCleanup;
        if (chatPanel != null) {
            chatPanel.setCachedRestoreFailureHandler(failedId -> {
                if (failedId != null && failedId.equals(chatPanel.getCurrentSessionId())
                        && sessionService != null && sessionService.get() != null) {
                    sessionService.get().loadSession(failedId);
                }
            });
        }
    }

    /**
     * Provider retry text: "Retrying in 5s (attempt 2)" plus the provider's own message when
     * it sent one. The countdown is advisory; an unparseable or past time is omitted.
     */
    private static String retryMessage(int attempt, String nextRetryAt, String detail) {
        boolean hasDetail = detail != null && !detail.isBlank();
        long seconds = secondsUntil(nextRetryAt);
        if (seconds > 0) {
            return hasDetail
                    ? UIUtils.msg("STATUS_RetryingInDetail", seconds, attempt, detail)
                    : UIUtils.msg("STATUS_RetryingIn", seconds, attempt);
        }
        return hasDetail
                ? UIUtils.msg("STATUS_RetryingDetail", attempt, detail)
                : UIUtils.msg("STATUS_Retrying", attempt);
    }

    /** Seconds until an ISO-8601 instant, or -1 when absent, unparseable or already past. */
    private static long secondsUntil(String isoTimestamp) {
        if (isoTimestamp == null || isoTimestamp.isBlank()) {
            return -1;
        }
        try {
            long millis = Duration.between(Instant.now(), Instant.parse(isoTimestamp)).toMillis();
            return millis > 0 ? (millis + 999) / 1000 : -1;
        } catch (DateTimeParseException invalid) {
            return -1;
        }
    }

    /**
     * Runs {@code action} on the EDT unless the user has switched away from {@code sessionId}.
     * A late callback for a session that is no longer current is dropped.
     */
    private void runForSession(String sessionId, Runnable action) {
        SwingUtilities.invokeLater(() -> {
            String currentId = sessionService.get().getCurrentSessionId();
            if (sessionId != null && !sessionId.equals(currentId)) {
                return;
            }
            action.run();
        });
    }

    /** Starts a chat from the welcome screen: one project binds directly, several ask which one. */
    private void startNewChat() {
        newSessionStarter.accept(sessionDropdown);
    }

    /** An example prompt has no session to land in yet: draft it in the composer, then start
     *  the chat, so the user only has to press Enter once the session is ready. */
    private void startNewChatWithPrompt(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            startNewChat();
            return;
        }
        inputArea.setText(prompt);
        inputArea.setCaretPosition(prompt.length());
        startNewChat();
    }

    public boolean isOptionsPanelCollapsed() {
        return optionsPanelCollapsed;
    }

    public void setOptionsPanelCollapsed(boolean collapsed) {
        optionsPanelCollapsed = collapsed;
    }

    /** Reset turn-ended flag when a new message is sent. */
    public void onNewMessageSent() {
        turnEnded = false;
    }

    /** Marks a user {@code session/prompt} as in flight (not preamble/reconnect). */
    public void onUserPromptSent() {
        String sessionId = sessionService.get().getCurrentSessionId();
        // Start through the same port instance the turn-end callbacks use: the bridge's
        // static accessor can return a no-op dummy, leaving the turn untracked.
        sessionService.get().onTurnStarted(sessionId);
        userPromptSessionId = sessionId;
        userPromptInFlight = true;
        turnEnded = false;
    }

    public void setOnTurnEndedCallback(Supplier<Boolean> callback) {
        this.onTurnEndedCallback = callback;
    }

    @Override
    public void onInternalMessageSent() {
        onNewMessageSent();
        // Only show Stop when the service would honor it; an untracked internal prompt
        // has no turn to cancel.
        SwingUtilities.invokeLater(() -> statusController.updateButtonState(
                sessionService.get().canStopMessage()));
    }

    @Override
    public void onInternalMessageSent(String sessionId) {
        if (sessionId != null && !sessionId.equals(sessionService.get().getCurrentSessionId())) {
            return;
        }
        onInternalMessageSent();
    }

    @Override
    public void onInternalMessageDone() {
        onInternalMessageDone(sessionService.get().getCurrentSessionId());
    }

    @Override
    public void onInternalMessageDone(String sessionId) {
        if (userPromptInFlight) {
            LOG.info("Skipping internal prompt done; user turn still streaming");
            return;
        }
        if (sessionId != null && !sessionId.equals(sessionService.get().getCurrentSessionId())) {
            return;
        }
        onMessageDone(sessionId);
        SwingUtilities.invokeLater(() -> {
            statusController.updateButtonState(false);
            statusController.stopThinking();
        });
    }

    /** True once an end-of-turn signal arrived, or a session load completed. */
    public boolean isTurnEnded() {
        return turnEnded;
    }

    /** Marks the owning prompt done and clears only that session's turn. */
    public void onMessageDone() {
        String sessionId = userPromptSessionId;
        if (sessionId == null) {
            sessionId = sessionService.get().getCurrentSessionId();
        }
        onMessageDone(sessionId);
    }

    private void onMessageDone(String sessionId) {
        if (userPromptInFlight && userPromptSessionId != null
                && sessionId != null && !sessionId.equals(userPromptSessionId)) {
            return;
        }
        LOG.info("onMessageDone called (turnEnded -> true, triggering onTurnEnded)");
        userPromptInFlight = false;
        userPromptSessionId = null;
        turnEnded = true;
        statusController.disarmRunWatchdog();
        endTurn(sessionId);
    }

    /** Turn transitions are local and non-blocking; no protocol I/O runs on the EDT. */
    private void endTurn(String sessionId) {
        if (sessionService != null && sessionService.get() != null) {
            sessionService.get().onTurnEnded(sessionId);
        }
    }


    /**
     * Switches to {@code sessionId}. When the chat panel holds an unexpired (4-minute)
     * cached snapshot for the current server generation and the session is still live,
     * refreshes the bubbles from cache and scrolls to the bottom first, then activates
     * the session (issuing {@code session/resume} afterward if supported). Otherwise
     * falls back to a full {@code session/load}. Must be called on the EDT.
     */
    public boolean switchToSession(String sessionId) {
        return switchToSession(sessionId, null);
    }

    /** Switches to the session snapshot, using its own project directory. */
    public boolean switchToSession(Session session) {
        return switchToSession(session != null ? session.id() : null, session);
    }

    private boolean switchToSession(String sessionId, Session explicitSession) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        SessionControl sc = sessionService.get();
        String outgoingId = chatPanel.getCurrentSessionId();
        boolean sameDisplayedSession = !showingWelcomeScreen && sessionId.equals(outgoingId);
        // Capture turn activity BEFORE loadSession/activateCachedSession clears turn state.
        boolean outgoingTurnActive = sc.isTurnActive() || userPromptInFlight;
        long generation = currentServerGeneration();
        boolean outgoingHandled = false;
        boolean stashedOutgoing = false;
        boolean explicit = explicitSession != null;
        boolean canActivate = explicit
                ? sc.canActivateCachedSession(explicitSession)
                : sc.canActivateCachedSession(sessionId);

        if (!sameDisplayedSession && chatPanel.hasCachedThread(sessionId, generation)
                && canActivate) {
            if (outgoingId != null) {
                outgoingHandled = true;
                stashedOutgoing = stashOrEvictOutgoing(outgoingId, outgoingTurnActive, generation);
            }
            // Prime stored pins and temp image session dir BEFORE restoring bubbles.
            TempImageDir.setSession(sessionId);
            PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
            if (pinStore != null) {
                pinStore.loadSession(sessionId);
            }
            if (chatPanel.restoreCachedThread(sessionId, generation)) {
                String prevAutoLoad = lastAutoLoadSessionId;
                boolean prevWelcome = showingWelcomeScreen;
                lastAutoLoadSessionId = null;
                showingWelcomeScreen = false;
                boolean activated = explicit
                        ? sc.activateCachedSession(explicitSession)
                        : sc.activateCachedSession(sessionId);
                if (activated) {
                    handledOutgoingSessionId = null;
                    return true;
                }
                // Activation was declined (e.g. concurrent state change); fall back to full load.
                boolean loaded = explicit
                        ? sc.loadSession(explicitSession)
                        : sc.loadSession(sessionId);
                if (loaded) {
                    return true;
                }
                // Both activation and full load were declined: roll back optimistic UI restore.
                lastAutoLoadSessionId = prevAutoLoad;
                showingWelcomeScreen = prevWelcome;
                TempImageDir.setSession(outgoingId);
                if (pinStore != null && outgoingId != null) {
                    pinStore.loadSession(outgoingId);
                }
                if (!stashedOutgoing || !chatPanel.restoreCachedThread(outgoingId, generation)) {
                    chatPanel.clearMessages();
                    chatPanel.setSessionId(outgoingId);
                }
                return false;
            }
            TempImageDir.setSession(outgoingId);
            if (pinStore != null && outgoingId != null) {
                pinStore.loadSession(outgoingId);
            }
        }

        boolean started = explicit
                ? sc.loadSession(explicitSession)
                : sc.loadSession(sessionId);
        if (started) {
            if (!sameDisplayedSession && outgoingId != null) {
                handledOutgoingSessionId = outgoingId;
                if (!outgoingHandled) {
                    stashOrEvictOutgoing(outgoingId, outgoingTurnActive, generation);
                }
            }
        } else {
            handledOutgoingSessionId = null;
            if (stashedOutgoing) {
                chatPanel.evictCachedThread(outgoingId);
            }
        }
        return started;
    }

    private boolean stashOrEvictOutgoing(String outgoingId, boolean outgoingTurnActive, long generation) {
        if (outgoingId == null) {
            return false;
        }
        if (outgoingTurnActive) {
            chatPanel.evictCachedThread(outgoingId);
            return false;
        }
        return chatPanel.cacheCurrentThread(generation);
    }

    private long currentServerGeneration() {
        ProcessControl proc = processService != null ? processService.get() : null;
        return proc != null ? proc.serverGeneration() : 0L;
    }

    // ---------------------------------------------------------------
    // SessionListener implementation
    // ---------------------------------------------------------------

    @Override
    public void onSessionUpdate(SessionUpdate update) {
        MessageType messageType = update.update() != null ? update.update().type() : null;
        String type = messageType != null ? messageType.name() : null;
        String msgId = update.update() != null ? update.update().messageId() : null;
        LOG.fine("UI received session update: type={0}, msgId={1}", type, msgId);

        // Any inbound session/update for the CURRENT session proves the run is alive.
        // Updates from a switched-away session (SSE race guard, same check as
        // displayMessage) must not reset this run's stall clock.
        String updSessionId = update.sessionId();
        if (updSessionId == null || updSessionId.equals(sessionService.get().getCurrentSessionId())) {
            statusController.touchRunActivity();
        }

        if (messageType == MessageType.state_update) {
            handleV2StateUpdate(update, updSessionId);
            return;
        }

        PlatformBridge.serviceSafe(UpdateDispatcher.class).handle(update, new UIHandler() {
            @Override
            public void displayMessage(ProcessedMessage msg) {
                SwingUtilities.invokeLater(() -> {
                    // Guard: user may have switched sessions between the SSE
                    // check in handleSseUpdate and EDT execution. Dropping a
                    // late message is safe; showing it in the wrong session is
                    // a visible data corruption.
                    if (updSessionId != null) {
                        String currentId = sessionService.get().getCurrentSessionId();
                        if (!updSessionId.equals(currentId)) {
                            return;
                        }
                    }
                    chatPanel.addMessage(msg);
                });
            }

            @Override
            public void updateConfig(List<SessionConfigOption> options) {
                if (options != null) {
                    configPanelController.updateConfigControls(options);
                }
            }

            @Override
            public void refreshSessions() {
                sessionService.get().refreshSessions();
            }

            @Override
            public void updateUsage(long used, long size) {
                // Persist so the value survives session reload
                if (updSessionId != null) {
                    sessionService.get().setContextUsage(updSessionId, used, size);
                }
                SwingUtilities.invokeLater(() ->
                    statusController.setContextUsage(used, size)
                );
            }

            @Override
            public void updatePlan(List<PlanEntry> entries) {
                runForSession(updSessionId, () -> planPanel.setEntries(updSessionId, entries));
            }

            @Override
            public void updatePlanItems(String planId, List<PlanEntry> entries) {
                runForSession(updSessionId, () -> planPanel.setPlanItems(updSessionId, planId, entries));
            }

            @Override
            public void updatePlanMarkdown(String planId, String content, String path) {
                runForSession(updSessionId,
                        () -> planPanel.setPlanMarkdown(updSessionId, planId, content, path));
            }

            @Override
            public void removePlan(String planId) {
                runForSession(updSessionId, () -> planPanel.removePlan(planId));
            }

            @Override
            public void showStatus(String message) {
                if (message == null || message.isBlank()) {
                    return;
                }
                runForSession(updSessionId,
                        () -> statusController.showStatusNotice(message, STATUS_NOTICE_MS));
            }

            @Override
            public void onSystemNotice(String level, String message) {
                if (message == null || message.isBlank()) {
                    return;
                }
                // Global notices carry no session id; runForSession(null, ...) still fires.
                // Honor the harness's severity where a bubble type exists: "error" renders
                // the red error bubble, every other level (warning, info, absent) stays in
                // the calm info style because no warning bubble type exists and the red
                // fill would overstate a rate-limit wait.
                boolean isError = "error".equalsIgnoreCase(level);
                runForSession(updSessionId, () -> chatPanel.addMessage(isError
                        ? ProcessedMessage.createError(MessageType.error_response, message, null, null)
                        : ProcessedMessage.createInfo(message)));
            }

            @Override
            public void onSteerQueued(String sessionId, String messageId, boolean queued) {
                if (messageId == null) {
                    return;
                }
                SwingUtilities.invokeLater(() -> {
                    // Same race guard as showStatus: a late steer notification for a
                    // session the user has left must not touch this thread.
                    String currentId = sessionService.get().getCurrentSessionId();
                    if (sessionId != null && !sessionId.equals(currentId)) {
                        return;
                    }
                    chatPanel.setMessageQueued(messageId, queued);
                });
            }

            @Override
            public void showRetryStatus(int attempt, String nextRetryAt, String detail) {
                if (attempt <= 0) {
                    // The retry cleared: the scheduled attempt fired and the turn is live again.
                    runForSession(updSessionId, () -> statusController.setStatus("STATUS_Responding"));
                    return;
                }
                String message = retryMessage(attempt, nextRetryAt, detail);
                runForSession(updSessionId,
                        () -> statusController.showStatusNotice(message, STATUS_NOTICE_MS));
            }

        });

        // Status updates
        Boolean isThinking = update.isThinking();
        if (isThinking != null) {
            SwingUtilities.invokeLater(() -> {
                if (isThinking) {
                    statusController.setStatus("STATUS_Thinking");
                    statusController.startThinking();
                } else {
                    String current = statusController.getStatusText();
                    String thinking = UIUtils.msg("STATUS_Thinking");
                    if (current != null && current.contains(thinking.replace(".", "").trim())) {
                        statusController.setStatus("STATUS_Responding");
                    }
                }
            });
        }

        // End of turn signals: responding_finished/end_turn (also authoritative
        // via the RPC result's stopReason — see MessageSender).
        // NOTE: available_commands_update is deliberately NOT an end-of-turn
        // signal: queueing agents (goose, OpenCode 2.x before 2.2.7) emit it at the START of a
        // turn, and treating it as turn-end set turnEnded=true mid-stream — the next
        // user message then bypassed the queue guard and hit the agent while the
        // first prompt was still in flight, which drops the in-flight prompt and
        // wedges the session. For steering agents it does prove the session is live,
        // so it may clear the pending-preamble wait early (progress bar + buffered
        // messages) without touching turnEnded.
        ProcessControl proc = processService != null ? processService.get() : null;
        Harness caps = proc == null ? null : proc.getCapabilities();
        boolean queueingAgent = caps != null && caps.requiresMessageQueue();
        TurnEndDecision decision = TurnEndDecision.of(messageType, queueingAgent);
        boolean endOfTurn = decision.endOfTurn();
        boolean preambleReady = decision.preambleReady();
        if (endOfTurn) {
            LOG.fine("SSE turn-end signal received: type={0} (this confirms SSE path WORKS)", type);
            turnEnded = true;
        }

        // Preamble wait done: on end-of-turn for all agents, or early via
        // available_commands_update for interleaved agents.
        if ((endOfTurn || preambleReady) && pendingPreambleResponse) {
            pendingPreambleResponse = false;
            SwingUtilities.invokeLater(() -> {
                chatPanel.setSessionLoading(false);
                chatPanel.flushSessionBuffer();
                chatPanel.settleStartupCard();
            });
        }

        if (endOfTurn) {
            // The SSE signal is authoritative for the session service too (the RPC
            // result may be lost or arrive late): clear the in-flight turn so a
            // transcript export is never left permanently refused.
            endTurn(updSessionId);
            // Debounce finalization via the panel's shared flush timer (reset on
            // every processed message), so it fires 300ms after the last one drains.
            // Also re-enable send/toolbar here — the RPC result may be lost or
            // arrive late, and this SSE signal is the authoritative end of turn.
            SwingUtilities.invokeLater(() -> {
                chatPanel.restartFlushTimer();
                statusController.disarmRunWatchdog();
                // Always show Ready/Go. If messages were flushed,
                // a delayed timer will switch back to Sending/Stop.
                statusController.updateButtonState(false);
                statusController.stopThinking();
                if (onTurnEndedCallback != null) {
                    onTurnEndedCallback.get();
                }
            });
        }
    }

    /** ACP v2 foreground state: only an active turn's idle state ends the turn. */
    private void handleV2StateUpdate(SessionUpdate update, String sessionId) {
        SessionUpdate.UpdateData data = update.update();
        String state = data != null ? data.state() : null;
        if (state == null || state.isBlank()) {
            return;
        }
        if ("running".equalsIgnoreCase(state) || "requires_action".equalsIgnoreCase(state)) {
            return;
        }
        if (!"idle".equalsIgnoreCase(state)) {
            // Vendor states such as _crow/... are progress, not a completion.
            return;
        }
        SessionControl sc = sessionService.get();
        boolean active = userPromptInFlight || (sc != null && sc.isTurnActive());
        if (!active) {
            // New/resume emits an initial idle; a repeated idle is not a completion.
            return;
        }
        String stopReason = data.stopReason();
        boolean failed = "error".equalsIgnoreCase(stopReason);
        boolean truncated = "max_tokens".equalsIgnoreCase(stopReason);
        String errorText = failed ? v2ErrorText(data.error()) : null;
        LOG.fine("ACP v2 idle for session {0}: stopReason={1}", new Object[]{sessionId, stopReason});
        SwingUtilities.invokeLater(() -> {
            if (failed) {
                statusController.setStatus("STATUS_Error", errorText);
                chatPanel.addMessage(ProcessedMessage.createError(
                        MessageType.error_response,
                        UIUtils.msg("STATUS_Error", errorText),
                        null, null));
            } else if (truncated) {
                chatPanel.addMessage(ProcessedMessage.createInfo(
                        UIUtils.msg("INFO_ResponseTruncated")));
            }
            onMessageDone(sessionId != null ? sessionId
                    : sessionService.get().getCurrentSessionId());
            chatPanel.restartFlushTimer();
            statusController.disarmRunWatchdog();
            statusController.updateButtonState(false);
            statusController.stopThinking();
            if (!failed) {
                statusController.setStatus("STATUS_Ready");
            }
            if (onTurnEndedCallback != null) {
                onTurnEndedCallback.get();
            }
        });
    }

    private static String v2ErrorText(JsonNode error) {
        if (error == null || error.isNull()) {
            return "ACP error";
        }
        if (error.isTextual()) {
            return error.asText();
        }
        JsonNode data = error.get("data");
        if (data != null && data.isObject()) {
            String details = data.path("details").asText("");
            if (!details.isBlank()) {
                return details;
            }
            String message = data.path("message").asText("");
            if (!message.isBlank()) {
                return message;
            }
        } else if (data != null && data.isTextual() && !data.asText().isBlank()) {
            return data.asText();
        }
        String message = error.path("message").asText("");
        return message.isBlank() ? error.toString() : message;
    }

    @Override
    public void onSessionListUpdated(List<Session> allSessions) {
        // Precompute per-session preference lookups OFF the EDT: isHidden()/
        // getCustomTitle() hit NbPreferences once per session (and the legacy
        // migration path can even WRITE), so running them inside the EDT
        // runnable would stall the UI for long session lists. Only Swing
        // mutations happen on the EDT below.
        Map<String, Boolean> hiddenById = new HashMap<>();
        Map<String, String> titlesById = new HashMap<>();
        for (Session s : allSessions) {
            hiddenById.put(s.id(), sessionService.get().isHidden(s.id()));
            titlesById.put(s.id(), sessionService.get().getCustomTitle(s.id(), s.title()));
        }
        SwingUtilities.invokeLater(() -> {
            List<Session> sessions = allSessions;
            boolean showHidden = ChatLayoutBuilder.isShowingHidden();
            isSwitchingSessionDropdown = true;
            try {
                String currentId = sessionService.get().getCurrentSessionId();
                sessionDropdown.removeAllItems();
                LOG.fine("onSessionListUpdated: adding {0} sessions to dropdown", sessions.size());
                int selectIdx = -1;
                int itemIdx = 0;
                for (int i = 0; i < sessions.size(); i++) {
                    Session s = sessions.get(i);
                    // Filter hidden sessions unless show-hidden toggle is active
                    if (!showHidden && hiddenById.getOrDefault(s.id(), false)) {
                        continue;
                    }
                    String customTitle = titlesById.getOrDefault(s.id(), s.title());
                    sessionDropdown.addItem(new SessionItem(s, customTitle));
                    if (currentId != null && s.id().equals(currentId)) {
                        selectIdx = itemIdx;
                    }
                    itemIdx++;
                }

                boolean hasSessions = sessionDropdown.getItemCount() > 0;
                // Read the cached project list (NOT OpenProjects.getDefault().getOpenProjects(),
                // which blocks the EDT while projects load during startup/install).
                boolean hasProjects = projectContext.getAllOpenProjects().length > 0;
                hideBtn.setEnabled(currentId != null);
                // Only update icon here when the current session stays selected (selectIdx != -1).
                // When the session is being filtered out (archived), onSessionLoaded will set the
                // correct icon for the replacement session — updating here causes a brief icon flip.
                if (currentId != null && selectIdx != -1) {
                    boolean hidden = hiddenById.getOrDefault(currentId, false);
                    hideBtn.setIcon(ThemeManager.getIcon(hidden ? "unarchive.svg" : "archive.svg", PluginSettings.getToolbarIconSize()));
                    hideBtn.setToolTipText(hidden
                        ? UIUtils.msg("HINT_UnarchiveSession")
                        : UIUtils.msg("HINT_ArchiveSession"));
                }
                newSessionBtn.setEnabled(hasProjects);
                renameSessionBtn.setEnabled(hasSessions);

                configPanelController.ensureFirstModelSelected();

                if (hasSessions) {
                    // Keep the current session selected even when it is archived while
                    // show-hidden is active: the user explicitly asked to view archived
                    // sessions, so forcing the selection away (and then falling through
                    // to a blank dropdown / WelcomeScreen when no non-archived session
                    // exists) made the dropdown render empty.
                    if (selectIdx != -1) {
                        sessionDropdown.setSelectedIndex(selectIdx);
                        // When transitioning from WelcomeScreen (no visible sessions) back to
                        // having sessions (e.g. show-archived toggled), load the auto-selected
                        // session to replace the WelcomeScreen with actual chat messages.
                        if (showingWelcomeScreen) {
                            showingWelcomeScreen = false;
                            if (sessionService.get().canLoadSessions()) {
                                switchToSession(currentId);
                            }
                        }
                    } else {
                        // Current session is gone (archived or project closed).
                        // Prefer a session from the SAME project as the last active
                        // session to avoid hijacking the user to a different project.
                        // Some harnesses cannot load sessions at all (they answered
                        // session/load with "method not found"); selecting one there
                        // would show a session that never opens and, with the
                        // refresh after each refusal, walk the whole list — so fall
                        // through to the WelcomeScreen instead.
                        boolean canLoad = sessionService.get().canLoadSessions();
                        SessionItem lastViewedMatch = null;
                        if (canLoad && currentId == null) {
                            String lastViewedId = sessionService.get().getLastViewedSessionId();
                            if (lastViewedId != null && !lastViewedId.equals(lastAutoLoadSessionId)) {
                                for (int i = 0; i < sessionDropdown.getItemCount(); i++) {
                                    SessionItem item = sessionDropdown.getItemAt(i);
                                    if (item != null && lastViewedId.equals(item.session().id())
                                            && (showHidden || !hiddenById.getOrDefault(item.session().id(), false))) {
                                        lastViewedMatch = item;
                                        break;
                                    }
                                }
                            }
                        }
                        String prevDir = sessionService.get().getCurrentSessionDirectory();
                        SessionItem sameProjectMatch = null;
                        for (int i = 0; canLoad && lastViewedMatch == null && i < sessionDropdown.getItemCount(); i++) {
                            SessionItem item = sessionDropdown.getItemAt(i);
                            if (item != null && prevDir != null
                                    && prevDir.equals(item.session().effectiveDirectory())
                                    && !item.session().id().equals(lastAutoLoadSessionId)
                                    && (showHidden || !hiddenById.getOrDefault(item.session().id(), false))) {
                                sameProjectMatch = item;
                                break;
                            }
                        }
                        // Exclude archived sessions from the fallback unless the
                        // show-archived toggle is active.
                        SessionItem fallback = lastViewedMatch != null ? lastViewedMatch : sameProjectMatch;
                        if (fallback == null && canLoad) {
                            for (int i = 0; i < sessionDropdown.getItemCount(); i++) {
                                SessionItem item = sessionDropdown.getItemAt(i);
                                if (item != null && !item.session().id().equals(lastAutoLoadSessionId)
                                        && (showHidden || !hiddenById.getOrDefault(item.session().id(), false))) {
                                    fallback = item;
                                    break;
                                }
                            }
                        }
                        if (fallback != null) {
                            LOG.fine("Auto-selecting fallback session: {0} (lastViewed={1}, sameProject={2})",
                                    fallback.session().id(), lastViewedMatch != null, sameProjectMatch != null);
                            statusController.setInputEnabled(false);
                            lastAutoLoadSessionId = fallback.session().id();
                            sessionDropdown.setSelectedItem(fallback);
                            switchToSession(fallback.session().id());
                        } else {
                            // No replacement session available. The current session is
                            // gone (archived), which counts as a close: nullify the
                            // session id so nothing tries to reload it later.
                            sessionService.get().closeSession();
                            // closeSession() only fires onSessionLoading(false), so
                            // clear the plan slideout and the context meter here: both
                            // belong to the closed session and must not survive into
                            // the WelcomeScreen.
                            planPanel.clear();
                            statusController.clearContextUsage();
                            showingWelcomeScreen = true;
                            chatPanel.setSessionList(sessions,
                                this::switchToSession,
                                this::startNewChat, this::startNewChatWithPrompt);
                            sessionDropdown.setSelectedIndex(-1);
                            statusController.setInputEnabled(false);
                            sessionStateHandler.accept(false);
                        }
                    }
                } else {
                    // The current session is not visible in the dropdown (it was
                    // archived while show-archived is off). Nullify it exactly like
                    // the all-archived branch above: otherwise the stale id survives
                    // and every later reload path (harness chooser dismiss, the
                    // reconnect ready-handler, doRestart) re-opens the archived
                    // session while the dropdown — which filters it out — stays empty.
                    if (currentId != null && hiddenById.getOrDefault(currentId, false)) {
                        sessionService.get().closeSession();
                        // The plan slideout belongs to the just-closed session.
                        planPanel.clear();
                    }
                    // Nothing is loaded on the WelcomeScreen, so neither the plan
                    // nor the context meter may keep the closed session's state.
                    statusController.clearContextUsage();
                    showingWelcomeScreen = true;
                    // Filter hidden sessions for WelcomeScreen too
                    List<Session> visibleSessions = showHidden ? sessions
                        : sessions.stream()
                            .filter(s -> !hiddenById.getOrDefault(s.id(), false))
                            .toList();
                    chatPanel.setSessionList(visibleSessions, this::switchToSession,
                        this::startNewChat, this::startNewChatWithPrompt);
                    sessionDropdown.setSelectedIndex(-1);
                    if (!hasProjects) {
                        statusController.setStatus("STATUS_OpenProject");
                    } else {
                        statusController.setStatus("STATUS_NewChat");
                    }
                    optionsPanelToggler.accept(true);
                    statusController.setInputEnabled(false);
                    sessionStateHandler.accept(false);
                }
            } finally {
                isSwitchingSessionDropdown = false;
                sessionDropdown.revalidate();
                sessionDropdown.repaint();
            }
        });
    }

    @Override
    public void onSessionStarted(String sessionId) {
        SessionControl sc = sessionService != null ? sessionService.get() : null;
        boolean outgoingTurnActive = (sc != null && sc.isTurnActive()) || userPromptInFlight;
        SwingUtilities.invokeLater(() -> {
            lastAutoLoadSessionId = null;
            showingWelcomeScreen = false;
            long generation = currentServerGeneration();
            if (sessionId != null) {
                // Full load / explicit reload invalidates any stale cache entry for the target.
                chatPanel.evictCachedThread(sessionId);
            }
            String outgoingId = chatPanel.getCurrentSessionId();
            String alreadyHandled = handledOutgoingSessionId;
            handledOutgoingSessionId = null;
            if (outgoingId != null && !outgoingId.equals(sessionId)
                    && !outgoingId.equals(alreadyHandled)) {
                stashOrEvictOutgoing(outgoingId, outgoingTurnActive, generation);
            }
            planPanel.clear();
            chatPanel.setSessionId(sessionId);
            // Prime the pinned-message cache before any bubbles are created.
            PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
            if (pinStore != null && sessionId != null) {
                pinStore.loadSession(sessionId);
            }
            chatPanel.clearMessages();
            chatPanel.setSessionLoading(true);
            chatPanel.setSessionProgress(10);
            if (sessionId == null) {
                pendingPreambleResponse = true;
                statusController.setStatus("STATUS_CreatingSession");
                tabNameUpdater.accept(null);
            } else {
                statusController.setStatus("STATUS_LoadingChat");
            }
        });
    }

    @Override
    public void onPreambleDone() {
        SwingUtilities.invokeLater(() -> {
            if (pendingPreambleResponse) {
                pendingPreambleResponse = false;
                chatPanel.setSessionLoading(false);
            }
            // Render buffered preamble messages. Harnesses that emit no SSE
            // turn-end signal (so the endOfTurn flush in onSessionUpdate never
            // fires) would otherwise keep the preamble response buffered until
            // the session is reloaded.
            chatPanel.flushSessionBuffer();
            chatPanel.settleStartupCard();
        });
    }

    @Override
    public void onPreambleStarted(String sessionId) {
        runForSession(sessionId, () -> chatPanel.startupCard().markPromptSent());
    }

    @Override
    public void onMcpServersStatus(McpSessionStatus status) {
        runForSession(status.sessionId(), () -> chatPanel.startupCard().setMcp(McpStatusText.view(status)));
    }

    @Override
    public void onSessionRenamed(String sessionId) {
        SwingUtilities.invokeLater(() -> {
            SessionControl sc = sessionService.get();
            for (int i = 0; i < sessionDropdown.getItemCount(); i++) {
                SessionItem item = sessionDropdown.getItemAt(i);
                if (item != null && sessionId.equals(item.session().id())) {
                    // Capture the selection BEFORE replacing the item: the removed
                    // object is the selected one, so the replacement clears it and
                    // the closed combo would render blank (or keep the old title)
                    // until something rebuilds the list.
                    boolean wasSelected = sessionDropdown.getSelectedIndex() == i;
                    // The manager has already written the new server title into the
                    // cache; the item still holds the old Session object.
                    Session cached = sc.getSession(sessionId);
                    Session source = cached != null ? cached : item.session();
                    String newTitle = sc.getCustomTitle(sessionId, source.title());
                    SessionItem updated = new SessionItem(source, newTitle);
                    sessionDropdown.insertItemAt(updated, i);
                    sessionDropdown.removeItemAt(i + 1);
                    if (wasSelected) {
                        sessionDropdown.setSelectedIndex(i);
                    }
                    break;
                }
            }
            sessionDropdown.revalidate();
            sessionDropdown.repaint();
        });
    }

    @Override
    public void onSessionProgress(int percent) {
        chatPanel.setSessionProgress(percent);
    }

    @Override
    public void onSessionLoaded(String sessionId, List<SessionConfigOption> configOptions, boolean isStartup) {
        SwingUtilities.invokeLater(() -> {
            lastAutoLoadSessionId = null;
            handledOutgoingSessionId = null;
            chatPanel.setSessionId(sessionId);
            // Prime the pinned-message cache so bubble constructors see stored pins.
            PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
            if (pinStore != null) {
                pinStore.loadSession(sessionId);
            }
            // Loading is a replay boundary; mark the displayed history complete.
            userPromptInFlight = false;
            turnEnded = true;
            // Debounce finalization via the panel's shared flush timer, so it
            // fires 300ms after the last reloaded message drains from the queue.
            chatPanel.restartFlushTimer();
            statusController.setStatus("STATUS_Ready");
            statusController.disarmRunWatchdog();
            statusController.stopThinking();
            // Restore persisted context usage into the meter; an unknown or
            // malformed stored value clears it so a session switch never
            // shows stale data.
            String usage = sessionService.get().getContextUsage(sessionId);
            long storedUsed = -1;
            long storedSize = -1;
            if (usage != null) {
                String[] parts = usage.split(",");
                if (parts.length == 2) {
                    try {
                        storedUsed = Long.parseLong(parts[0]);
                        storedSize = Long.parseLong(parts[1]);
                    } catch (NumberFormatException e) {
                        // ignore malformed data
                    }
                }
            }
            if (storedUsed >= 0 && storedSize > 0) {
                statusController.setContextUsage(storedUsed, storedSize);
            } else {
                statusController.clearContextUsage();
            }
            cwdLabelUpdater.accept(null);
            // Set sessionActive BEFORE updateButtonState: updateButtonState now
            // derives the Go button state from sessionActive directly.
            sessionStateHandler.accept(true);
            statusController.updateButtonState(sessionService.get().canStopMessage());
            statusController.setInputEnabled(true);
            hideBtn.setEnabled(true);
            // Fall back to models/modes from cached session if configOptions is null
            // (Claude sends models/modes in session/new, not session/load)
            Session cachedSession = sessionService.get().getSession(sessionId);
            if (cachedSession != null && cachedSession.modes() != null) {
                ModeAgentMapping.populate(cachedSession.modes());
            }
            List<SessionConfigOption> resolvedConfigOptions = configOptions;
            if (resolvedConfigOptions == null && cachedSession != null) {
                resolvedConfigOptions = ConfigOptionConverter.fromModelsAndModes(
                        cachedSession.models(), cachedSession.modes());
            }
            if (resolvedConfigOptions != null) {
                configPanelController.updateConfigControls(resolvedConfigOptions, isStartup);
            }
            // If this is a new session (isStartup=true), apply any pre-selected config values
            // from the config panel that the user may have set before creating the chat
            if (isStartup) {
                configPanelController.applyPreSelectedConfigValues(sessionId, resolvedConfigOptions);
            }

            boolean hidden = sessionService.get().isHidden(sessionId);
            hideBtn.setIcon(ThemeManager.getIcon(hidden ? "unarchive.svg" : "archive.svg", PluginSettings.getToolbarIconSize()));
            hideBtn.setToolTipText(hidden
                ? UIUtils.msg("HINT_UnarchiveSession")
                : UIUtils.msg("HINT_ArchiveSession"));
            // Sync the dropdown to the loaded session so it always reflects what's displayed.
            boolean found = false;
            for (int i = 0; i < sessionDropdown.getItemCount(); i++) {
                SessionItem item = sessionDropdown.getItemAt(i);
                if (item != null && sessionId.equals(item.session().id())) {
                    sessionDropdown.setSelectedItem(item);
                    found = true;
                    break;
                }
            }
            // New session not in dropdown yet (refreshSessions was deferred post-preamble).
            // Add it from cache so the dropdown shows the correct session immediately.
            if (!found && isStartup) {
                Session cached = sessionService.get().getSession(sessionId);
                if (cached != null) {
                    String customTitle = sessionService.get().getCustomTitle(sessionId, cached.title());
                    SessionItem newItem = new SessionItem(cached, customTitle);
                    sessionDropdown.insertItemAt(newItem, 0);
                    sessionDropdown.setSelectedIndex(0);
                }
            }
            if (!sessionDropdown.isPopupVisible()) {
                inputArea.requestFocusInWindow();
            }
            chatPanel.scrollToBottom();
            if (!pendingPreambleResponse) {
                chatPanel.setSessionLoading(false);
                // For startup sessions the flush already happened in onPreambleDone/responding_finished.
                if (!isStartup) {
                    chatPanel.flushSessionBuffer();
                }
            }
        });
    }

    @Override
    public void onSessionLoading(boolean isLoading) {
        SwingUtilities.invokeLater(() -> {
            // A freshly loaded session has no plan until the harness replays one;
            // clear the previous session's slideout here without a clear that would
            // race the replayed plan updates.
            if (isLoading) {
                statusController.updateButtonState(false);
                planPanel.clear();
                planPanel.setReplaying(true);
                // Until the new session reports its own config options, the combos and their
                // ids still describe the previous harness; a selection made in that window
                // must never be sent with the old harness's config id.
                configPanelController.clearSessionConfig();
                // A new session lifecycle re-locks the composer if it has a config gate;
                // a gate abandoned mid-way must never keep the next session shut.
                statusController.setComposerLocked(false);
            } else {
                planPanel.setReplaying(false);
            }
            statusController.setInputEnabled(!isLoading);
        });
    }

    @Override
    public void onTurnStateChanged(TurnState state) {
        if (state == TurnState.IDLE) {
            userPromptInFlight = false;
            turnEnded = true;
        } else if (state == TurnState.RUNNING) {
            turnEnded = false;
        } else {
            turnEnded = true;
        }
        SwingUtilities.invokeLater(() -> statusController.updateButtonState(state == TurnState.RUNNING));
    }

    @Override
    public void onAllProjectsClosed() {
        SwingUtilities.invokeLater(() -> {
            inputArea.setText("");
            cwdLabelUpdater.accept("");
        });
    }

    @Override
    public void onSessionLoadFailed(String sessionId, String reason) {
        String text = UIUtils.msg("MSG_SessionLoadFailed", reason);
        runForSession(sessionId, () -> {
            // The load future completes anyway (the session may still be live on the
            // server), so this is a notice inside the thread, rendered in the calm info
            // style: the error bubble's red fill would overstate a missing history.
            statusController.setStatus("STATUS_Error", text);
            chatPanel.setSessionLoading(false);
            chatPanel.addMessage(ProcessedMessage.createInfo(text));
        });
    }

    @Override
    public void onServerRestarted() {
        SwingUtilities.invokeLater(chatPanel::clearCachedThreads);
    }

    @Override
    public void onSessionEvicted(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        SwingUtilities.invokeLater(() -> chatPanel.evictCachedThread(sessionId));
    }

    @Override
    public void onSessionError(String message) {
        SwingUtilities.invokeLater(() -> {
            statusController.setStatus("STATUS_Error", message);
            statusController.stopThinking();
            statusController.disarmRunWatchdog();
            statusController.setComposerLocked(false);
            statusController.updateButtonState(false);
            statusController.setInputEnabled(true);
            turnEnded = true;
            endTurn(sessionService.get().getCurrentSessionId());
            chatPanel.setSessionLoading(false);
            chatPanel.stopStreaming();
            chatPanel.settleStartupCard();
            chatPanel.addMessage(ProcessedMessage.createError(
                MessageType.error_response,
                UIUtils.msg("STATUS_Error", message),
                null, null
            ));
            // On server crash/error, dismiss any stuck permission/config-confirm
            // panel so the chat input is re-enabled and not left disabled.
            if (pendingUiCleanup != null) {
                pendingUiCleanup.run();
            }
        });
    }
}
