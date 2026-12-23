package github.anandb.netbeans.ui.components.editor;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.JTextComponent;

import com.fasterxml.jackson.databind.JsonNode;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.support.CommitMessageSupport;
import github.anandb.netbeans.support.CommitMessageSupport.CommitDiffContext;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Coordinates AI commit message generation for a single Commit dialog instance:
 * off-EDT diff collection, {@link SessionControl} pre-flight checks, temporary
 * {@link SessionListener} text capture (ACP v1 and projected v2), trailing-chunk
 * settle, overwrite confirmation, cancel, and dialog-close cleanup.
 */
final class CommitMessageGenerator {

    private static final Logger LOG = Logger.from(CommitMessageGenerator.class);

    /** Dedicated processor for VCS diff/log subprocesses (never EDT, never common pool). */
    private static final RequestProcessor DIFF_RP = new RequestProcessor("ACP-CommitDiff", 1);

    /**
     * Short settle window after {@link TurnState#IDLE} so any trailing reader-thread
     * {@code onSessionUpdate} chunk still lands in the buffer before finalizing.
     */
    static final int DEFAULT_SETTLE_DELAY_MS = 120;

    /** Dispatches an auxiliary prompt with an optional error callback for RPC failures. */
    @FunctionalInterface
    interface AuxiliaryPromptSender {
        boolean send(String prompt, String echoLabel, Consumer<String> onError);
    }

    private final JTextComponent messageTextArea;
    private final Supplier<Supplier<CommitDiffContext>> diffSnapshotFactory;
    private final Consumer<Boolean> busyCallback;
    private final Consumer<String> statusCallback;
    private final BooleanSupplier overwriteConfirmer;
    private final Supplier<SessionControl> sessionControlSupplier;
    private final Supplier<SessionExportControl> exportControlSupplier;
    private final BooleanSupplier auxiliaryReadyCheck;
    private final AuxiliaryPromptSender promptSender;
    private final Runnable turnStopper;
    private final int settleDelayMs;

    private boolean busy;
    private boolean disposed;
    private boolean promptInFlight;
    private int runId;
    private SessionControl activeSessionControl;
    private CaptureListener activeListener;
    private Timer settleTimer;

    CommitMessageGenerator(
            JTextComponent messageTextArea,
            Supplier<Supplier<CommitDiffContext>> diffSnapshotFactory,
            Consumer<Boolean> busyCallback,
            Consumer<String> statusCallback) {
        this(messageTextArea,
                diffSnapshotFactory,
                busyCallback,
                statusCallback,
                () -> confirmOverwrite(messageTextArea),
                PlatformBridge::sessionControl,
                () -> PlatformBridge.serviceSafe(SessionExportControl.class),
                AssistantTarget::canSendAuxiliaryPrompt,
                AssistantTarget::sendAuxiliaryPrompt,
                AssistantTarget::stopActiveTurn,
                DEFAULT_SETTLE_DELAY_MS);
    }

    CommitMessageGenerator(
            JTextComponent messageTextArea,
            Supplier<Supplier<CommitDiffContext>> diffSnapshotFactory,
            Consumer<Boolean> busyCallback,
            Consumer<String> statusCallback,
            BooleanSupplier overwriteConfirmer,
            Supplier<SessionControl> sessionControlSupplier,
            Supplier<SessionExportControl> exportControlSupplier,
            BooleanSupplier auxiliaryReadyCheck,
            AuxiliaryPromptSender promptSender,
            Runnable turnStopper,
            int settleDelayMs) {
        this.messageTextArea = messageTextArea;
        this.diffSnapshotFactory = diffSnapshotFactory;
        this.busyCallback = busyCallback;
        this.statusCallback = statusCallback;
        this.overwriteConfirmer = overwriteConfirmer;
        this.sessionControlSupplier = sessionControlSupplier;
        this.exportControlSupplier = exportControlSupplier;
        this.auxiliaryReadyCheck = auxiliaryReadyCheck;
        this.promptSender = promptSender;
        this.turnStopper = turnStopper;
        this.settleDelayMs = Math.max(0, settleDelayMs);
    }

    boolean isBusy() {
        return busy;
    }

    /** Starts generation on the EDT after pre-flight and overwrite confirmation checks. */
    void start() {
        runOnEdt(this::startOnEdt);
    }

    private void startOnEdt() {
        if (disposed || busy) {
            return;
        }
        String preflightFailure = checkSessionAvailability();
        if (preflightFailure != null) {
            updateStatus(preflightFailure);
            return;
        }
        String existing = messageTextArea.getText();
        if (existing != null && !existing.isBlank()) {
            if (!overwriteConfirmer.getAsBoolean()) {
                return;
            }
            if (disposed || busy) {
                return;
            }
            // Re-check after modal confirm dialog returns.
            preflightFailure = checkSessionAvailability();
            if (preflightFailure != null) {
                updateStatus(preflightFailure);
                return;
            }
        }

        Supplier<CommitDiffContext> offEdtCollector;
        try {
            offEdtCollector = diffSnapshotFactory.get();
        } catch (RuntimeException ex) {
            LOG.log(Level.FINE, "Could not snapshot commit dialog state: {0}", ex.getMessage());
            updateStatus(UIUtils.msg("STATUS_CommitDiffFailed", safeErrorMessage(ex)));
            return;
        }
        if (offEdtCollector == null) {
            updateStatus(UIUtils.msg("STATUS_CommitNoChanges"));
            return;
        }

        final int currentRun = ++runId;
        setBusy(true);
        updateStatus(UIUtils.msg("STATUS_CommitCollectingDiff"));

        DIFF_RP.post(() -> {
            CommitDiffContext ctx;
            try {
                ctx = offEdtCollector.get();
            } catch (Exception ex) {
                LOG.log(Level.FINE, "Failed to collect commit diff: {0}", ex.getMessage());
                ctx = CommitDiffContext.error(safeErrorMessage(ex));
            }
            final CommitDiffContext result = ctx;
            SwingUtilities.invokeLater(() -> onDiffCollected(currentRun, result));
        });
    }

    private void onDiffCollected(int currentRun, CommitDiffContext ctx) {
        if (disposed || currentRun != runId) {
            return;
        }
        if (ctx == null || ctx.hasError()) {
            setBusy(false);
            String reason = ctx != null ? ctx.errorMessage() : UIUtils.msg("MSG_UnknownError");
            updateStatus(UIUtils.msg("STATUS_CommitDiffFailed", reason));
            return;
        }
        if (!ctx.hasChanges()) {
            setBusy(false);
            updateStatus(UIUtils.msg("STATUS_CommitNoChanges"));
            return;
        }

        String preflightFailure = checkSessionAvailability();
        if (preflightFailure != null) {
            setBusy(false);
            updateStatus(preflightFailure);
            return;
        }

        SessionControl session = sessionControlSupplier.get();
        String sessionId = session != null ? session.getCurrentSessionId() : null;
        if (session == null || sessionId == null || sessionId.isBlank()) {
            setBusy(false);
            updateStatus(UIUtils.msg("STATUS_CommitNoSession"));
            return;
        }

        String prompt = CommitMessageSupport.buildPrompt(ctx);

        CaptureListener listener = new CaptureListener(currentRun, sessionId);
        activeSessionControl = session;
        activeListener = listener;
        promptInFlight = true;
        session.addSessionListener(listener);

        boolean accepted;
        try {
            accepted = promptSender.send(prompt, UIUtils.msg("LBL_CommitEchoPrompt"),
                    reason -> failGeneration(currentRun, reason));
        } catch (RuntimeException ex) {
            LOG.log(Level.FINE, "Failed to dispatch commit message prompt: {0}", ex.getMessage());
            detachListenerAndStopTimer();
            promptInFlight = false;
            setBusy(false);
            updateStatus(UIUtils.msg("STATUS_CommitError", safeErrorMessage(ex)));
            return;
        }

        if (!accepted) {
            detachListenerAndStopTimer();
            promptInFlight = false;
            setBusy(false);
            String reason = checkSessionAvailability();
            updateStatus(reason != null ? reason : UIUtils.msg("STATUS_CommitSessionBusy"));
            return;
        }

        // Only update to "Generating..." if still in this run (a synchronous test double may have finalized).
        if (!disposed && currentRun == runId && promptInFlight) {
            updateStatus(UIUtils.msg("STATUS_CommitGenerating"));
        }
    }

    /** Cancels any in-flight diff collection or prompt generation. */
    void cancel() {
        runOnEdt(() -> abortRun(false));
    }

    /** Disposes this generator on dialog close; suppresses all future UI writes. */
    void dispose() {
        runOnEdt(() -> abortRun(true));
    }

    private void abortRun(boolean disposing) {
        if (disposing) {
            disposed = true;
        }
        boolean wasInFlight = promptInFlight;
        runId++;
        promptInFlight = false;
        detachListenerAndStopTimer();
        if (wasInFlight && turnStopper != null) {
            try {
                turnStopper.run();
            } catch (RuntimeException ex) {
                LOG.log(Level.FINE, "Could not stop commit message generation: {0}", ex.getMessage());
            }
        }
        if (!disposing) {
            setBusy(false);
            updateStatus(UIUtils.msg("STATUS_CommitCancelled"));
        } else {
            busy = false;
        }
    }

    private void scheduleFinalize(int currentRun) {
        runOnEdt(() -> {
            if (disposed || currentRun != runId || !promptInFlight) {
                return;
            }
            if (settleDelayMs <= 0) {
                finalizeGeneration(currentRun);
                return;
            }
            if (settleTimer != null) {
                return;
            }
            settleTimer = new Timer(settleDelayMs, e -> finalizeGeneration(currentRun));
            settleTimer.setRepeats(false);
            settleTimer.start();
        });
    }

    private void finalizeGeneration(int currentRun) {
        if (disposed || currentRun != runId) {
            return;
        }
        CaptureListener listener = activeListener;
        String raw = listener != null ? listener.drainText() : "";
        detachListenerAndStopTimer();
        promptInFlight = false;

        String sanitized = CommitMessageSupport.sanitizeReply(raw);
        setBusy(false);
        if (sanitized.isEmpty()) {
            updateStatus(UIUtils.msg("STATUS_CommitEmptyReply"));
            return;
        }
        messageTextArea.setText(sanitized);
        messageTextArea.setCaretPosition(sanitized.length());
        updateStatus("");
    }

    private void failGeneration(int currentRun, String errorMessage) {
        runOnEdt(() -> {
            if (disposed || currentRun != runId) {
                return;
            }
            detachListenerAndStopTimer();
            promptInFlight = false;
            setBusy(false);
            String detail = errorMessage != null && !errorMessage.isBlank()
                    ? errorMessage : UIUtils.msg("MSG_UnknownError");
            updateStatus(UIUtils.msg("STATUS_CommitError", detail));
        });
    }

    private void detachListenerAndStopTimer() {
        if (settleTimer != null) {
            settleTimer.stop();
            settleTimer = null;
        }
        if (activeListener != null) {
            activeListener.close();
            if (activeSessionControl != null) {
                try {
                    activeSessionControl.removeSessionListener(activeListener);
                } catch (RuntimeException ex) {
                    LOG.log(Level.FINE, "Could not detach session listener: {0}", ex.getMessage());
                }
            }
        }
        activeListener = null;
        activeSessionControl = null;
    }

    private String checkSessionAvailability() {
        SessionControl session = sessionControlSupplier.get();
        if (session == null) {
            return UIUtils.msg("STATUS_CommitNoSession");
        }
        String sessionId = session.getCurrentSessionId();
        if (sessionId == null || sessionId.isBlank()
                || session.getCurrentState() == SessionState.IDLE) {
            return UIUtils.msg("STATUS_CommitNoSession");
        }
        if (!session.canSendMessage()
                || session.getCurrentState() == SessionState.LOADING
                || session.isTurnActive()
                || session.canStopMessage()) {
            return UIUtils.msg("STATUS_CommitSessionBusy");
        }
        SessionExportControl export = exportControlSupplier.get();
        if (export != null && export.isTranscriptCaptureActive(sessionId)) {
            return UIUtils.msg("STATUS_CommitSessionBusy");
        }
        if (auxiliaryReadyCheck != null && !auxiliaryReadyCheck.getAsBoolean()) {
            return UIUtils.msg("STATUS_CommitSessionBusy");
        }
        return null;
    }

    private void setBusy(boolean newBusy) {
        this.busy = newBusy;
        if (!disposed && busyCallback != null) {
            busyCallback.accept(newBusy);
        }
    }

    private void updateStatus(String text) {
        if (!disposed && statusCallback != null) {
            statusCallback.accept(text == null ? "" : text);
        }
    }

    private static void runOnEdt(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    private static boolean confirmOverwrite(JTextComponent area) {
        int choice = JOptionPane.showConfirmDialog(
                SwingUtilities.getWindowAncestor(area),
                UIUtils.msg("MSG_ConfirmOverwriteCommitMessage"),
                UIUtils.msg("TITLE_ConfirmOverwriteCommitMessage"),
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        return choice == JOptionPane.YES_OPTION;
    }

    private static String safeErrorMessage(Throwable ex) {
        String msg = ex.getMessage();
        return msg != null && !msg.isBlank() ? msg : ex.getClass().getSimpleName();
    }

    /**
     * Extracts visible assistant text from a {@link SessionUpdate}, supporting both ACP v1
     * ({@code agent_message_chunk} and {@code message}) and projected ACP v2
     * ({@code agent_message_chunk}). Ignores thoughts, tools, notices, user messages, and
     * content annotated with {@code audience: ["assistant"]} or {@code tags: ["hidden"]}.
     */
    static String extractVisibleAssistantText(SessionUpdate update) {
        if (update == null || update.update() == null || update.update().type() == null) {
            return "";
        }
        MessageType type = update.update().type();
        if (type == MessageType.agent_message_chunk) {
            return extractChunkText(update.content());
        }
        if (type == MessageType.message) {
            return extractMessageText(update.message());
        }
        return "";
    }

    private static String extractChunkText(JsonNode content) {
        if (content == null || content.isNull()) {
            return "";
        }
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                String text = extractTextBlock(part);
                if (!text.isEmpty()) {
                    sb.append(text);
                }
            }
            return sb.toString();
        }
        return extractTextBlock(content);
    }

    private static String extractTextBlock(JsonNode node) {
        if (node == null || !node.isObject() || shouldSkipContent(node)) {
            return "";
        }
        String blockType = node.path("type").asText("");
        if (blockType.isEmpty() || "text".equals(blockType)) {
            return node.path("text").asText("");
        }
        return "";
    }

    private static boolean shouldSkipContent(JsonNode content) {
        JsonNode annotations = content != null && content.isObject() ? content.get("annotations") : null;
        if (annotations == null || !annotations.isObject()) {
            return false;
        }
        return arrayContainsText(annotations.get("audience"), "assistant")
                || arrayContainsText(annotations.get("tags"), "hidden");
    }

    private static boolean arrayContainsText(JsonNode node, String expected) {
        if (node == null || !node.isArray()) {
            return false;
        }
        for (JsonNode entry : node) {
            if (expected.equals(entry.asText())) {
                return true;
            }
        }
        return false;
    }

    private static String extractMessageText(Message msg) {
        if (msg == null || "user".equals(msg.type()) || "thinking".equals(msg.state())) {
            return "";
        }
        Message.Completion completion = msg.completion();
        if (completion == null) {
            return "";
        }
        List<Message.ContentPart> parts = completion.parts();
        if (parts != null && !parts.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Message.ContentPart part : parts) {
                if (part == null || isHiddenPart(part)) {
                    continue;
                }
                if ((part.type() == null || "text".equals(part.type()))
                        && part.text() != null && !part.text().isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append("\n\n");
                    }
                    sb.append(part.text());
                }
            }
            return sb.toString();
        }
        return completion.text() != null ? completion.text() : "";
    }

    private static boolean isHiddenPart(Message.ContentPart part) {
        Message.Annotations ann = part.annotations();
        if (ann == null) {
            return false;
        }
        if (ann.audience() != null && ann.audience().contains("assistant")) {
            return true;
        }
        return ann.tags() != null && ann.tags().contains("hidden");
    }

    private static String extractErrorDetail(SessionUpdate.UpdateData ud) {
        if (ud == null) {
            return UIUtils.msg("MSG_UnknownError");
        }
        JsonNode err = ud.error();
        if (err != null && !err.isNull()) {
            String errText = err.isTextual() ? err.asText("") : err.path("message").asText("");
            if (!errText.isBlank()) {
                return errText.strip();
            }
        }
        if (ud.description() != null && !ud.description().isBlank()) {
            return ud.description().strip();
        }
        String chunkText = extractChunkText(ud.content());
        if (!chunkText.isBlank()) {
            return chunkText.strip();
        }
        return UIUtils.msg("MSG_UnknownError");
    }

    private final class CaptureListener implements SessionListener {

        private final int listenerRunId;
        private final String targetSessionId;
        private final Object lock = new Object();
        private final StringBuilder buffer = new StringBuilder();
        private volatile boolean closed;

        private CaptureListener(int listenerRunId, String targetSessionId) {
            this.listenerRunId = listenerRunId;
            this.targetSessionId = targetSessionId;
        }

        private void close() {
            closed = true;
        }

        private String drainText() {
            synchronized (lock) {
                String text = buffer.toString();
                buffer.setLength(0);
                return text;
            }
        }

        @Override
        public void onSessionListUpdated(List<Session> sessions) {
        }

        @Override
        public void onSessionStarted(String sessionId) {
        }

        @Override
        public void onSessionLoaded(String sessionId, List<SessionConfigOption> configOptions, boolean isStartup) {
        }

        @Override
        public void onSessionLoading(boolean isLoading) {
        }

        @Override
        public void onSessionError(String message) {
            if (!closed) {
                failGeneration(listenerRunId, message);
            }
        }

        @Override
        public void onServerRestarted() {
            if (!closed) {
                failGeneration(listenerRunId, UIUtils.msg("STATUS_ServerRestarted"));
            }
        }

        @Override
        public void onSessionEvicted(String sessionId) {
            if (!closed && targetSessionId.equals(sessionId)) {
                failGeneration(listenerRunId, UIUtils.msg("STATUS_SessionDeleted"));
            }
        }

        @Override
        public void onTurnStateChanged(TurnState state) {
            if (!closed && state == TurnState.IDLE) {
                scheduleFinalize(listenerRunId);
            }
        }

        @Override
        public void onSessionUpdate(SessionUpdate update) {
            if (closed || update == null) {
                return;
            }
            String updateSession = update.sessionId();
            if (updateSession != null && !updateSession.equals(targetSessionId)) {
                return;
            }
            SessionUpdate.UpdateData ud = update.update();
            if (ud != null && ud.type() == MessageType.state_update) {
                if ("idle".equalsIgnoreCase(ud.state()) && "error".equalsIgnoreCase(ud.stopReason())) {
                    failGeneration(listenerRunId, extractErrorDetail(ud));
                }
                return;
            }
            if (ud != null && ud.type() == MessageType.error_response) {
                failGeneration(listenerRunId, extractErrorDetail(ud));
                return;
            }
            String text = extractVisibleAssistantText(update);
            if (!text.isEmpty()) {
                synchronized (lock) {
                    if (!closed) {
                        buffer.append(text);
                    }
                }
            }
        }
    }
}
