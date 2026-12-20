package github.anandb.netbeans.ui.components.session;

import static org.apache.commons.lang3.StringUtils.defaultIfBlank;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.left;

import java.awt.Component;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;

import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.NbBundle;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.platform.SessionService;

/**
 * Session rename/delete/fork flows behind the toolbar button, dropdown popup and
 * rename action: confirmation dialogs, the session-service calls, and status-line
 * outcomes. Extracted from {@code AssistantTopComponent}, which keeps thin delegates.
 */
public final class SessionActionsController {

    private final Component parent;
    private final JComboBox<SessionItem> sessionDropdown;
    private final SessionService sessionService;
    private final StatusController statusController;
    private final MessageSender messageSender;

    public SessionActionsController(Component parent, JComboBox<SessionItem> sessionDropdown,
            SessionService sessionService, StatusController statusController,
            MessageSender messageSender) {
        this.parent = parent;
        this.sessionDropdown = sessionDropdown;
        this.sessionService = sessionService;
        this.statusController = statusController;
        this.messageSender = messageSender;
    }

    public void renameCurrentSession() {
        String currentId = sessionService.get().getCurrentSessionId();
        if (currentId == null) {
            return;
        }

        SessionItem selectedItem = (SessionItem) sessionDropdown.getSelectedItem();
        if (selectedItem == null) {
            return;
        }

        String currentTitle = selectedIdToTitle(selectedItem.session());
        RenameSessionDialog.Result result = RenameSessionDialog.prompt(parent, currentTitle);
        if (result.choice() == RenameSessionDialog.Choice.SUGGEST) {
            messageSender.sendTitleCommand();
        } else if (result.choice() == RenameSessionDialog.Choice.RENAME
                && isNotBlank(result.title())) {
            sessionService.get().renameSession(currentId, result.title().trim());
        }
    }

    /**
     * Deletes a session on the agent and drops it from the dropdown. Deleting is permanent
     * (unlike archiving), so it is confirmed first; the status line reports a refusal or a
     * failed call instead of removing the row optimistically.
     */
    public void deleteSession(String sessionId) {
        if (isBlank(sessionId)) {
            return;
        }
        SessionControl sc = sessionService.get();
        if (!sc.canDeleteSession()) {
            statusController.setStatus("STATUS_DeleteSessionUnsupported");
            return;
        }
        String title = sc.getCustomTitle(sessionId, sessionId);
        NotifyDescriptor confirm = new NotifyDescriptor.Confirmation(
                NbBundle.getMessage(UIBundle.class, "MSG_ConfirmDeleteSession", title),
                NbBundle.getMessage(UIBundle.class, "LBL_DeleteSession"),
                NotifyDescriptor.OK_CANCEL_OPTION, NotifyDescriptor.WARNING_MESSAGE);
        if (DialogDisplayer.getDefault().notify(confirm) != NotifyDescriptor.OK_OPTION) {
            return;
        }
        sessionService.get().deleteSession(sessionId).thenAccept(deleted ->
                SwingUtilities.invokeLater(() ->
                        statusController.setStatus(deleted ? "STATUS_SessionDeleted" : "STATUS_DeleteSessionFailed")));
    }

    /**
     * Forks a session on the agent and switches to the new branch. Forking is
     * non-destructive (the original stays), so no confirmation is needed; a
     * refused or failed call is reported instead of switching.
     */
    public void forkSession(String sessionId) {
        if (isBlank(sessionId)) {
            return;
        }
        SessionControl sc = sessionService.get();
        if (!sc.canForkSession()) {
            statusController.setStatus("STATUS_ForkSessionUnsupported");
            return;
        }
        String projectDir = sc.getSessionDirectory(sessionId);
        sc.forkSession(sessionId).thenAccept(forkedId ->
                SwingUtilities.invokeLater(() -> {
                    if (forkedId == null) {
                        statusController.setStatus("STATUS_ForkSessionFailed");
                        return;
                    }
                    statusController.setStatus("STATUS_SessionForked");
                    Session target = Session.builder()
                            .id(forkedId).title(forkedId).cwd(projectDir).build();
                    sessionService.get().loadSession(target);
                }));
    }

    private String selectedIdToTitle(Session session) {
        String title = defaultIfBlank(session.title(), NbBundle.getMessage(UIBundle.class, "LBL_ChatDefault", left(session.id(), 8)));
        return sessionService.get().getCustomTitle(session.id(), title);
    }
}
