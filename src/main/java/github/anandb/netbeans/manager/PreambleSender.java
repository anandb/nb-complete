package github.anandb.netbeans.manager;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.openide.awt.NotificationDisplayer;
import org.openide.util.NbBundle;

import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreambleTemplateException;
import github.anandb.netbeans.support.PreambleTemplateStore;

/**
 * Sends the cached, evaluated Markdown startup preamble for a new session. Extracted
 * from SessionManager; the prompt transport is injected so the facade keeps its
 * assistant-only prompt sender.
 */
final class PreambleSender {

    private static final Logger LOG = Logger.from(PreambleSender.class);

    /** Sends one assistant-only {@code session/prompt} and reports internal-message state. */
    @FunctionalInterface
    interface PromptSender {
        CompletableFuture<?> send(String sessionId, String text, String label);
    }

    private final SessionEventBus events;
    private final PromptSender promptSender;

    /** True only when the preamble was actually delivered inside {@code session/new}. */
    private final BooleanSupplier systemPromptAttached;
    private volatile BiFunction<String, List<SessionConfigOption>, CompletableFuture<Void>> beforeHandler;

    PreambleSender(SessionEventBus events, PromptSender promptSender) {
        this(events, promptSender, () -> false);
    }

    PreambleSender(SessionEventBus events, PromptSender promptSender, BooleanSupplier systemPromptAttached) {
        this.events = events;
        this.promptSender = promptSender;
        this.systemPromptAttached = systemPromptAttached != null ? systemPromptAttached : () -> false;
    }

    void setBeforeHandler(
            BiFunction<String, List<SessionConfigOption>, CompletableFuture<Void>> handler) {
        this.beforeHandler = handler;
    }

    /**
     * Runs the optional pre-preamble handler (config dialog), then sends the preamble.
     * When the agent supports client-provided system prompts, the preamble was already
     * delivered in {@code session/new}, so no {@code session/prompt} chunks are posted.
     * A skipped or empty preamble still reports done so the loading indicator clears.
     * The preamble template is global (no project-specific overrides).
     */
    void sendForNewSession(String sessionId, List<SessionConfigOption> options) {
        BiFunction<String, List<SessionConfigOption>, CompletableFuture<Void>> handler = beforeHandler;
        if (handler != null) {
            handler.apply(sessionId, options).whenComplete((v, ex) -> sendOrSkip(sessionId));
        } else {
            sendOrSkip(sessionId);
        }
    }

    private void sendOrSkip(String sessionId) {
        try {
            if (systemPromptAttached.getAsBoolean()) {
                events.preambleStarted(sessionId);
                events.preambleDone();
                return;
            }
            if (!send(sessionId)) {
                events.preambleDone();
            }
        } catch (PreambleTemplateException e) {
            events.sessionError(e.getMessage());
            events.preambleDone();
        } catch (RuntimeException e) {
            LOG.warn("Failed to post preamble for session {0}: {1}", sessionId,
                    ExceptionUtils.getRootCauseMessage(e));
            events.sessionError("Preamble template error: " + ExceptionUtils.getRootCauseMessage(e));
            events.preambleDone();
        }
    }

    /** @return true when a prompt was sent; false when the toggle is off or the text is empty */
    private boolean send(String sessionId) {
        String[] chunks = preambleChunks(ExternalToolAvailability::preambleLine, events::sessionError);
        if (chunks == null || chunks.length == 0) {
            return false;
        }
        events.preambleStarted(sessionId);
        sendChunk(sessionId, chunks, 0);
        return true;
    }

    /** Builds the full evaluated startup preamble from the in-memory cache. */
    static String fullPreamble() {
        return fullPreamble(ExternalToolAvailability::preambleLine);
    }

    static String fullPreamble(Supplier<String> renderersLineSupplier) {
        return fullPreamble(renderersLineSupplier, null);
    }

    static String fullPreamble(Supplier<String> renderersLineSupplier,
            Consumer<String> errorSink) {
        if (!PluginSettings.isPreambleEnabled()) {
            return null;
        }
        try {
            String text = PreambleTemplateStore.evaluatedPreamble(renderersLineSupplier).trim();
            return text.isEmpty() ? null : text;
        } catch (PreambleTemplateException e) {
            LOG.warn("Failed to render preamble template: {0}", ExceptionUtils.getRootCauseMessage(e));
            if (errorSink != null) {
                errorSink.accept(e.getMessage());
            } else {
                notifyTemplateFailure(e.getMessage());
            }
            return null;
        }
    }

    /** Shows an evaluation failure outside the IDE log when no session can surface it; never throws. */
    private static void notifyTemplateFailure(String message) {
        SwingUtilities.invokeLater(() -> {
            try {
                NotificationDisplayer displayer = NotificationDisplayer.getDefault();
                if (displayer != null) {
                    displayer.notify(NbBundle.getMessage(PreambleSender.class, "LBL_PreambleTemplateError"),
                            NotificationDisplayer.Priority.HIGH.getIcon(), message, null,
                            NotificationDisplayer.Priority.HIGH);
                }
            } catch (RuntimeException ignored) {
                // Notification is best-effort; the failure is already logged.
            }
        });
    }

    /**
     * Builds the startup prompt chunks from the cached evaluated preamble, split on
     * {@code "\n---\n"}, or returns {@code null} when disabled or empty.
     */
    static String[] preambleChunks() {
        return preambleChunks(ExternalToolAvailability::preambleLine);
    }

    static String[] preambleChunks(Supplier<String> renderersLineSupplier) {
        return preambleChunks(renderersLineSupplier, null);
    }

    static String[] preambleChunks(Supplier<String> renderersLineSupplier,
            Consumer<String> errorSink) {
        String text = fullPreamble(renderersLineSupplier, errorSink);
        if (text == null) {
            return null;
        }
        return StringUtils.splitByWholeSeparator(text, "\n---\n");
    }

    /** Sends preamble chunks sequentially, one at a time. */
    private void sendChunk(String sessionId, String[] chunks, int index) {
        if (index >= chunks.length) {
            events.preambleDone();
            return;
        }

        String chunk = chunks[index].trim();
        if (chunk.isEmpty()) {
            sendChunk(sessionId, chunks, index + 1);
            return;
        }

        String label = "preamble chunk " + (index + 1) + "/" + chunks.length;
        promptSender.send(sessionId, PreambleBlockPattern.wrap(chunk), label)
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to send {0}: {1}", label, ExceptionUtils.getRootCauseMessage(ex));
                    }
                    // Continue with the next chunk even if this one failed.
                    sendChunk(sessionId, chunks, index + 1);
                });
    }
}
