package github.anandb.netbeans.ui.components.session;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.InterjectSupport;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.SteerEchoes;
import github.anandb.netbeans.support.SteeringRequest;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.composer.AttachmentManager;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;

/**
 * Mid-turn steering: adds user text to the running turn instead of starting a new
 * prompt. Extracted from {@link MessageSender}; the composer-restore and local-echo
 * primitives stay with the sender and arrive here as callbacks.
 */
final class TurnSteering {

    private static final Logger LOG = Logger.from(TurnSteering.class);

    /** Draws the local echo bubble for a steer draft (the sender owns echo rendering). */
    @FunctionalInterface
    interface LocalEchoDrawer {
        void draw(String text, List<AttachedFile> attachedFiles, String messageId);
    }

    /** Late-bound like the sender's own service field: tests inject services after construction. */
    private final Supplier<SessionControl> currentSession;
    private final AttachmentManager attachmentManager;
    private final PlaceholderTextArea inputArea;
    private final ChatThreadPanel chatPanel;
    private final StatusController statusController;
    private final Runnable paperclipUpdater;
    private final Runnable inputFocusRequester;
    private final BooleanSupplier turnRunning;
    private final Consumer<String> restoreComposerText;
    private final Consumer<List<AttachedFile>> restoreAttachments;
    private final LocalEchoDrawer localEchoDrawer;

    TurnSteering(Supplier<SessionControl> currentSession,
                 AttachmentManager attachmentManager,
                 PlaceholderTextArea inputArea,
                 ChatThreadPanel chatPanel,
                 StatusController statusController,
                 Runnable paperclipUpdater,
                 Runnable inputFocusRequester,
                 BooleanSupplier turnRunning,
                 Consumer<String> restoreComposerText,
                 Consumer<List<AttachedFile>> restoreAttachments,
                 LocalEchoDrawer localEchoDrawer) {
        this.currentSession = currentSession;
        this.attachmentManager = attachmentManager;
        this.inputArea = inputArea;
        this.chatPanel = chatPanel;
        this.statusController = statusController;
        this.paperclipUpdater = paperclipUpdater;
        this.inputFocusRequester = inputFocusRequester;
        this.turnRunning = turnRunning;
        this.restoreComposerText = restoreComposerText;
        this.restoreAttachments = restoreAttachments;
        this.localEchoDrawer = localEchoDrawer;
    }

    /**
     * Adds the text to the running turn. Returns false when the harness cannot
     * steer right now, leaving the caller to queue or to start a new prompt.
     * The mechanisms are: a dedicated extension (goose), a slash command the
     * harness interprets as guidance (Hermes {@code /steer}), the cross-adapter
     * {@code _session/steering} extension the agent advertises, Grok Build's
     * {@code x.ai/interject} extension, and Dirac's {@code dev.dirac/whisper}
     * notification.
     */
    boolean trySteer(String text, ProcessControl proc) {
        if (proc == null || !turnRunning.getAsBoolean()) {
            return false;
        }
        Harness caps = proc.getCapabilities();
        if (caps != null && caps.supportsSessionSteer()) {
            return tryExtensionSteer(text, proc);
        }
        if (caps != null && caps.supportsSlashSteer()) {
            return trySlashSteer(text, proc);
        }
        if (proc.supportsSessionSteering()) {
            return tryProtocolSteer(text, proc);
        }
        if (caps != null && caps.supportsInterject() && InterjectSupport.isSupported()) {
            return tryInterject(text, proc);
        }
        // Whisper and Kiro steer are per-connection: the contract reads the
        // handshake advertisement, so no catalog id gate is needed here.
        if (proc.supportsWhisperSteering()) {
            return tryWhisperSteer(text, proc);
        }
        if (proc.supportsKiroSteering()) {
            return tryKiroSteer(text, proc);
        }
        return false;
    }

    /** Steers through the harness's own extension (goose `_goose/unstable/session/steer`). */
    private boolean tryExtensionSteer(String text, ProcessControl proc) {
        String sessionId = currentSession.get().getCurrentSessionId();
        if (sessionId == null || proc.getActiveRunId(sessionId) == null) {
            return false;
        }
        SteerDraft draft = prepareSteerDraft(text, proc);
        if (draft == null) {
            return false;
        }
        proc.steerMessage(sessionId, draft.echoText(), draft.fileBlocks())
                .thenAccept(result -> {
                    String messageId = result != null && result.has("messageId")
                            ? result.get("messageId").asText() : null;
                    // goose streams the queued steer back later; the local echo already
                    // drew it, so that echo is skipped by its server message id.
                    if (PluginSettings.isEchoUserInput()) {
                        SteerEchoes.expect(sessionId, messageId);
                    }
                    LOG.info("Steered running turn for session {0}, messageId={1}", sessionId, messageId);
                })
                .exceptionally(ex -> {
                    onSteerFailure(ex, draft);
                    return null;
                });
        return true;
    }

    /**
     * Steers through Hermes' {@code /steer} slash command. The harness answers the
     * steer prompt with an immediate {@code end_turn} while the original turn keeps
     * running, so this route deliberately does not touch the send generation or the
     * turn-end handlers — the original prompt's completion still ends the turn.
     */
    private boolean trySlashSteer(String text, ProcessControl proc) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty() || !attachmentManager.getAttachments().isEmpty()) {
            return false; // attachments cannot travel through a text-only slash command
        }
        if (trimmed.startsWith("/") && !trimmed.equals("/steer") && !trimmed.startsWith("/steer ")) {
            return false; // leave /queue, /compact, ... to their normal routing
        }
        String sessionId = currentSession.get().getCurrentSessionId();
        if (sessionId == null) {
            return false;
        }
        String steerCommand = trimmed.startsWith("/steer") ? text : "/steer " + text;
        inputArea.setText("");
        final String echoText = text;
        final String echoMessageId = UUID.randomUUID().toString();
        if (PluginSettings.isEchoUserInput()) {
            chatPanel.addMessage(new ProcessedMessage.Builder()
                    .messageType(MessageType.user_message_chunk)
                    .text(echoText)
                    .rawText(echoText)
                    .messageId(echoMessageId)
                    .build());
        }
        proc.sendMessage(sessionId, steerCommand, null, List.of())
                .exceptionally(ex -> {
                    SwingUtilities.invokeLater(() -> {
                        statusController.setStatus("STATUS_Error", PromptCompletion.failureReason(ex));
                        restoreComposerText.accept(echoText);
                        // The steer never landed: drop the echo so a resend does not
                        // draw a second identical bubble.
                        chatPanel.removeMessageBubble(echoMessageId);
                        keepTurnAliveAfterFailedSteer();
                        inputFocusRequester.run();
                    });
                    return null;
                });
        return true;
    }

    /**
     * Injected guidance joins the original turn and never starts or ends it. A turn-gone
     * outcome restores the draft and clears that session's stale turn state.
     */
    private boolean tryProtocolSteer(String text, ProcessControl proc) {
        return steerViaDraft(text, proc,
                prepared -> proc.steerSession(prepared.sessionId(), prepared.draft().echoText(),
                        prepared.draft().fileBlocks()),
                (prepared, result) -> {
                    String sessionId = prepared.sessionId();
                    SteerDraft draft = prepared.draft();
                    if (SteeringRequest.isInjected(result)) {
                        // Adapters that stream the injected message back would draw it twice;
                        // the reply carries no message id, so the echo is matched by text.
                        if (PluginSettings.isEchoUserInput()) {
                            SteerEchoes.expectText(sessionId, draft.echoText());
                        }
                        LOG.info("Steered running turn for session {0} via {1}",
                                sessionId, SteeringRequest.METHOD);
                        return;
                    }
                    // `promptRequired`/`startedNewTurn`: the turn this was meant for is already
                    // gone, so hand the text back rather than drop it silently. Any other outcome
                    // (omp's `failed`) is a real delivery error and is surfaced as one.
                    boolean turnGone = SteeringRequest.isTurnGone(result);
                    String outcome = SteeringRequest.outcome(result);
                    SessionControl control = currentSession.get();
                    if (turnGone && control != null) {
                        control.onTurnEnded(sessionId);
                    }
                    SwingUtilities.invokeLater(() -> {
                        if (turnGone) {
                            statusController.setStatus("STATUS_SteerTurnEnded");
                        } else {
                            statusController.setStatus("STATUS_Error", outcome != null ? outcome
                                    : UIUtils.msg("MSG_NoOutcome"));
                        }
                        restoreFailedSteer(draft);
                        if (!turnGone) {
                            keepTurnAliveAfterFailedSteer();
                        }
                    });
                });
    }

    /**
     * Interjects through Grok Build's {@code x.ai/interject} extension. The interjection joins
     * the running turn at the next safe point; live user echo is opt-in via
     * {@code x.ai/userMessageEcho}, which the plugin does not send, so the local echo is the only
     * renderer and no {@code SteerEchoes} expectation is registered.
     */
    private boolean tryInterject(String text, ProcessControl proc) {
        return steerViaDraft(text, proc,
                prepared -> proc.interjectMessage(prepared.sessionId(), prepared.draft().echoText(),
                        prepared.draft().fileBlocks()),
                (prepared, result) -> LOG.info("Interjected running turn for session {0}",
                        prepared.sessionId()));
    }

    /** A prepared steer: the session plus the draft built for it. */
    private record PreparedSteer(String sessionId, SteerDraft draft) {}

    /**
     * Shared draft-send route (protocol steer, interject): resolves the session,
     * prepares the draft, sends it, and routes acceptance/failure. Returns false
     * only when the route does not apply (no session, or nothing to steer).
     */
    private boolean steerViaDraft(String text, ProcessControl proc,
                                  Function<PreparedSteer, CompletableFuture<JsonNode>> send,
                                  BiConsumer<PreparedSteer, JsonNode> onAccepted) {
        String sessionId = currentSession.get().getCurrentSessionId();
        if (sessionId == null) {
            return false;
        }
        SteerDraft draft = prepareSteerDraft(text, proc);
        if (draft == null) {
            return false;
        }
        PreparedSteer prepared = new PreparedSteer(sessionId, draft);
        send.apply(prepared)
                .thenAccept(result -> onAccepted.accept(prepared, result))
                .exceptionally(ex -> {
                    onSteerFailure(ex, draft);
                    return null;
                });
        return true;
    }

    /**
     * Steers through Dirac's {@code dev.dirac/whisper} notification. It carries text only and
     * has no reply (a status notification reports acceptance), so attachments keep the queue
     * route and a missing connection restores the draft as a delivery failure. Dirac does not
     * echo the guidance back, so the local echo is the only renderer and no
     * {@code SteerEchoes} expectation is registered.
     */
    private boolean tryWhisperSteer(String text, ProcessControl proc) {
        return tryTextOnlySteer(text, proc, proc::whisperMessage,
                "Whispered guidance into running turn for session {0}");
    }

    /**
     * Steers through Kiro's {@code _session/steer} notification. Sent without a JSON-RPC
     * {@code id} so the server's {@code end_turn} reply never reaches the client and cannot
     * interfere with the running turn's SSE stream. Only attempted when the running build
     * advertises {@code _session/steer} in {@code agentCapabilities._meta.kiro.extensionMethods};
     * builds that omit it silently drop the notification and fall back to the queue route.
     * Text-only: messages with attachments fall back to the queue route. Kiro does not echo
     * the guidance back, so no {@code SteerEchoes} expectation is registered.
     */
    private boolean tryKiroSteer(String text, ProcessControl proc) {
        return tryTextOnlySteer(text, proc, proc::kiroSteerMessage,
                "Steered running Kiro turn for session {0}");
    }

    /**
     * Shared text-only steer route (whisper, Kiro): plain text only, no attachments, no reply.
     * A {@code false} send restores the draft as a delivery failure; returns false only when
     * the route does not apply (blank text, attachments present, no session, nothing to steer).
     */
    private boolean tryTextOnlySteer(String text, ProcessControl proc,
                                     BiFunction<String, String, Boolean> send,
                                     String successLog) {
        if (text == null || text.isBlank() || !attachmentManager.getAttachments().isEmpty()) {
            return false;
        }
        String sessionId = currentSession.get().getCurrentSessionId();
        if (sessionId == null) {
            return false;
        }
        SteerDraft draft = prepareSteerDraft(text, proc);
        if (draft == null) {
            return false;
        }
        if (!send.apply(sessionId, draft.echoText())) {
            onSteerFailure(new IllegalStateException("No ACP connection"), draft);
            return true;
        }
        LOG.info(successLog, sessionId);
        return true;
    }

    /** Attachment snapshot, cleared composer state and local echo shared by the steer routes. */
    private record SteerDraft(List<AttachedFile> attachedFiles,
            List<Map<String, Object>> fileBlocks, String echoText, String echoMessageId) {
    }

    /**
     * Builds the file blocks, clears the composer and draws the local echo. Returns null
     * when there is nothing to steer (no text and no attachments).
     */
    private SteerDraft prepareSteerDraft(String text, ProcessControl proc) {
        List<AttachedFile> attachedFiles = attachmentManager.getAttachments();
        if ((text == null || text.isEmpty()) && attachedFiles.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> fileBlocks = attachmentManager.buildFileBlocks(
                proc.supportsEmbeddedContext(), proc.supportsImagePrompts(),
                proc.supportsAudioPrompts());
        attachmentManager.clear();
        paperclipUpdater.run();
        inputArea.setText("");
        String echoText = text == null ? "" : text;
        String echoMessageId = UUID.randomUUID().toString();
        if (PluginSettings.isEchoUserInput()) {
            localEchoDrawer.draw(echoText, attachedFiles, echoMessageId);
        }
        return new SteerDraft(attachedFiles, fileBlocks, echoText, echoMessageId);
    }

    /** Reports a steer delivery error, then restores the text, echo bubble and attachments. */
    private void onSteerFailure(Throwable ex, SteerDraft draft) {
        SwingUtilities.invokeLater(() -> {
            statusController.setStatus("STATUS_Error", PromptCompletion.failureReason(ex));
            restoreFailedSteer(draft);
            keepTurnAliveAfterFailedSteer();
        });
    }

    /**
     * A failed steer does not end the original turn. A harness that answers the failed steer
     * with its own end-of-turn can have put the panel back on Go, so re-assert Stop, the
     * watchdog and the input whenever that turn is still running. Mirrors the mid-turn
     * branch of {@code PromptCompletion.onPromptFailed}.
     */
    private void keepTurnAliveAfterFailedSteer() {
        if (!turnRunning.getAsBoolean()) {
            return;
        }
        statusController.setInputEnabled(true);
        statusController.updateButtonState(true);
        if (!statusController.isRunWatchdogArmed()) {
            statusController.armRunWatchdog();
        }
        statusController.touchRunActivity();
    }

    /** Undoes a steer draft that never landed; the caller sets the status first. */
    private void restoreFailedSteer(SteerDraft draft) {
        restoreComposerText.accept(draft.echoText());
        chatPanel.removeMessageBubble(draft.echoMessageId());
        restoreAttachments.accept(draft.attachedFiles());
        inputFocusRequester.run();
    }
}
