package github.anandb.netbeans.ui.components.assistant;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.SwingUtilities;

import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.ui.platform.PrefStore;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.session.StatusController;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.ProjectContext;
import github.anandb.netbeans.ui.platform.SessionService;

/**
 * Owns the harness-chooser (binary-not-found) state: entering freezes the thread behind the
 * onboarding bubble and disables the session toolbar; exiting restores both. Extracted from
 * {@link AssistantTopComponent}, which keeps thin delegates for its existing callers.
 */
final class HarnessChooserController {

    private static final Logger LOG = Logger.from(HarnessChooserController.class);

    /** Harness-choice persistence and the follow-up PATH probe; keeps the common pool free. */
    private static final RequestProcessor IO_RP = new RequestProcessor("ACP-HarnessChooserIO", 2);

    private volatile boolean binaryNotFound = false;

    private final ChatThreadPanel chatPanel;
    private final StatusController statusController;
    private final SessionService sessionService;
    private final ProjectContext projectContext;
    private final JComboBox<SessionItem> sessionDropdown;
    private final JButton hideBtn;
    private final JButton newSessionBtn;
    private final JButton renameSessionBtn;
    private final JButton toggleBlocksBtn;
    private final JButton keepBtn;
    private final JButton filterBtn;
    private final JButton refreshBtn;
    private final JButton exportBtn;
    private final JButton tokenUsageBtn;
    private final JButton helpBtn;
    private final Runnable updateNewSessionBtnState;
    private final Runnable updateTokenStatsButton;

    HarnessChooserController(ChatThreadPanel chatPanel, StatusController statusController,
            SessionService sessionService, ProjectContext projectContext,
            JComboBox<SessionItem> sessionDropdown, JButton hideBtn, JButton newSessionBtn,
            JButton renameSessionBtn, JButton toggleBlocksBtn, JButton keepBtn, JButton filterBtn,
            JButton refreshBtn, JButton exportBtn, JButton tokenUsageBtn, JButton helpBtn,
            Runnable updateNewSessionBtnState, Runnable updateTokenStatsButton) {
        this.chatPanel = chatPanel;
        this.statusController = statusController;
        this.sessionService = sessionService;
        this.projectContext = projectContext;
        this.sessionDropdown = sessionDropdown;
        this.hideBtn = hideBtn;
        this.newSessionBtn = newSessionBtn;
        this.renameSessionBtn = renameSessionBtn;
        this.toggleBlocksBtn = toggleBlocksBtn;
        this.keepBtn = keepBtn;
        this.filterBtn = filterBtn;
        this.refreshBtn = refreshBtn;
        this.exportBtn = exportBtn;
        this.tokenUsageBtn = tokenUsageBtn;
        this.helpBtn = helpBtn;
        this.updateNewSessionBtnState = updateNewSessionBtnState;
        this.updateTokenStatsButton = updateTokenStatsButton;
    }

    boolean isBinaryNotFound() {
        return binaryNotFound;
    }

    /** Enters the install-only view (empty list) or exits it with {@code false}. */
    void setBinaryNotFoundState(boolean notFound) {
        show(notFound ? List.of() : null);
    }

    /** Dismisses the manual harness-chooser (Close button) and puts the chat thread back. */
    void dismiss() {
        show(null);
        if (sessionService.get().getCurrentSessionId() != null) {
            statusController.setStatus("STATUS_Ready");
        } else {
            statusController.setStatus(projectContext.getAllOpenProjects().length == 0
                    ? "STATUS_OpenProject" : "STATUS_NewChat");
        }
    }

    /**
     * Enters or exits the harness-chooser (binary-not-found) state. When entered with a
     * non-null list, the onboarding bubble lists each catalog harness with its detection
     * status; an empty list means nothing was found (install-only view). When exited (null),
     * buttons are restored to their normal session-aware state.
     */
    void show(List<BinaryResolver.FoundBinary> foundBinaries) {
        boolean notFound = foundBinaries != null;
        boolean wasNotFound = binaryNotFound;
        // Publish the volatile flag synchronously so any concurrently queued
        // EDT task (e.g. updateNewSessionBtnState) sees the new value instead
        // of a stale "binary available" state.
        binaryNotFound = notFound;
        // Pre-compute availability OFF the EDT to avoid preference reads and
        // file existence checks blocking the UI thread during install.
        boolean available = BinaryResolver.isAvailable();
        SwingUtilities.invokeLater(() -> {
            if (notFound) {
                // Disable all session toolbar buttons — only restart stays enabled
                sessionDropdown.setEnabled(false);
                hideBtn.setEnabled(false);
                newSessionBtn.setEnabled(false);
                renameSessionBtn.setEnabled(false);
                toggleBlocksBtn.setEnabled(false);
                keepBtn.setEnabled(false);
                filterBtn.setEnabled(false);
                refreshBtn.setEnabled(false);
                exportBtn.setEnabled(false);
                // No harness configured — token stats cannot be available.
                tokenUsageBtn.setEnabled(false);
                // restartServerBtn stays enabled so user can retry after installing

                // Disable input area
                statusController.setInputEnabled(false);

                // Show the harness chooser / install wizard in chat panel.
                // A Close button is offered only when a harness is already
                // configured (help-menu launch) — the first-install view must
                // be non-dismissable.
                // Freeze the turn before the bubble takes the thread; the bubble
                // stashes the thread itself so Close can restore it.
                chatPanel.stopStreaming();
                Runnable dismiss = available ? this::dismiss : null;
                chatPanel.addOnboardingBubble(foundBinaries,
                    this::onHarnessSelected,
                    dismiss
                );
                statusController.setStatus(foundBinaries.isEmpty()
                        ? "STATUS_BinaryNotFound" : "STATUS_ChooseAgent");
            } else {
                // Only a chooser that was on screen has a thread to put back; a plain
                // server restart calls this with the flag already false.
                if (wasNotFound) {
                    chatPanel.restoreThreadAfterOnboarding();
                }
                // Restore normal session-aware state. Do not touch the status
                // bar — the caller (e.g. restartServer success) manages it.
                boolean hasSession = sessionService.get().getCurrentSessionId() != null;
                sessionDropdown.setEnabled(hasSession);
                hideBtn.setEnabled(hasSession);
                updateNewSessionBtnState.run();
                renameSessionBtn.setEnabled(hasSession);
                toggleBlocksBtn.setEnabled(hasSession);
                keepBtn.setEnabled(hasSession);
                filterBtn.setEnabled(hasSession);
                refreshBtn.setEnabled(hasSession);
                exportBtn.setEnabled(hasSession);
                helpBtn.setEnabled(true);
                // Restore the unconditional token-stats button.
                updateTokenStatsButton.run();

                // updateButtonState derives the Go button from sessionActive;
                // setInputEnabled no longer touches buttons.
                statusController.updateButtonState(false);
                statusController.setInputEnabled(true);
            }
        });
    }

    /**
     * Persists the user's harness choice (executable path + harness-specific launch
     * arguments) on a background thread, then shows the restart hint on the status line.
     * Called from the onboarding bubble's "Use" button.
     *
     * <p>The server is deliberately NOT restarted here: a harness switch takes effect when
     * the IDE starts, and the user may still have to sign in to the new harness's CLI.
     * Restarting the server now would launch the new harness immediately, into an
     * unauthenticated session.
     */
    private void onHarnessSelected(String harnessId, String path) {
        Harness harness = HarnessCatalog.byId(harnessId);
        if (harness == null) {
            LOG.severe("Unknown harness id in onboarding selection: {0}", harnessId);
            return;
        }
        if (harness.requiresModelInSettings()) {
            // Gemini's model is a default baked into its launch args in
            // settings; Muse has no model choice at all and must be given
            // one via `muse acp --model`.
            String key = HarnessCatalog.GEMINI.id().equals(harnessId)
                    ? "MSG_GeminiDefaultModel" : "MSG_ModelRequiredInSettings";
            DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(
                    NbBundle.getMessage(UIBundle.class, key,
                            harness.displayName()),
                    NotifyDescriptor.INFORMATION_MESSAGE));
        }
        PrefStore prefs = PlatformBridge.prefStoreSafe();
        CompletableFuture.runAsync(() -> {
            prefs.put("acpExecutablePath", path);
            prefs.put(PreferenceKeys.PROCESS_ARGUMENTS, harness.launchArgs());
            prefs.put(PreferenceKeys.ACP_HARNESS_ID, harnessId);
            prefs.put(PreferenceKeys.ACP_HARNESS_DISPLAY_NAME, harness.displayName());
            LOG.info("Harness selected during onboarding: {0} at {1}", harnessId, path);
            // Fresh detection so the rebuilt chooser shows the new harness as
            // Active; show() computes availability here (off the EDT) and
            // marshals its own UI update. Then show the restart hint that
            // applies the choice.
            List<BinaryResolver.FoundBinary> found = BinaryResolver.findAllKnownOnPath();
            show(found);
            SwingUtilities.invokeLater(
                    () -> statusController.setStatus("STATUS_RestartIdeToApply", harness.displayName()));
        }, IO_RP);
    }
}
