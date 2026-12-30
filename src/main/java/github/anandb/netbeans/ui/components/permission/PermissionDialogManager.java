package github.anandb.netbeans.ui.components.permission;

import github.anandb.netbeans.ui.common.UIUtils;

import java.util.LinkedList;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import github.anandb.netbeans.pattern.WhitespacePattern;

import javax.swing.SwingUtilities;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PermissionAutoAllow;
import github.anandb.netbeans.support.ToolContextExtractor;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;

// DSL-CONTROLLER: orchestrates permission request in the header panel + adds result to chat.
public final class PermissionDialogManager {

    private static final Logger LOG = Logger.from(PermissionDialogManager.class);

    /** Max chars of an execute command shown in the permission dialog title/context. */
    private static final int COMMAND_DISPLAY_MAX = 60;

    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();

    private final ChatThreadPanel chatPanel;
    private final PermissionRequestPanel permissionPanel;
    private final Runnable activateAssistant;
    private final PermissionNotifier notifier;

    record PendingRequest(Runnable task, CompletableFuture<String> response,
            JsonNode options, String sessionId,
            CompletableFuture<ElicitationOutcome> elicitation) {

        /** Tool-permission entry. */
        PendingRequest(Runnable task, CompletableFuture<String> response,
                JsonNode options, String sessionId) {
            this(task, response, options, sessionId, null);
        }

        boolean isElicitation() {
            return elicitation != null;
        }

        boolean isDone() {
            return isElicitation() ? elicitation.isDone() : response.isDone();
        }

        void cancel() {
            if (isElicitation()) {
                elicitation.complete(ElicitationOutcome.cancel());
            } else if (!response.isDone()) {
                response.complete("reject");
            }
        }
    }
    private final Queue<PendingRequest> requestQueue = new LinkedList<>();
    private boolean isRequestShowing = false;

    /** The request currently on screen, kept so arming break mode can answer it instead of
     *  leaving the prompt up (its options are not otherwise reachable from the queue). */
    private PendingRequest activeRequest;

    /** Advances whenever a new user message is sent; used to reject stale permission
     *  requests that belong to a turn already superseded by a newer message. */
    private final AtomicLong permissionEpoch = new AtomicLong(0);

    public PermissionDialogManager(ChatThreadPanel chatPanel, PermissionRequestPanel permissionPanel,
            Runnable activateAssistant) {
        this(chatPanel, permissionPanel, activateAssistant, PermissionNotifier.noop());
    }

    public PermissionDialogManager(ChatThreadPanel chatPanel, PermissionRequestPanel permissionPanel,
            Runnable activateAssistant, PermissionNotifier notifier) {
        this.chatPanel = chatPanel;
        this.permissionPanel = permissionPanel;
        this.activateAssistant = activateAssistant;
        this.notifier = notifier != null ? notifier : PermissionNotifier.noop();
    }

    public long currentEpoch() {
        return permissionEpoch.get();
    }

    /** Invoked immediately before a new user message is actually sent to the server.
     *  Advances the epoch so permission requests still in flight from a turn that was
     *  superseded by the new message are dropped rather than displayed. */
    public void recordUserMessageSent() {
        permissionEpoch.incrementAndGet();
    }

    /** True while a permission or elicitation request is awaiting a user decision. While
     *  pending, the input send is blocked so a new message cannot supersede the request. */
    public boolean isPermissionPending() {
        return isRequestShowing;
    }

    /** Shakes the sidebar permission panel to draw attention to the pending request.
     *  If the panel was dismissed without being answered (missed dialog), re-surface it
     *  and flag the assistant tab — never steal focus from the editor or another
     *  application; the user clicks through when ready. This is the
     *  only way to get back a permission request whose dialog was missed — otherwise the
     *  server stays blocked on the tool-call decision indefinitely. NO idle timeout
     *  rescues it: AcpProtocolClient.checkIdleTimeout deliberately suppresses the whole
     *  watchdog while a permission is pending, precisely so a user deliberating is not
     *  mistaken for a dead server. There is no expiry. The user is the timeout. */
    public void buzzPermissionPanel() {
        // Resurface whenever a request is still active, regardless of isVisible():
        // the panel can be stuck in a visible-but-zero-height state (killed slide
        // animation) where isVisible() is true but nothing is shown — gating on
        // !isVisible() made recovery impossible in exactly the broken state.
        if (permissionPanel.isRequestActive()) {
            permissionPanel.resurface();
        }
        permissionPanel.buzz();
        if (activateAssistant != null) {
            activateAssistant.run();
        }
    }

    public void handlePermissionRequest(String sessionId, JsonNode params,
            CompletableFuture<String> response, Runnable activateCallback) {
        // Session check runs on any thread — safe to reject unrelated
        // sessions immediately without hopping to EDT.
        SessionControl sessionControl = sessionService.get();
        String currentId = sessionControl != null ? sessionControl.getCurrentSessionId() : null;

        boolean isCurrent = currentId != null && currentId.equals(sessionId);
        boolean isDescendant = false;
        if (!isCurrent && sessionControl != null) {
            isDescendant = sessionControl.isDescendantOfCurrent(sessionId);
        }

        if (!isCurrent && !isDescendant) {
            LOG.info("Received permission request for unrelated session {0}, rejecting (current is {1})",
                    new Object[] { sessionId, currentId });
            response.complete("reject");
            return;
        }

        // The remaining work accesses requestQueue (non-thread-safe) and UI,
        // so it must run on EDT.
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() ->
                handlePermissionRequest(sessionId, params, response, activateCallback));
            return;
        }

        if (isDescendant) {
            LOG.fine("Received permission request for sub-agent session {0} of current session {1}",
                    new Object[] { sessionId, currentId });
        }

        final JsonNode options = params.get("options");

        // Break mode: answer without surfacing the prompt. The user armed this mode through the
        // header toggle (with a one-time confirmation), so the request is approved with the
        // narrowest allow option and nothing steals focus.
        if (PermissionAutoAllow.isEnabled()) {
            response.complete(answerInBreakMode(options, sessionId));
            return;
        }

        JsonNode toolCall = null;
        String prompt = UIUtils.msg("MSG_PermissionRequested");
        if (params.has("message")) {
            prompt = params.get("message").asText();
        } else if (params.has("content")) {
            prompt = params.get("content").asText();
        } else if (params.has("toolCall") || params.has("tool_call")) {
            toolCall = params.has("toolCall") ? params.get("toolCall") : params.get("tool_call");
            String title = resolveToolTitle(toolCall);

            String context = ToolContextExtractor.extractToolContext(toolCall, Integer.MAX_VALUE);

            // Execute tool calls use the raw command as the title. A long compound
            // command (e.g. "git add … && git commit -m …") would flood the dialog —
            // cap both title and context to a short prefix.
            boolean isExecute = toolCall.has("kind") && "execute".equals(toolCall.get("kind").asText());
            if (isExecute) {
                title = ToolContextExtractor.truncateCommand(title, COMMAND_DISPLAY_MAX);
                if (context != null) {
                    context = ToolContextExtractor.truncateCommand(context, COMMAND_DISPLAY_MAX);
                }
            }

            // Drop the context when it restates the title (e.g. the command shown
            // twice) — whitespace-insensitive so formatting differences don't defeat it.
            if (context != null && normalizeWhitespace(context).equals(normalizeWhitespace(title))) {
                context = null;
            }

            if (context != null) {
                prompt = UIUtils.msg("MSG_PermissionToolWithContext",
                        title, "", UIUtils.msg("LBL_ContextLabel"));
            } else {
                prompt = UIUtils.msg("MSG_PermissionTool", title);
            }
        }

        if (isDescendant && sessionControl != null) {
            String subAgentTitle = sessionControl.getCustomTitle(sessionId, null);
            String prefix = (subAgentTitle != null && !subAgentTitle.isEmpty())
                    ? "[" + subAgentTitle + "] "
                    : "[Sub-Agent] ";
            prompt = prefix + prompt;
        }

        final String finalPrompt = prompt;
        final JsonNode finalToolCall = toolCall;

        Runnable showTask = () -> {
            try {
                permissionPanel.showRequest(finalPrompt, options,
                        response, finalToolCall);

                response.whenComplete((res, err) -> {
                    SwingUtilities.invokeLater(() -> {
                        LOG.info("Permission response completed: res={0}, err={1}",
                                new Object[] { res, err == null ? "none" : err.toString() });
                        notifier.clear();
                        if (activeRequest != null && activeRequest.response() == response) {
                            activeRequest = null;
                        }
                        permissionPanel.slideClose();
                        processNextRequest();
                    });
                });

                if (!response.isDone() && !notifyPermissionSafely()
                        && activateCallback != null) {
                    activateCallback.run();
                }
            } catch (Exception e) {
                LOG.severe("Failed to show permission request", e);
                notifier.clear();
                activeRequest = null;
                if (!response.isDone()) {
                    response.complete("reject");
                }
                processNextRequest();
            }
        };

        // Caller is already on EDT (scheduled by AcpRequestRouter via invokeLater).
        // Avoid a redundant invokeLater that would queue behind streaming updates
        // and delay the permission panel appearance.
        requestQueue.offer(new PendingRequest(showTask, response, options, sessionId));
        if (!isRequestShowing) {
            processNextRequest();
        }
    }

    /**
     * Shows an {@code elicitation/create} form. Elicitations are never auto-answered by
     * break mode: they ask the user for information, and no default answer exists. They
     * share the permission queue so only one interactive request is on screen at a time.
     */
    public void handleElicitationRequest(ElicitationRequest request,
            CompletableFuture<ElicitationOutcome> response, Runnable activateCallback) {
        if (request == null || response == null) {
            if (response != null) {
                response.complete(ElicitationOutcome.cancel());
            }
            return;
        }

        SessionControl sessionControl = sessionService.get();
        String currentId = sessionControl != null ? sessionControl.getCurrentSessionId() : null;
        String requestSessionId = request.sessionId();
        if (requestSessionId != null && !requestSessionId.isBlank()) {
            boolean isCurrent = currentId != null && currentId.equals(requestSessionId);
            boolean isDescendant = !isCurrent && sessionControl != null
                    && sessionControl.isDescendantOfCurrent(requestSessionId);
            if (!isCurrent && !isDescendant) {
                LOG.info("Received elicitation for unrelated session {0}, cancelling (current is {1})",
                        new Object[] { requestSessionId, currentId });
                response.complete(ElicitationOutcome.cancel());
                return;
            }
        }

        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(
                    () -> handleElicitationRequest(request, response, activateCallback));
            return;
        }

        Runnable showTask = () -> {
            try {
                permissionPanel.showElicitation(request, response);
                response.whenComplete((res, err) -> SwingUtilities.invokeLater(() -> {
                    notifier.clear();
                    if (activeRequest != null && activeRequest.elicitation() == response) {
                        activeRequest = null;
                    }
                    permissionPanel.slideClose();
                    processNextRequest();
                }));
                if (!response.isDone()
                        && !notifyElicitationSafely()
                        && activateCallback != null) {
                    activateCallback.run();
                }
            } catch (RuntimeException ex) {
                LOG.severe("Failed to show elicitation request", ex);
                notifier.clear();
                if (activeRequest != null && activeRequest.elicitation() == response) {
                    activeRequest = null;
                }
                if (!response.isDone()) {
                    response.complete(ElicitationOutcome.cancel());
                }
                processNextRequest();
            }
        };

        PendingRequest pending = new PendingRequest(
                showTask, null, null, requestSessionId, response);
        requestQueue.offer(pending);
        if (!isRequestShowing) {
            processNextRequest();
        }
    }

    /**
     * Notification is cosmetic: a failure here must never reject or cancel the
     * request. Logs and reports "not notified" so the caller activates instead.
     */
    private boolean notifyPermissionSafely() {
        try {
            return notifier.notifyPermission();
        } catch (RuntimeException e) {
            LOG.severe("Failed to notify about permission request", e);
            return false;
        }
    }

    private boolean notifyElicitationSafely() {
        try {
            return notifier.notifyElicitation();
        } catch (RuntimeException e) {
            LOG.severe("Failed to notify about elicitation request", e);
            return false;
        }
    }

    /**
     * Re-checks notification for the showing request. Called when the sidebar
     * collapses after the request was already shown while visible, so the
     * pending prompt does not stay hidden without a notification.
     */
    public void notifyPendingIfCollapsed() {
        PendingRequest active = activeRequest;
        if (active == null || active.isDone()) {
            return;
        }
        if (active.isElicitation()) {
            notifyElicitationSafely();
        } else {
            notifyPermissionSafely();
        }
    }

    /**
     * Prefers a human title ("Write /path") over a bare kind ("edit").
     * Uses kind or programmatic {@code name} when the title is a raw file path with no spaces.
     */
    static String resolveToolTitle(JsonNode toolCall) {
        String kind = null;
        if (toolCall.hasNonNull("kind") && !toolCall.get("kind").asText().isEmpty()) {
            kind = toolCall.get("kind").asText();
        }
        String name = null;
        if (toolCall.hasNonNull("name") && !toolCall.get("name").asText().isEmpty()) {
            name = toolCall.get("name").asText();
        }
        String named = null;
        if (toolCall.hasNonNull("title") && !toolCall.get("title").asText().isEmpty()) {
            named = toolCall.get("title").asText();
        } else if (name != null) {
            named = name;
        }
        if (named == null) {
            return kind != null ? kind : "tool";
        }
        boolean titleIsPath = !named.contains(" ")
                && (named.contains("/") || named.contains("\\"));
        if (titleIsPath) {
            if (kind != null && (!"other".equalsIgnoreCase(kind) || name == null)) {
                return kind;
            }
            if (name != null) {
                return name;
            }
        }
        return named;
    }

    /** Collapses all whitespace (incl. newlines) to single spaces and trims,
     *  so trivially-different renderings of the same command compare equal. */
    private static String normalizeWhitespace(String s) {
        return WhitespacePattern.collapseToSingleSpaces(s);
    }

    private void processNextRequest() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::processNextRequest);
            return;
        }
        PendingRequest next = pollPending();
        // Break mode can be armed after these requests were queued: answer the backlog in
        // place instead of surfacing it one prompt after another. Elicitations are exempt:
        // they need information from the user and have no safe default answer.
        while (next != null && PermissionAutoAllow.isEnabled() && !next.isElicitation()) {
            if (!next.response().isDone()) {
                next.response().complete(
                        answerInBreakMode(next.options(), next.sessionId()));
            }
            next = pollPending();
        }
        if (next != null) {
            isRequestShowing = true;
            activeRequest = next;
            next.task().run();
        } else {
            isRequestShowing = false;
        }
    }

    /**
     * Polls the next request that still needs a decision. A request can be answered or
     * cancelled ({@code $/cancel_request}) while it sits in the queue: never surface a
     * dialog for a decision that no longer exists.
     */
    private PendingRequest pollPending() {
        PendingRequest next = requestQueue.poll();
        while (next != null && next.isDone()) {
            next = requestQueue.poll();
        }
        return next;
    }

    /**
     * Applies break mode to permission requests that are already pending when the mode is
     * armed: the request on screen and every request queued behind it are answered with the
     * narrowest allow option instead of being prompted. Without this, a request that arrived
     * before the toggle kept prompting and the queue behind it was surfaced one by one, which
     * is the opposite of what the mode promises.
     */
    public void autoAllowPendingRequests() {
        if (!PermissionAutoAllow.isEnabled()) {
            return;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::autoAllowPendingRequests);
            return;
        }
        PendingRequest active = activeRequest;
        if (active != null && !active.isElicitation() && !active.response().isDone()) {
            String optionId = answerInBreakMode(active.options(), active.sessionId());
            permissionPanel.answerActive(optionId);
            if (!active.response().isDone()) {
                // The panel no longer held this request; answer it from here so the
                // queue behind it is not left waiting for a prompt nobody can answer.
                active.response().complete(optionId);
            }
            // Completing the future hands control back to the show task's completion
            // handler, which drains the queue through processNextRequest().
            return;
        }
        if (isRequestShowing) {
            // A request is on screen but already answered: its completion handler is
            // about to drain the queue, so polling here would surface the next prompt early.
            return;
        }
        processNextRequest();
    }

    /**
     * Answers one request on the user's behalf in break mode: the narrowest allow option, or
     * {@code "reject"} when the request offers no allow option at all. The outcome is recorded
     * in chat, matching what a request auto-approved on arrival shows.
     */
    private String answerInBreakMode(JsonNode options, String sessionId) {
        String autoOption = PermissionOption.autoAllowId(options);
        if (autoOption == null) {
            LOG.info("Break mode: request for session {0} offers no allow option — rejecting",
                    sessionId);
            return "reject";
        }
        LOG.info("Break mode: auto-approving session {0} with option {1}",
                new Object[] { sessionId, autoOption });
        String label = PermissionOption.autoAllowName(options, autoOption);
        addResultToChat(label != null ? label
                : UIUtils.msg("MSG_PermissionAutoAllowed"), true, autoOption);
        return autoOption;
    }

    /** Called when a permission result is ready, adds the result to the chat thread.
     *  {@code optionId} lets the thread detect the allow-once variant without reading the
     *  displayed option name, which is prose the harness chooses and may be translated. */
    public void addResultToChat(String statusText, boolean allowed, String optionId) {
        chatPanel.addPermissionResult(statusText, allowed, optionId);
    }

    /** Rejects all pending requests in the queue and the currently active one. */
    public void rejectAllRequests() {
        notifier.clear();
        permissionPanel.rejectRequest();
        SwingUtilities.invokeLater(() -> {
            PendingRequest req;
            while ((req = requestQueue.poll()) != null) {
                if (!req.isDone()) {
                    req.cancel();
                }
            }
        });
    }
}
