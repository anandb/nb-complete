package github.anandb.netbeans.ui.components.assistant;

import github.anandb.netbeans.ui.components.chat.ScrollController;

import org.apache.commons.lang3.exception.ExceptionUtils;
import java.awt.Component;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.netbeans.api.project.Project;
import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SlashCommandCallback;
import github.anandb.netbeans.contract.ToolExecutor;
import org.openide.util.RequestProcessor;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.support.TimingConstants;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.components.session.StatusController;
import github.anandb.netbeans.ui.components.session.ConfigPanelController;
import github.anandb.netbeans.ui.components.session.SessionLifecycleHandler;
import github.anandb.netbeans.ui.components.session.SessionArchive;
import github.anandb.netbeans.ui.platform.ProjectContext;
import github.anandb.netbeans.ui.platform.ProcessService;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Manages the component lifecycle: open, activate, deactivate, close, and remove notify.
 * Owns the page key event dispatcher and handles server startup, session refresh,
 * permissions, status listeners, slash command callback, and ESC key handler.
 */
// DSL-CONTROLLER: not a view — focus/window/visibility bridge + project picker
// popup state. Stays imperative; the DSL declares the AssistantTopComponent
// shell it drives. The restart-needed flag + tooltip update logic stays here.
public class ComponentLifecycleHandler {

    private final SessionService sessionService;
    private final ProcessService processService;
    private final ProjectContext projectContext;

    private static final Logger LOG = Logger.from(ComponentLifecycleHandler.class);

    /** Startup/prompt work that must not block the EDT. */
    private static final RequestProcessor LIFECYCLE_RP = new RequestProcessor("ACP-Lifecycle", 1);

    private final ChatThreadPanel chatPanel;
    private final StatusController statusController;
    private final SessionLifecycleHandler sessionLifecycleHandler;
    private final ConfigPanelController configPanelController;
    private final PlaceholderTextArea inputArea;
    private final JComboBox<SessionItem> sessionDropdown;
    private final JButton restartServerBtn;
    private final AssistantTopComponent topComponent;
    private final KeyEventDispatcher pageKeyDispatcher;

    /** True while another component (e.g. the slash-command popup) owns Page Up/Down. */
    private volatile BooleanSupplier pageKeyBlocker = () -> false;
    private KeyAdapter escKeyListener;

    /** Restores composer focus when a dismissed window kept keystroke delivery (X11). */
    private final PropertyChangeListener focusOwnerListener = this::onFocusOwnerChanged;

    private Set<String> closedProjectDirs = Set.of();

    public ComponentLifecycleHandler(
            ChatThreadPanel chatPanel,
            StatusController statusController,
            SessionLifecycleHandler sessionLifecycleHandler,
            ConfigPanelController configPanelController,
            PlaceholderTextArea inputArea,
            JComboBox<SessionItem> sessionDropdown,
            JButton restartServerBtn,
            AssistantTopComponent topComponent) {
        this.chatPanel = chatPanel;
        this.statusController = statusController;
        this.sessionLifecycleHandler = sessionLifecycleHandler;
        this.configPanelController = configPanelController;
        this.inputArea = inputArea;
        this.sessionDropdown = sessionDropdown;
        this.restartServerBtn = restartServerBtn;
        this.topComponent = topComponent;

        var bridge = PlatformBridge.get();
        if (bridge == null) {
            LOG.severe("PlatformBridge not found in Lookup — UI services unavailable");
        }
        this.sessionService = bridge != null ? bridge.sessionService() : null;
        this.processService = bridge != null ? bridge.processService() : null;
        this.projectContext = bridge != null ? bridge.projectContext() : null;

        this.pageKeyDispatcher = createPageKeyDispatcher();
    }

    /** Leaves Page Up/Down to the focused component while {@code blocker} returns true. */
    public void setPageKeyBlocker(BooleanSupplier blocker) {
        this.pageKeyBlocker = blocker != null ? blocker : () -> false;
    }

    // -- Lifecycle callbacks --

    public void componentOpened() {
        if (sessionService == null || processService == null || projectContext == null) {
            LOG.severe("PlatformBridge unavailable, skipping componentOpened");
            return;
        }
        // Reset turn-ended flag from any prior RPC completion that fired while panel was closed.
        // Without this, new SSE updates after reopen would be suppressed.
        sessionLifecycleHandler.onNewMessageSent();
        sessionService.get().addSessionListener(sessionLifecycleHandler);

        // Defer session refresh and server start so the component opens immediately.
        // During plugin installation the @OnStart handler opens this component while
        // the module installer wizard is still active; deferring prevents the installation
        // dialog from being blocked by server/session initialization.
        // A preference read plus one File.exists() in the normal case; the WSL probe
        // only runs when a configured binary has gone missing, so this is EDT-cheap.
        boolean available = BinaryResolver.isAvailable();
        SwingUtilities.invokeLater(() -> {
            Set<String> currentDirs = new HashSet<>();
            for (var p : projectContext.getAllOpenProjects()) {
                if (p != null) {
                    currentDirs.add(ProjectPaths.nativePath(p));
                }
            }
            // Refresh is handled by deferStartupSessionLoad() after the grace period.
            closedProjectDirs = Set.of();

            // Proactive binary check: PATH discovery never auto-selects a
            // binary. When none is explicitly configured, detect every catalog
            // harness on a background thread and show the harness chooser —
            // always, even when exactly one was found.
            if (!available) {
                LIFECYCLE_RP.post(() -> {
                    List<BinaryResolver.FoundBinary> found = BinaryResolver.findAllKnownOnPath();
                    topComponent.harnessChooser().show(found);
                });
                return;
            }

            beginStartupAfterBinaryCheck();
        });

        // Update status label when MCP server is starting/ready
        ToolExecutor mcp = processService.get().getToolExecutor();
        if (!mcp.isDisabled() && !mcp.waitForReady().isDone()) {
            SwingUtilities.invokeLater(() -> statusController.setStatus("STATUS_McpInitializing"));
            mcp.waitForReady().thenRun(() ->
                SwingUtilities.invokeLater(() -> statusController.setStatus("STATUS_Ready"))
            );
        }

        processService.get().setPermissionHandler(topComponent);
        processService.get().setStatusListener(msg -> {
            SwingUtilities.invokeLater(() -> {
                statusController.setStatusText(msg);
                statusController.scheduleReset();
            });
        });
        processService.get().getSlashCommandInterceptor().setCallback(new SlashCommandCallback() {
            {
                Runnable returnFocus = () -> inputArea.requestFocusInWindow();
                configPanelController.setOnModelSelectedCallback(returnFocus);
                configPanelController.setOnModeSelectedCallback(returnFocus);
                configPanelController.setOnThinkingSelectedCallback(returnFocus);
            }

            @Override
            public void expandOptionsPanel() {
                if (sessionLifecycleHandler.isOptionsPanelCollapsed()) {
                    topComponent.setOptionsPanelVisible(true);
                }
            }

            private void preparePopupAndAutoClose(Runnable popupAction) {
                boolean wasCollapsed = sessionLifecycleHandler.isOptionsPanelCollapsed();
                if (wasCollapsed) {
                    configPanelController.setAutoHideOnClose(true, () -> {
                        topComponent.setOptionsPanelVisible(false);
                    });
                    topComponent.setOptionsPanelVisible(true);
                }
                popupAction.run();
            }

            @Override
            public void popupModelCombo() {
                preparePopupAndAutoClose(() -> configPanelController.popupCombo(configPanelController.getModelCombo()));
            }

            @Override
            public void popupAgentCombo() {
                preparePopupAndAutoClose(() -> configPanelController.popupCombo(configPanelController.getModeCombo()));
            }

            @Override
            public void popupThinkingCombo() {
                preparePopupAndAutoClose(() -> configPanelController.popupCombo(configPanelController.getThinkingCombo()));
            }

            @Override
            public void popupSessionCombo() {
                SwingUtilities.invokeLater(() -> {
                    sessionDropdown.requestFocusInWindow();
                    SwingUtilities.invokeLater(() -> sessionDropdown.setPopupVisible(true));
                });
            }

            @Override
            public void popupNewSession() {
                SwingUtilities.invokeLater(() -> topComponent.startNewSession(inputArea));
            }

            @Override
            public void popupArchiveSession() {
                var sc = PlatformBridge.sessionControl();
                if (sc != null) {
                    SessionArchive.toggle(sc, sc.getCurrentSessionId());
                }
            }

            @Override
            public void displayToolMessage(String title, String text) {
                SwingUtilities.invokeLater(() -> {
                    chatPanel.addMessage(new ProcessedMessage(
                        MessageType.tool_call_update,
                        text, null, null, title, text, false, "completed", false, null));
                });
            }

            @Override
            public void onAsyncSendStarted() {
                SwingUtilities.invokeLater(() -> {
                    statusController.setStatus("STATUS_Sending");
                    statusController.startThinking();
                    // An async slash prompt is not a tracked turn: showing Stop for it
                    // would give the user a button that cancels nothing.
                    statusController.updateButtonState(stopRequested());
                });
            }

            @Override
            public void onAsyncSendCompleted() {
                SwingUtilities.invokeLater(() -> {
                    // This prompt never owned the turn: a completion must not end the
                    // user's running prompt (e.g. /title issued mid-turn).
                    boolean stopped = stopRequested();
                    statusController.updateButtonState(stopped);
                    if (!stopped) {
                        statusController.stopThinking();
                        statusController.setStatus("STATUS_Ready");
                    }
                });
            }
        });

        // ESC key handler to close options panel and return focus to input
        if (escKeyListener == null) {
            escKeyListener = new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                        e.consume();
                        if (!sessionLifecycleHandler.isOptionsPanelCollapsed()) {
                            topComponent.setOptionsPanelVisible(false);
                        }
                        inputArea.requestFocusInWindow();
                    }
                }
            };
            configPanelController.addKeyListenerToInputs(escKeyListener);
            configPanelController.getComponent().addKeyListener(escKeyListener);
        }
        SwingUtilities.invokeLater(() -> {
            if (inputArea != null) {
                inputArea.requestFocusInWindow();
            }
            deferStartupSessionLoad();
        });
    }

    /** True when the service would honor a Stop for the current session's running turn. */
    private boolean stopRequested() {
        SessionControl control = sessionService != null ? sessionService.get() : null;
        return control != null && control.canStopMessage();
    }

    /**
     * Loads (or refreshes) the initial session after a short grace period so the
     * IDE and any running installer wizard settle first. The load itself is async
     * and non-blocking; the delay only defers when the first session/load is issued.
     */
    private void deferStartupSessionLoad() {
        Timer startupLoadTimer = new Timer(TimingConstants.SESSION_LOAD_STARTUP_GRACE_MS, e -> {
            // Always call session/list first to sync the dropdown with the server,
            // then load the most recent session. This avoids stale cached sessions
            // when the server list has changed. Hermes does not push a sessions
            // list, so this explicit pull is the only way the dropdown populates.
            sessionService.get().refreshSessions();
            // Defensive retry: the first pull can race ahead of project open /
            // listener registration and come back empty. Re-pull once if no
            // session ended up loaded, so a transiently empty dropdown recovers.
            Timer retryTimer = new Timer(TimingConstants.SESSION_LOAD_STARTUP_GRACE_MS, ev -> {
                if (sessionService.get().getCurrentSessionId() == null) {
                    sessionService.get().refreshSessions();
                }
            });
            retryTimer.setRepeats(false);
            retryTimer.start();
        });
        // Swing Timer repeats by default; make it one-shot so the startup load
        // fires exactly once instead of reloading the conversation every 5s.
        startupLoadTimer.setRepeats(false);
        startupLoadTimer.start();
    }

    public void componentActivated() {
        SwingUtilities.invokeLater(() -> {
            if (inputArea != null) {
                inputArea.requestFocusInWindow();
            }
        });
    }

    public void componentDeactivated() {
        statusController.stopAllTimers();
    }

    public void componentClosed() {
        // UNREACHABLE (by design): AssistantTopComponent.componentClosed() is a no-op.
        // The assistant lives for the entire IDE session and must not tear down the
        // server connection, session state, or registered handlers on tab close.
        // If this method is ever wired in, the crash handler removal below (line 285)
        // will break the crash→reconnect→resume flow after close/reopen.
        if (sessionService == null || processService == null || projectContext == null) {
            LOG.severe("PlatformBridge unavailable, skipping componentClosed");
            return;
        }
        // Cancel any active message before detaching the listener, so the server
        // stops processing and doesn't flood stale SSE content on reopen.
        // Force cancellation affects only the prompt; the loaded session remains ready for reopen.
        sessionService.get().forceCancelCurrentMessage();

        if (pageKeyDispatcher != null) {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(pageKeyDispatcher);
        }
        statusController.stopAllTimers();
        if (chatPanel != null) {
            chatPanel.clearMessages();
        }
        closedProjectDirs = new HashSet<>();
        for (var p : projectContext.getAllOpenProjects()) {
            if (p != null) {
                closedProjectDirs.add(ProjectPaths.nativePath(p));
            }
        }
        sessionService.get().removeSessionListener(sessionLifecycleHandler);

        // Clear handler references to prevent memory leak (ProcessManager holds these)
        processService.get().setPermissionHandler(null);
        processService.get().setStatusListener(null);
        processService.get().setCrashHandler(null);
        // Note: readyHandler is intentionally NOT cleared — SessionManager sets it
        // to reload sessions after reconnect and its lambda captures only singleton references.
        processService.get().getSlashCommandInterceptor().setCallback(null);

        if (escKeyListener != null) {
            configPanelController.removeKeyListenerFromInputs(escKeyListener);
            configPanelController.getComponent().removeKeyListener(escKeyListener);
            escKeyListener = null;
        }
    }

    public void registerKeyEventDispatchers() {
        KeyboardFocusManager kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        kfm.addKeyEventDispatcher(pageKeyDispatcher);
        kfm.addPropertyChangeListener("focusOwner", focusOwnerListener);
    }

    /**
     * Gives the composer its focus back when it was lost to a window that is gone. On X11 a
     * dismissed dialog can keep keystroke delivery, leaving an enabled, editable composer with
     * no caret that ignores typing; the next click does not always repair it either.
     */
    private void onFocusOwnerChanged(PropertyChangeEvent evt) {
        Component owner = evt.getNewValue() instanceof Component c ? c : null;
        Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        if (!shouldRecoverFocus(owner, topComponent.isShowing(), inputArea, active)) {
            return;
        }
        // The property change fires mid-reassignment; re-check once focus has settled.
        SwingUtilities.invokeLater(() -> {
            Component now = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if (now == null || !now.isShowing()) {
                inputArea.requestFocusInWindow();
            }
        });
    }

    /**
     * True when focus was lost and should return to the composer: the owner is gone, the
     * assistant is on screen, and the active window is the assistant's own. Never steals focus
     * from another window or application.
     */
    static boolean shouldRecoverFocus(Component owner, boolean assistantShowing,
            Component inputArea, Component activeWindow) {
        if (owner != null && owner.isShowing()) {
            return false;
        }
        if (!assistantShowing || inputArea == null || activeWindow == null) {
            return false;
        }
        return SwingUtilities.isDescendingFrom(inputArea, activeWindow);
    }

    public void removeNotify() {
        KeyboardFocusManager kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        if (pageKeyDispatcher != null) {
            kfm.removeKeyEventDispatcher(pageKeyDispatcher);
        }
        kfm.removePropertyChangeListener("focusOwner", focusOwnerListener);
        statusController.stopAllTimers();
    }

    // -- Public helpers --

    /** Shows a popup listing all open projects to pick which one to create a session for. */
    // -- Server restart --

    /** Shows a confirmation dialog (or skips it when no process is running)
     *  and restarts the server. {@code onRestarted} is called when the restart
     *  actually begins, so callers can disable buttons / update UI. */
    public void promptRestartServer(Runnable onRestarted) {
        // When no server process is running (binary-not-found install flow),
        // re-check whether the binary is now available. If it is, restart; if
        // not, stay on the current screen so the user can try again.
        if (topComponent.harnessChooser().isBinaryNotFound()) {
            if (BinaryResolver.isAvailable()) {
                if (onRestarted != null) onRestarted.run();
                restartServer();
            }
            return;
        }
        NotifyDescriptor.Confirmation confirm = new NotifyDescriptor.Confirmation(
            UIUtils.msg("MSG_ConfirmRestart"),
            UIUtils.msg("TITLE_RestartServer"),
            NotifyDescriptor.YES_NO_OPTION,
            NotifyDescriptor.WARNING_MESSAGE
        );
        Object result = DialogDisplayer.getDefault().notify(confirm);
        if (result == NotifyDescriptor.YES_OPTION) {
            if (onRestarted != null) onRestarted.run();
            restartServer();
        }
    }

    public void restartServer() {
        if (sessionService == null || processService == null) {
            LOG.severe("PlatformBridge unavailable, cannot restart server");
            return;
        }
        String currentSessionId = sessionService.get().getCurrentSessionId();
        statusController.setStatus("STATUS_RestartingServer");
        restartServerBtn.setEnabled(false);

        doRestart(currentSessionId);
    }

    /** Performs the actual server restart and re-enables the UI on completion. */
    private void doRestart(String currentSessionId) {
        // Safety timeout: re-enable after 10 seconds regardless. Started only
        // once the restart actually begins, so it cannot fire while any prompt
        // or hint above is still awaiting confirmation.
        Timer safetyTimeout = new Timer(10_000, e -> restartServerBtn.setEnabled(true));
        safetyTimeout.setRepeats(false);
        safetyTimeout.start();

        // Clear sticky permission/config-confirm state BEFORE restarting, exactly
        // like the crash path does (onSessionError -> dismissPendingPermissionUi).
        // An unanswered/missed permission request leaves isPermissionPending()
        // true, which blocks EVERY new message send in both the full and mini
        // assistant AND suspends the transport idle timeouts. Killing the server
        // does not clear that flag — only this dismissal does. Without it,
        // "restart the server" appears to do nothing and the UI stays dead
        // until the whole IDE is restarted.
        topComponent.dismissPendingPermissionUi();

        statusController.setStartupInProgress(true);
        try {
            processService.get().restartServer();
        } catch (RuntimeException e) {
            LOG.severe("Failed to restart server", e);
            safetyTimeout.stop();
            statusController.failStartup();
            restartServerBtn.setEnabled(true);
            statusController.setStatus("STATUS_RestartFailed", ExceptionUtils.getMessage(e));
            return;
        }
        // Arm the manual-reconnect prompt only after the restart has begun,
        // so it cannot fire while any prompt is still open.
        sessionService.get().scheduleManualReconnectPrompt();

        CompletableFuture<Void> ready = processService.get().whenReady();
        if (ready == null) {
            safetyTimeout.stop();
            statusController.failStartup();
            restartServerBtn.setEnabled(true);
            return;
        }
        ready.thenAccept(v -> {
            SwingUtilities.invokeLater(() -> {
                if (!isCurrentReady(ready)) {
                    return;
                }
                safetyTimeout.stop();
                statusController.setStartupInProgress(false);
                // After server ready, wait 5 more seconds before re-enabling
                Timer cooldown = new Timer(5_000, e -> restartServerBtn.setEnabled(true));
                cooldown.setRepeats(false);
                cooldown.start();
                statusController.setStatus("STATUS_ServerRestarted");
                // Clear binary-not-found state on successful restart
                topComponent.harnessChooser().setBinaryNotFoundState(false);
                if (currentSessionId != null) {
                    sessionService.get().loadSession(currentSessionId);
                } else {
                    sessionService.get().refreshSessions();
                }
            });
        }).exceptionally(ex -> {
            SwingUtilities.invokeLater(() -> {
                if (!isCurrentReady(ready)) {
                    return;
                }
                safetyTimeout.stop();
                statusController.failStartup();
                restartServerBtn.setEnabled(true);
                Throwable cause = ex;
                while (cause.getCause() != null) {
                    cause = cause.getCause();
                }
                if (cause instanceof IllegalStateException && ExceptionUtils.getMessage(cause) != null
                        && ExceptionUtils.getMessage(cause).contains("not found")) {
                    topComponent.harnessChooser().setBinaryNotFoundState(true);
                } else {
                    String msg = ExceptionUtils.getMessage(ex) != null ? ExceptionUtils.getMessage(ex) : ex.getClass().getSimpleName();
                    statusController.setStatus("STATUS_RestartFailed", msg);
                    chatPanel.stopStreaming();
                    chatPanel.addMessage(ProcessedMessage.createError(
                        MessageType.error_response, UIUtils.msg("STATUS_RestartFailed", msg), null, null
                    ));
                }
            });
            return null;
        });
    }

    /** The startup path after the binary check passes: start the server. */
    private void beginStartupAfterBinaryCheck() {
        // Show the startup indicator while the harness process spawns and waits
        // for its initialize handshake (the configured warmup delay). Always set
        // it: a retry after a completed future must still show the spinner, and
        // ensureStarted() replaces that future before we capture it below.
        statusController.setStartupInProgress(true);
        LIFECYCLE_RP.post(() -> {
            CompletableFuture<Void> ready;
            try {
                processService.get().ensureStarted();
                ready = processService.get().whenReady();
            } catch (RuntimeException e) {
                LOG.severe("Failed to start server", e);
                SwingUtilities.invokeLater(statusController::failStartup);
                return;
            }
            if (ready == null) {
                SwingUtilities.invokeLater(statusController::failStartup);
                return;
            }
            ready.whenComplete((v, ex) -> {
                Throwable cause = ex;
                while (cause != null && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                Throwable rootCause = cause;
                SwingUtilities.invokeLater(() -> {
                    if (ex == null) {
                        statusController.setStartupInProgress(false);
                    } else {
                        statusController.failStartup();
                    }
                    if (rootCause instanceof IllegalStateException
                            && ExceptionUtils.getMessage(rootCause) != null
                            && ExceptionUtils.getMessage(rootCause).contains("not found")) {
                        topComponent.harnessChooser().setBinaryNotFoundState(true);
                    }
                });
            });
        });
    }

    /** True when {@code ready} is still the live readiness future (not superseded by a restart). */
    private boolean isCurrentReady(CompletableFuture<Void> ready) {
        var proc = processService.get();
        return proc != null && proc.whenReady() == ready;
    }

    public void showProjectPickerPopup(JComponent parent) {
        if (projectContext == null) return;
        Project[] projects = projectContext.getAllOpenProjects();
        if (projects == null || projects.length <= 1) {
            return;
        }
        JPopupMenu popup = new JPopupMenu();
        for (Project project : projects) {
            String projectDir = ProjectPaths.nativePath(project);
            JMenuItem item = UIUtils.createMenuItemWithText(project.getProjectDirectory().getName(),
                    ev -> sessionService.get().createNewSession(projectDir));
            popup.add(item);
        }
        popup.show(parent, 0, parent.getHeight());
    }

    // -- Internals --

    private KeyEventDispatcher createPageKeyDispatcher() {
        return e -> {
            if (ScrollController.isPinNavigationKey(e)) {
                Component src = e.getComponent();
                if (src != null && SwingUtilities.isDescendingFrom(src, topComponent)
                        && !SwingUtilities.isDescendingFrom(src, chatPanel)) {
                    chatPanel.navigatePinnedMessage(e.getKeyCode() == KeyEvent.VK_PERIOD);
                    return true;
                }
                return false;
            }
            if (!ScrollController.isPageNavigationKey(e)) {
                return false;
            }
            int keyCode = e.getKeyCode();
            Component src = e.getComponent();
            if (src != null && SwingUtilities.isDescendingFrom(src, topComponent)
                    && !SwingUtilities.isDescendingFrom(src, chatPanel)) {
                if (keyCode == KeyEvent.VK_PAGE_UP
                        || keyCode == KeyEvent.VK_PAGE_DOWN) {
                    if (pageKeyBlocker.getAsBoolean()) {
                        return false;
                    }
                    Component c = src;
                    while (c != null) {
                        if (c instanceof JComboBox) {
                            return false;
                        }
                        c = c.getParent();
                    }
                }
                switch (keyCode) {
                    case KeyEvent.VK_PAGE_UP -> chatPanel.scrollByBlock(true);
                    case KeyEvent.VK_PAGE_DOWN -> chatPanel.scrollByBlock(false);
                    case KeyEvent.VK_HOME -> chatPanel.scrollToTop();
                    case KeyEvent.VK_END -> chatPanel.scrollToBottom(true);
                    default -> {
                    }
                }
                return true;
            }
            return false;
        };
    }
}
