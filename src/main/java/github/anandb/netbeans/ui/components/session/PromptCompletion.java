package github.anandb.netbeans.ui.components.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import github.anandb.netbeans.contract.RpcFailure;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.UsageRecords.Attribution;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PromptUsageRows;
import github.anandb.netbeans.support.UsageTurnDedup;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Turn-completion handling for accepted and failed prompts, prompt-failure text,
 * stop/reset of the turn UI, and prompt-usage capture. Extracted from
 * {@link MessageSender}; the sender keeps dispatch and the queued-send path, and
 * composer restore arrives here as callbacks from the sender.
 */
final class PromptCompletion {

    private static final Logger LOG = Logger.from(PromptCompletion.class);

    private final AtomicInteger sendGeneration;
    private final ChatThreadPanel chatPanel;
    private final StatusController statusController;
    private final Runnable inputFocusRequester;
    private final Supplier<Runnable> onMessageDone;
    private final Supplier<Supplier<Boolean>> onTurnEnded;
    private final Consumer<String> restoreComposerText;
    private final Consumer<List<AttachedFile>> restoreAttachments;
    private final BooleanSupplier turnRunning;
    private final Supplier<SessionControl> currentSession;

    PromptCompletion(AtomicInteger sendGeneration,
                     ChatThreadPanel chatPanel,
                     StatusController statusController,
                     Runnable inputFocusRequester,
                     Supplier<Runnable> onMessageDone,
                     Supplier<Supplier<Boolean>> onTurnEnded,
                     Consumer<String> restoreComposerText,
                     Consumer<List<AttachedFile>> restoreAttachments,
                     BooleanSupplier turnRunning,
                     Supplier<SessionControl> currentSession) {
        this.sendGeneration = sendGeneration;
        this.chatPanel = chatPanel;
        this.statusController = statusController;
        this.inputFocusRequester = inputFocusRequester;
        this.onMessageDone = onMessageDone;
        this.onTurnEnded = onTurnEnded;
        this.restoreComposerText = restoreComposerText;
        this.restoreAttachments = restoreAttachments;
        this.turnRunning = turnRunning;
        this.currentSession = currentSession;
    }

    /**
     * v2 prompt response acknowledges insertion only; turn end arrives later as an
     * idle {@code state_update}. Never touch the turn UI here.
     */
    void onPromptAccepted(int gen, JsonNode result) {
        if (gen != sendGeneration.get()) {
            LOG.info("Ignoring stale session/prompt ack gen={0} current={1}",
                    gen, sendGeneration.get());
            return;
        }
        String messageId = result != null ? result.path("messageId").asText("") : "";
        LOG.fine("ACP v2 prompt accepted: messageId={0}", messageId);
    }

    /** Turn-end path for an accepted prompt, on the EDT. Ignores completions from a superseded send. */
    void onPromptCompleted(int gen, JsonNode result) {
        if (gen != sendGeneration.get()) {
            LOG.info("Ignoring stale session/prompt completion gen={0} current={1}",
                    gen, sendGeneration.get());
            return;
        }
        LOG.info("RPC thenAccept fired (status during = {0}, hasStopReason = {1})",
                statusController.getStatusText(), result != null && result.has("stopReason"));
        Runnable done = onMessageDone.get();
        if (done != null) {
            done.run();
        }
        // Always show Ready/Go. If messages were flushed,
        // a delayed timer will switch back to Sending/Stop.
        statusController.updateButtonState(false);
        statusController.stopThinking();
        statusController.setStatus("STATUS_Ready");
        statusController.disarmRunWatchdog();
        Supplier<Boolean> ended = onTurnEnded.get();
        if (ended != null) {
            ended.get();
        }
        inputFocusRequester.run();

        // Handle turn completion from RPC result
        if (result != null && result.has("stopReason")) {
            LOG.info("Turn finished via RPC result: stopReason={0}", result.get("stopReason").asText());
            // Reset the debounced flush timer (it's also reset on every processed message via
            // drainMessageQueue), so the bubble is finalized 300ms after ALL messages drain —
            // even if the RPC result arrives before the last SSE delta.
            chatPanel.restartFlushTimer();
            showTruncationNotice(result);
        }
    }

    /** Failure text for logs and status: the harness's own explanation ({@code data.details} or
     *  a textual {@code error.data}, whichever it sent — goose puts the actionable cause in a
     *  bare string), else the RPC message. */
    static String failureReason(Throwable ex) {
        RpcFailure failure = RpcFailure.find(ex);
        String detail = failure != null ? failure.serverDetail() : null;
        if (detail != null) {
            return detail;
        }
        String message = ExceptionUtils.getMessage(ex);
        return message != null ? message : ex.getClass().getSimpleName();
    }

    /**
     * Text for a failed prompt. goose classifies its failures in {@code error.data}: an
     * {@code auth_required} code or a {@code credits_exhausted} reason tells the user what to do,
     * where the generic message only repeats the server text. grok answers an exhausted quota
     * with {@code -32003} and puts the actionable detail ("used all the included free usage …
     * resets over a rolling 24-hour window") in {@code data.message}.
     */
    static String promptFailureText(Throwable ex, String reason) {
        RpcFailure failure = RpcFailure.find(ex);
        if (failure == null) {
            return UIUtils.msg("STATUS_Error", reason);
        }
        if (failure.code() == RpcFailure.AUTH_REQUIRED) {
            return UIUtils.msg("MSG_AuthRequired", reason);
        }
        if (isProviderLimit(failure)) {
            String detail = failure.dataField("message");
            String text = detail != null && !detail.isBlank() ? detail : reason;
            long retryAfterMs = failure.dataLong("retryAfterMs", 0);
            return retryAfterMs > 0
                    ? UIUtils.msg("MSG_RateLimitedRetry", text,
                            Math.max(1, (retryAfterMs - 1) / 1000 + 1))
                    : UIUtils.msg("MSG_RateLimited", text);
        }
        if (RpcFailure.REASON_CREDITS_EXHAUSTED.equals(failure.dataField("reason"))) {
            String url = failure.dataField("url");
            return url == null || url.isBlank()
                    ? UIUtils.msg("MSG_CreditsExhausted", reason)
                    : UIUtils.msg("MSG_CreditsExhaustedWithUrl", reason, url);
        }
        return UIUtils.msg("STATUS_Error", reason);
    }

    /**
     * Provider usage limits. Opencode reports the failure type in {@code data.errorName}
     * and may add {@code data.status}; grok answers with {@code -32003}. The errorName
     * vocabulary keeps growing, so match the {@code provider.} prefix plus a limit-like
     * word rather than an allowlist. Classify on those fields, never on the message text.
     */
    private static boolean isProviderLimit(RpcFailure failure) {
        if (failure.code() == RpcFailure.RATE_LIMITED || failure.dataLong("status", 0) == 429) {
            return true;
        }
        String errorName = failure.dataField("errorName");
        if (errorName == null || !errorName.startsWith("provider.")) {
            return false;
        }
        String rest = errorName.substring("provider.".length());
        return rest.contains("limit") || rest.contains("quota") || rest.contains("rate")
                || rest.contains("overload") || rest.contains("capacity") || rest.contains("exhaust");
    }

    /**
     * {@code stopReason=max_tokens} means the reply is incomplete. goose reports it for exactly
     * the condition behind {@code _meta.goose.outputTokenLimitReached}, so this one check covers
     * both the partial-reply and the fallback-content case, which used to be log-only.
     */
    void showTruncationNotice(JsonNode result) {
        JsonNode reason = result != null ? result.get("stopReason") : null;
        if (reason == null || !"max_tokens".equals(reason.asText())) {
            return;
        }
        chatPanel.addMessage(ProcessedMessage.createInfo(
                UIUtils.msg("INFO_ResponseTruncated")));
    }

    /** Failure path for an accepted prompt, on the EDT. A failed mid-turn send must not end the
     *  turn UI: the harness's first turn is still running, so Stop, the stall watchdog and the
     *  streaming bubble stay up and the turn-end claim returns to the original prompt. */
    void onPromptFailed(int gen, int prevGen, boolean steeringSend, String messageText,
            Throwable ex, PromptPayload payload) {
        if (gen != sendGeneration.get()) {
            LOG.info("Ignoring stale session/prompt error gen={0} current={1}",
                    gen, sendGeneration.get());
            return;
        }
        String reason = failureReason(ex);
        LOG.info("RPC exceptionally fired: {0}", reason);
        if (payload.onError() != null) {
            payload.onError().accept(reason);
        }
        // The echo bubble was never delivered: drop it so resending the restored text does
        // not draw a second identical bubble (user bubbles never merge).
        chatPanel.removeMessageBubble(payload.clientMessageId());
        statusController.setStatus("STATUS_Error", reason);
        chatPanel.addMessage(ProcessedMessage.createError(
                MessageType.error_response,
                promptFailureText(ex, reason),
                null, null
        ));
        if (steeringSend && turnRunning.getAsBoolean()) {
            // The harness's first turn is still running: this send only added input to it,
            // so the failure must not end the turn UI. Restore the text, hand the turn-end
            // claim back to the original prompt and keep the watchdog ticking — without it
            // the Stop button would stay up with nothing watching the run.
            restoreComposerText.accept(messageText);
            restoreAttachments.accept(payload.attachedFiles());
            sendGeneration.compareAndSet(gen, prevGen);
            statusController.setInputEnabled(true);
            statusController.updateButtonState(true);
            if (!statusController.isRunWatchdogArmed()) {
                statusController.armRunWatchdog();
            }
            statusController.touchRunActivity();
            inputFocusRequester.run();
            return;
        }
        restoreComposerText.accept(messageText);
        restoreAttachments.accept(payload.attachedFiles());
        statusController.stopThinking();
        statusController.disarmRunWatchdog();
        chatPanel.stopStreaming();
        statusController.setInputEnabled(true);
        statusController.updateButtonState(false);
        Runnable done = onMessageDone.get();
        if (done != null) {
            done.run();
        }
        Supplier<Boolean> ended = onTurnEnded.get();
        if (ended != null) {
            ended.get();
        }
        SessionControl control = currentSession.get();
        String currentId = control != null ? control.getCurrentSessionId() : null;
        if (control != null && currentId != null) {
            control.recoverProvisionalSession(currentId);
        }
        inputFocusRequester.run();
    }

    /** Stops the currently processing message. */
    void stopMessage() {
        SessionControl control = currentSession.get();
        // Only send the cancel notification when the state machine allows it,
        // but ALWAYS reset the UI below — Stop doubles as a manual recovery
        // when the toolbar is stuck disabled.
        try {
            if (control != null && control.canStopMessage()) {
                SwingUtilities.invokeLater(() -> {
                    statusController.setStatus("STATUS_Stopping");
                    statusController.startThinking();
                });
                // SessionManager marks STOPPING and dispatches the cancel notification off the EDT.
                control.stopCurrentMessage();
            }
        } catch (Exception ex) {
            LOG.info("Error requesting message cancellation: {0}", ExceptionUtils.getMessage(ex));
        } finally {
            // Show "Stopped" immediately — don't wait for cancel notification to be sent.
            SwingUtilities.invokeLater(() -> {
                try {
                    statusController.setStatus("STATUS_Stopped");
                    statusController.stopThinking();
                    statusController.disarmRunWatchdog();
                    if (chatPanel != null) {
                        chatPanel.stopStreaming();
                    }
                } catch (Exception ex) {
                    LOG.info("Error during stop UI reset: {0}", ExceptionUtils.getMessage(ex));
                } finally {
                    if (statusController != null) {
                        statusController.updateButtonState(false);
                        statusController.setInputEnabled(true);
                    }
                    // The turn-state callback marks STOPPING; ending the turn here could race
                    // the background cancel request and make it a no-op.
                    Runnable done = onMessageDone.get();
                    SessionControl now = currentSession.get();
                    if (done != null && (now == null || !now.isTurnActive())) {
                        try {
                            done.run();
                        } catch (Exception ex) {
                            LOG.info("Error running message done callback: {0}", ExceptionUtils.getMessage(ex));
                        }
                    }
                }
            });
        }
    }

    /**
     * Records the {@code usage} object of a {@code session/prompt} result as one
     * stats row (CAP-2). A result with no {@code usage} object writes no row.
     * Called on the RPC completion thread, never the EDT.
     */
    void capturePromptUsage(String sessionId, JsonNode result) {
        if (result == null || sessionId == null) {
            return;
        }
        JsonNode meta = result.get("_meta");
        JsonNode usage = result.get("usage");
        if ((usage == null || !usage.isObject()) && meta != null) {
            usage = meta.get("usage");
        }
        if (usage == null || !usage.isObject()) {
            return;
        }
        // Grok reports the turn usage in the result _meta; the same turn also arrives
        // in an _x.ai/session_notification frame, so dedupe on the turn id.
        String turnId = meta != null ? meta.path("promptId").asText("") : "";
        if (!UsageTurnDedup.firstCapture(sessionId, turnId)) {
            return;
        }
        UsageStatsStore store = PlatformBridge.serviceSafe(UsageStatsStore.class);
        if (store == null) {
            return;
        }
        SessionQuery sessions = PlatformBridge.serviceSafe(SessionQuery.class);
        Attribution attribution = new Attribution(sessionId,
                sessions != null ? sessions.getHarnessId() : null,
                sessions != null ? sessions.getSessionModelId(sessionId) : null,
                sessions != null ? sessions.getSessionDirectory(sessionId) : null);
        store.recordPromptUsage(PromptUsageRows.from(attribution, usage));
    }
}
