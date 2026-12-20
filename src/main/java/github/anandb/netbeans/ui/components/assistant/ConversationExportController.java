package github.anandb.netbeans.ui.components.assistant;

import static org.apache.commons.lang3.StringUtils.isBlank;

import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.NbBundle;

import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.export.ConversationExporter;
import github.anandb.netbeans.ui.components.export.HtmlConversationExporter;
import github.anandb.netbeans.ui.components.session.StatusController;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;

/**
 * Owns conversation export: the displayed-vs-full prompt, displayed-thread serialization,
 * and full-transcript capture via a background {@code session/load} replay. Extracted from
 * {@link AssistantTopComponent}, which keeps thin delegates for its existing callers.
 */
final class ConversationExportController {

    private static final Logger LOG = Logger.from(ConversationExportController.class);

    /** How long the "Exported: …" confirmation stays in the status row. */
    private static final int EXPORT_STATUS_MS = 2000;

    private final Component parent;
    private final ChatThreadPanel chatPanel;
    private final SessionService sessionService;
    private final StatusController statusController;
    private final BooleanSupplier turnEnded;

    ConversationExportController(Component parent, ChatThreadPanel chatPanel,
            SessionService sessionService, StatusController statusController,
            BooleanSupplier turnEnded) {
        this.parent = parent;
        this.chatPanel = chatPanel;
        this.sessionService = sessionService;
        this.statusController = statusController;
        this.turnEnded = turnEnded;
    }

    public void exportConversation() {
        exportConversationAs("md");
    }

    void exportConversationAs(String format) {
        // If messages are being trimmed, ask whether to include all of them.
        if (!chatPanel.isKeepOlderMessages()) {
            NotifyDescriptor nd = new NotifyDescriptor(
                    NbBundle.getMessage(UIBundle.class, "MSG_ExportPrompt"),
                    NbBundle.getMessage(UIBundle.class, "TITLE_ExportConversation"),
                    NotifyDescriptor.DEFAULT_OPTION,
                    NotifyDescriptor.QUESTION_MESSAGE,
                    new Object[]{
                        NbBundle.getMessage(UIBundle.class, "BTN_ExportDisplayed"),
                        NbBundle.getMessage(UIBundle.class, "BTN_ExportAll")
                    },
                    NbBundle.getMessage(UIBundle.class, "BTN_ExportDisplayed"));
            Object choice = DialogDisplayer.getDefault().notify(nd);
            if (NbBundle.getMessage(UIBundle.class, "BTN_ExportAll").equals(choice)) {
                exportFullTranscript(format);
                return;
            }
            if (choice == null || choice == NotifyDescriptor.CLOSED_OPTION) return;
        }
        exportDisplayedTranscript(format);
    }

    /** Serializes the messages currently shown in the thread. */
    private void exportDisplayedTranscript(String format) {
        String currentId = sessionService.get().getCurrentSessionId();
        String title = currentId != null ? sessionService.get().getSessionTitle(currentId) : null;
        if ("html".equals(format)) {
            String html = chatPanel.getConversationAsHtml(title);
            if (isBlank(html)) return;
            HtmlConversationExporter.export(parent, html,
                    HtmlConversationExporter.defaultFileName(title), exportOutcomeListener());
        } else {
            String markdown = chatPanel.getConversationAsMarkdown(title);
            if (isBlank(markdown)) return;
            ConversationExporter.export(parent, markdown,
                    ConversationExporter.defaultFileName(title), exportOutcomeListener());
        }
    }

    /** True while a transcript capture owns the current session; prompt sends must wait. */
    boolean exportCaptureActive() {
        SessionExportControl export = PlatformBridge.serviceSafe(SessionExportControl.class);
        return export != null
                && export.isTranscriptCaptureActive(sessionService.get().getCurrentSessionId());
    }

    /**
     * Exports the FULL transcript by replaying {@code session/load} in the
     * background. The thread is left exactly as it is — trim state, scroll
     * position and pins. The load cancels the session on the server first, so
     * this refuses while a turn is running; sends are blocked for the (short)
     * capture window by the send gate.
     */
    private void exportFullTranscript(String format) {
        String currentId = sessionService.get().getCurrentSessionId();
        if (currentId == null) {
            statusController.setStatus("STATUS_NoSession");
            return;
        }
        if (!turnEnded.getAsBoolean()) {
            statusController.setStatus("STATUS_ExportBusyTurn");
            return;
        }
        SessionExportControl export = PlatformBridge.serviceSafe(SessionExportControl.class);
        if (export == null) {
            statusController.setStatus("STATUS_ExportFailed",
                    NbBundle.getMessage(UIBundle.class, "MSG_ExportNoService"));
            return;
        }
        if (export.isTranscriptCaptureActive()) {
            // One capture at a time: a second would race the first for the
            // session/load stream and its file chooser.
            statusController.setStatus("STATUS_ExportBusy");
            return;
        }
        String title = sessionService.get().getSessionTitle(currentId);
        statusController.setStatus("STATUS_Exporting");
        export.captureTranscript(currentId).whenComplete((messages, ex) -> {
            if (ex != null) {
                String reason = rootReason(ex);
                LOG.warn("Full-transcript export failed: {0}", reason);
                SwingUtilities.invokeLater(() ->
                        statusController.setStatus("STATUS_ExportFailed", reason));
                return;
            }
            if (messages == null || messages.isEmpty()) {
                SwingUtilities.invokeLater(() ->
                        statusController.setStatus("STATUS_ExportFailed",
                                NbBundle.getMessage(UIBundle.class, "MSG_ExportEmptyTranscript")));
                return;
            }
            // Render off the EDT: the HTML pass runs flexmark over every message.
            String content = renderCapturedTranscript(messages, format, title);
            SwingUtilities.invokeLater(() -> {
                if (isBlank(content)) {
                    statusController.setStatus("STATUS_ExportFailed",
                            NbBundle.getMessage(UIBundle.class, "MSG_ExportEmptyTranscript"));
                    return;
                }
                if ("html".equals(format)) {
                    HtmlConversationExporter.export(parent, content,
                            HtmlConversationExporter.defaultFileName(title), exportOutcomeListener());
                } else {
                    ConversationExporter.export(parent, content,
                            ConversationExporter.defaultFileName(title), exportOutcomeListener());
                }
            });
        });
    }

    /** Renders the captured transcript; called on the capture future's thread. */
    private static String renderCapturedTranscript(List<ProcessedMessage> messages, String format,
            String title) {
        return "html".equals(format)
                ? HtmlConversationExporter.generateHtml(messages, title)
                : ConversationExporter.generateMarkdown(messages, title);
    }

    /** Unwraps completion layers to the first message worth showing. */
    private static String rootReason(Throwable ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String msg = cause.getMessage();
        return msg != null ? msg : cause.getClass().getSimpleName();
    }

    /** Status feedback for every export outcome; clears the busy row when nothing is written. */
    private ConversationExporter.ExportListener exportOutcomeListener() {
        return new ConversationExporter.ExportListener() {
            @Override
            public void exported(File file) {
                showExported(file);
            }

            @Override
            public void cancelled() {
                SwingUtilities.invokeLater(() ->
                        statusController.setStatus("STATUS_ExportCancelled"));
            }

            @Override
            public void failed(IOException cause) {
                SwingUtilities.invokeLater(() ->
                        statusController.setStatus("STATUS_ExportFailed", cause.getMessage()));
            }
        };
    }

    /** Brief confirmation in the status row once an export file was written. */
    private void showExported(File file) {
        statusController.setStatus("STATUS_Exported", file.getName());
        statusController.scheduleReset(EXPORT_STATUS_MS);
    }
}
