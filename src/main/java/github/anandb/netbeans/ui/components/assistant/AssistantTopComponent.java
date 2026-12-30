package github.anandb.netbeans.ui.components.assistant;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.KeyboardFocusManager;
import javax.swing.Action;

import java.io.File;
import java.io.IOException;
import github.anandb.netbeans.model.AttachedFile;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

import org.netbeans.api.settings.ConvertAsProperties;
import org.openide.awt.ActionID;
import org.openide.util.RequestProcessor;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;
import org.openide.windows.Mode;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.contract.PermissionHandler;
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ProjectPaths;

import java.awt.Frame;
import java.awt.Window;
import java.awt.Rectangle;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import org.netbeans.api.project.Project;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.plan.PlanPanel;
import github.anandb.netbeans.ui.components.composer.AttachmentUiHandler;
import github.anandb.netbeans.ui.components.composer.MessageHistory;
import github.anandb.netbeans.ui.components.composer.AutocompleteManager;
import github.anandb.netbeans.ui.components.composer.InputHandler;
import github.anandb.netbeans.ui.components.composer.AttachmentManager;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.components.session.StatusController;
import github.anandb.netbeans.ui.components.session.ConfigPanelController;
import github.anandb.netbeans.ui.components.session.SessionDropdownHandler;
import github.anandb.netbeans.ui.components.session.SessionLifecycleHandler;
import github.anandb.netbeans.ui.components.session.MessageQueueManager;
import github.anandb.netbeans.ui.components.session.MessageSender;
import github.anandb.netbeans.ui.components.session.SessionActionsController;
import github.anandb.netbeans.ui.components.permission.PermissionDialogManager;
import github.anandb.netbeans.ui.components.permission.PermissionNotifier;
import github.anandb.netbeans.ui.components.permission.PermissionRequestPanel;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.platform.ProjectContext;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.components.tokenusage.TokenUsageDialog;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PrefStore;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.Harness;

@ConvertAsProperties(
    dtd = "-//github.anandb.netbeans.ui//Assistant//EN",
    autostore = false
)
@TopComponent.Description(
    preferredID = "AssistantTopComponent",
    iconBase = "github/anandb/netbeans/ui/icons/logo_window.svg",
    persistenceType = TopComponent.PERSISTENCE_ALWAYS
)
@TopComponent.Registration(mode = "properties", openAtStartup = true, position = 1001)
@ActionID(category = "Window", id = "github.anandb.netbeans.ui.AssistantTopComponent")
@TopComponent.OpenActionRegistration(
    displayName = "#CTL_AssistantAction",
    preferredID = "AssistantTopComponent"
)
// DSL-LEAF: not a controller — TopComponent is the root view shell. The DSL
// migration ports the BorderLayout.add(...) + JSplitPane assembly to a
// declarative tree; the lifecycle handlers (componentOpened/componentClosed)
// stay imperative and are wired via PlatformBridge.
public final class AssistantTopComponent extends TopComponent implements PermissionHandler {

    private static final Logger LOG = Logger.from(AssistantTopComponent.class);

    private static final long serialVersionUID = 1L;

    /** Attachment reads and harness probes; keeps the common pool free. */
    private static final RequestProcessor IO_RP = new RequestProcessor("ACP-AssistantIO", 2);
    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();
    private final ProjectContext projectContext = PlatformBridge.projectContextSafe();
    private final ChatThreadPanel chatPanel;
    private final PlaceholderTextArea inputArea;
    private final JButton sendBtn;
    private final JButton stopBtn;
    private final JComboBox<SessionItem> sessionDropdown;
    private final JButton hideBtn;
    private final JButton newSessionBtn;
    private final JButton renameSessionBtn;
    private final JButton toggleBlocksBtn;
    private final JButton keepBtn;
    private final JButton filterBtn;
    private final JButton helpBtn;
    private final JButton toggleOptionsBtn;
    private final JButton restartServerBtn;
    private final JButton tokenUsageBtn;
    private final JButton refreshBtn;
    private final JButton exportBtn;
    private final MessageQueueManager queueManager;
    private final JLabel statusLabel;
    private final JLabel versionLabel;
    private final CwdLabel cwdLabel;

    private final JScrollPane inputScrollPane;
    private final JPanel header;
    private final transient MessageHistory messageHistory = new MessageHistory();
    private final transient StatusController statusController;
    private final transient AttachmentUiHandler attachmentUiHandler;
    private final transient SessionDropdownHandler sessionDropdownHandler;
    private final transient ComponentLifecycleHandler componentLifecycleHandler;
    private final transient InputHandler inputHandler;
    private final transient SessionLifecycleHandler sessionLifecycleHandler;
    private final transient HarnessChooserController harnessChooserController;
    private final transient ConversationExportController conversationExportController;
    private final transient SessionActionsController sessionActionsController;
    private final transient MessageSender messageSender;

    private final transient AttachmentManager attachmentManager = new AttachmentManager();
    private final transient ConfigPanelController configPanelController;
    private final transient AutocompleteManager autocompleteManager;

    private final transient PermissionNotifier permissionNotifier;
    private final transient PermissionDialogManager permissionDialogManager;
    private final transient PermissionRequestPanel permissionPanel;
    private final transient JSplitPane mainSplitPane;
    private final transient ChatLayoutBuilder layoutBuilder;
    private final transient PlanPanel planPanel;

    private volatile boolean processing = false;

    /** Enables/disables all session toolbar controls. Used by session lifecycle and processing listener. */
    private Consumer<Boolean> sessionActiveCallback;

    /** One-shot timer that fires the combined queued-message send 400ms after
     *  turn end. Kept in a field so removeNotify() can cancel a pending send
     *  instead of leaking a timer that holds the panel. */
    private transient Timer turnEndFlushTimer;

    public AssistantTopComponent() {
        setName(UIUtils.msg("CTL_AssistantTopComponent"));

        setLayout(new BorderLayout());
        chatPanel = new ChatThreadPanel();

        configPanelController = new ConfigPanelController(this::updateTabName);
        layoutBuilder = new ChatLayoutBuilder(this, chatPanel, configPanelController);
        // Plan slideout: docks at the bottom of the thread window (SOUTH of the
        // wrap below), borrowing height from the message thread, never from the
        // textbox underneath the split divider.
        planPanel = new PlanPanel();
        JPanel threadWindow = new JPanel(new BorderLayout());
        threadWindow.add(chatPanel, BorderLayout.CENTER);
        threadWindow.add(planPanel, BorderLayout.SOUTH);

        header = layoutBuilder.buildHeader();
        JPanel bottomPanel = layoutBuilder.buildBottomPanel();

        sessionDropdown = layoutBuilder.getSessionDropdown();
        hideBtn = layoutBuilder.getHideBtn();
        newSessionBtn = layoutBuilder.getNewSessionBtn();
        renameSessionBtn = layoutBuilder.getRenameSessionBtn();
        toggleBlocksBtn = layoutBuilder.getToggleBlocksBtn();
        keepBtn = layoutBuilder.getKeepBtn();
        filterBtn = layoutBuilder.getFilterBtn();
        helpBtn = layoutBuilder.getHelpBtn();
        toggleOptionsBtn = layoutBuilder.getToggleOptionsBtn();
        restartServerBtn = layoutBuilder.getRestartServerBtn();
        refreshBtn = layoutBuilder.getRefreshBtn();
        exportBtn = layoutBuilder.getExportBtn();
        statusLabel = layoutBuilder.getStatusLabel();
        versionLabel = layoutBuilder.getVersionLabel();
        cwdLabel = layoutBuilder.getCwdLabel();
        inputArea = layoutBuilder.getInputArea();
        inputScrollPane = layoutBuilder.getInputScrollPane();
        sendBtn = layoutBuilder.getSendBtn();
        stopBtn = layoutBuilder.getStopBtn();

        add(header, BorderLayout.NORTH);

        mainSplitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, threadWindow, bottomPanel);
        mainSplitPane.setResizeWeight(1.0);
        mainSplitPane.setOneTouchExpandable(false);
        mainSplitPane.setContinuousLayout(true);
        mainSplitPane.setBorder(null);
        // Divider position is not persisted across restarts.
        JButton restoreHeaderBtn = layoutBuilder.getHeaderRestoreBtn();
        JPanel mainArea = new JPanel(null) {
            @Override
            public void doLayout() {
                mainSplitPane.setBounds(0, 0, getWidth(), getHeight());
                if (restoreHeaderBtn != null) {
                    Dimension d = restoreHeaderBtn.getPreferredSize();
                    restoreHeaderBtn.setBounds(getWidth() - d.width - 4, 4, d.width, d.height);
                }
            }
        };
        mainArea.setOpaque(false);
        mainArea.add(mainSplitPane);
        mainArea.add(restoreHeaderBtn);
        mainArea.setComponentZOrder(restoreHeaderBtn, 0);
        add(mainArea, BorderLayout.CENTER);

        statusController = new StatusController(statusLabel, sendBtn, stopBtn, inputArea, toggleOptionsBtn,
                layoutBuilder.getContextUsageMeter(), layoutBuilder.getStartupSpinner());
        statusController.setProcessingListener(
                p -> {
                    this.processing = p;
                    configPanelController.setProcessing(p);
                    // updateNewSessionBtnState() gates on !processing but is
                    // otherwise only refreshed on session/project changes — a
                    // refresh firing mid-turn disables the button and nothing
                    // re-enables it at turn end without this call.
                    updateNewSessionBtnState();
                });
        attachmentUiHandler = new AttachmentUiHandler(attachmentManager, statusController, inputArea, AssistantTopComponent.this);

        sessionActiveCallback = sessionActive -> {
            statusController.setSessionActive(sessionActive);
            // No-sessions / all-archived path disables Go/Stop here; once a session
            // loads, onSessionLoaded's updateButtonState() re-enables them. Not driven
            // by isProcessing (that flag reflects an in-flight message, not session
            // presence).
            if (!sessionActive) {
                statusController.getSendBtn().setEnabled(false);
                statusController.getStopBtn().setEnabled(false);
            }
            sessionDropdown.setEnabled(sessionActive);
            hideBtn.setEnabled(sessionActive);
            renameSessionBtn.setEnabled(sessionActive);
            toggleBlocksBtn.setEnabled(sessionActive);
            keepBtn.setEnabled(sessionActive);
            filterBtn.setEnabled(sessionActive);
            attachmentUiHandler.getButton().setEnabled(sessionActive);
            refreshBtn.setEnabled(sessionActive);
            exportBtn.setEnabled(sessionActive);
            helpBtn.setEnabled(true);
            restartServerBtn.setEnabled(true);
            updateNewSessionBtnState();
        };

        // Add attachment button to the right status panel (before settings button)
        layoutBuilder.getRightStatusPanel().add(attachmentUiHandler.getButton(), 0);

        int iconSize = PluginSettings.getToolbarIconSize();

        // Message queue button — left of the attachment button, visible only when
        // messages are queued.
        // Queueing is enabled only for agents that cannot steer a running turn
        // (goose, OpenCode 2.x before 2.2.7); for the rest the button stays hidden once the
        // harness capabilities are known (see applyHarnessCapabilities).
        queueManager = new MessageQueueManager();
        layoutBuilder.getRightStatusPanel().add(queueManager.getButton(), 0);
        ProcessControl pc = PlatformBridge.processControl();

        // Add token usage button (visible only when the
        // harness supports the stats subprocess — see applyHarnessCapabilities)
        tokenUsageBtn = UIUtils.createToolbarButton("currency.svg", iconSize,
                UIUtils.msg("TT_TokenStats"), e -> {
            Window win = SwingUtilities.getWindowAncestor(AssistantTopComponent.this);
            if (win instanceof Frame frame) {
                TokenUsageDialog.show(frame);
            } else {
                TokenUsageDialog.show(null);
            }
        });
        layoutBuilder.getRightStatusPanel().add(tokenUsageBtn, 2);

        harnessChooserController = new HarnessChooserController(chatPanel, statusController,
                sessionService, projectContext,
                sessionDropdown, hideBtn, newSessionBtn, renameSessionBtn, toggleBlocksBtn, keepBtn,
                filterBtn, refreshBtn, exportBtn, tokenUsageBtn, helpBtn,
                this::updateNewSessionBtnState, this::updateTokenStatsButton);

        if (pc != null) {
            pc.setHarnessListener(caps -> SwingUtilities.invokeLater(
                    () -> applyHarnessCapabilities(caps)));
            // Handshake may have finished before this listener was registered.
            applyHarnessCapabilities(pc.getCapabilities());
        }

        sessionLifecycleHandler = new SessionLifecycleHandler(
            chatPanel, sessionDropdown, hideBtn, newSessionBtn, renameSessionBtn,
            configPanelController, inputArea, statusController, planPanel,
            this::startNewSession, this::updateTabName, cwdLabel::updatePath,
            sessionActiveCallback,
            this::setOptionsPanelVisible,
            this::dismissPendingPermissionUi
        );
        sessionDropdownHandler = new SessionDropdownHandler(
                sessionDropdown, inputArea,
                session -> sessionLifecycleHandler.switchToSession(session));
        conversationExportController = new ConversationExportController(this, chatPanel,
                sessionService, statusController, sessionLifecycleHandler::isTurnEnded);
        // Track project open/close to disable new-session button when no projects are open
        projectContext.addProjectChangeListener(this::updateNewSessionBtnState);
        updateNewSessionBtnState();

        // Register handler that opens the options panel (agent/model/level)
        // and shows a slide-in confirmation bar (like the permission UI)
        // after session/new, before the preamble.
        PreambleConfigConfirmController preambleConfigConfirm = new PreambleConfigConfirmController(
                chatPanel, configPanelController, statusController, sessionService, newSessionBtn,
                layoutBuilder.getConfigConfirmPanel(), this::setOptionsPanelVisible,
                this::updateNewSessionBtnState);
        sessionService.get().setBeforePreambleHandler(preambleConfigConfirm::onBeforePreamble);

        messageSender = new MessageSender(
            inputArea, chatPanel, attachmentManager, messageHistory,
            statusController, attachmentUiHandler::updateTooltip, inputArea::requestFocusInWindow
        );
        layoutBuilder.getContextUsageMeter().setCompactAction(messageSender::sendCompactCommand);
        messageSender.setOnNewMessageCallback(sessionLifecycleHandler::onUserPromptSent);
        messageSender.setOnMessageDoneCallback(sessionLifecycleHandler::onMessageDone);
        messageSender.setOnUserMessageSentCallback(chatPanel::recordUserMessageSent);
        messageSender.setQueueManager(queueManager);
        messageSender.setTurnEndedCheck(sessionLifecycleHandler::isTurnEnded);
        sessionActionsController = new SessionActionsController(this, sessionDropdown,
                sessionService, statusController, messageSender);

        // Turn-end callback: flush queued messages as a single combined prompt.
        // Returns true if messages were flushed (callers must NOT set Ready/Go).
        Supplier<Boolean> turnEndFlush = () -> {
            // A transcript capture owns the session: keep the queue intact; it
            // flushes at the next turn end instead of racing the capture's load.
            if (conversationExportController.exportCaptureActive()) {
                statusController.setStatus("STATUS_ExportBusy");
                return false;
            }
            String combined = queueManager.flushAll();
            if (combined != null) {
                chatPanel.clearQueuedMessageIds();
                // Briefly show Ready/Go so the user sees the turn ended,
                // then switch to Sending/Stop when the queued message fires.
                if (turnEndFlushTimer != null) {
                    turnEndFlushTimer.stop();
                }
                turnEndFlushTimer = new Timer(400, e -> {
                    messageSender.sendQueuedMessage(combined);
                });
                turnEndFlushTimer.setRepeats(false);
                turnEndFlushTimer.start();
                return true;
            }
            return false;
        };
        messageSender.setOnTurnEndedCallback(turnEndFlush);
        sessionLifecycleHandler.setOnTurnEndedCallback(turnEndFlush);

        // Wire send-now callback for the queue context menu
        queueManager.setSendNowCallback(() -> {
            // Same gate as turnEndFlush: a capture owns the session, the queue stays.
            if (conversationExportController.exportCaptureActive()) {
                statusController.setStatus("STATUS_ExportBusy");
                return;
            }
            String combined = queueManager.flushAll();
            if (combined != null) {
                chatPanel.clearQueuedMessageIds();
                messageSender.sendQueuedMessage(combined);
            }
        });

        toggleOptionsBtn.addActionListener(e -> {
            boolean collapsed = !sessionLifecycleHandler.isOptionsPanelCollapsed();
            setOptionsPanelVisible(!collapsed);
        });

        autocompleteManager = new AutocompleteManager(inputArea, messageSender::sendMessage);
        chatPanel.setScrollBlocker(autocompleteManager::isPopupVisible);

        componentLifecycleHandler = new ComponentLifecycleHandler(
            chatPanel, statusController, sessionLifecycleHandler,
            configPanelController, inputArea, sessionDropdown,
            restartServerBtn, AssistantTopComponent.this
        );
        componentLifecycleHandler.setPageKeyBlocker(autocompleteManager::isPopupVisible);
        inputHandler = new InputHandler(inputArea, autocompleteManager, messageSender, messageHistory);

        permissionPanel = layoutBuilder.getPermissionPanel();
        permissionNotifier = new PermissionNotifier(this::needsPermissionAttention, this::revealAssistant);
        permissionDialogManager = new PermissionDialogManager(chatPanel, permissionPanel,
                this::activateAssistant, permissionNotifier);
        permissionPanel.setOnResult(permissionDialogManager::addResultToChat);
        // While a permission request awaits a decision, block new sends (keep the input
        // text) and buzz the panel to draw attention — never supersede the request.
        messageSender.setPermissionPendingCheck(permissionDialogManager::isPermissionPending);
        messageSender.setOnPermissionBlockedCallback(permissionDialogManager::buzzPermissionPanel);
        // Advance the permission epoch when a message is actually sent so stale in-flight
        // permission requests from a superseded turn are dropped.
        messageSender.setOnBeforeServerSendCallback(permissionDialogManager::recordUserMessageSent);

        // Wire send/stop AFTER permissionPanel is initialized
        sendBtn.addActionListener(e -> messageSender.sendMessage());
        stopBtn.addActionListener(e -> {
            if (permissionDialogManager != null) {
                permissionDialogManager.rejectAllRequests();
            }
            messageSender.stopMessage();
        });

        initChat();
        applyInitialTheme();
    }

    private void initChat() {
        // refreshSessions() is called by ComponentLifecycleHandler.componentOpened()
        // and deferStartupSessionLoad() — no need to call it here too.
    }

    public void setInputText(String text) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setInputText(text));
            return;
        }
        if (inputArea != null) {
            inputArea.setText(text);
            inputArea.requestFocusInWindow();
        } else {
            LOG.warn("setInputText: inputArea is null");
        }
    }

    /** Appends the given text to the chat input, separated by a newline from existing content. */
    public void appendInputText(String text) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> appendInputText(text));
            return;
        }
        if (inputArea != null) {
            String current = inputArea.getText();
            inputArea.setText((current == null || current.isEmpty()) ? text : current + "\n" + text);
            inputArea.requestFocusInWindow();
        } else {
            LOG.warn("appendInputText: inputArea is null");
        }
    }

    /** Requests focus on the chat input area. Safe to call from any thread. */
    public void focusInput() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::focusInput);
            return;
        }
        if (inputArea != null) {
            inputArea.requestFocusInWindow();
        }
    }

    /** True when keyboard focus is currently anywhere inside the assistant panel. */
    public boolean isFocusInside() {
        Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        return owner != null && SwingUtilities.isDescendingFrom(owner, this);
    }

    @Override
    public Action[] getActions() {
        Action[] base = super.getActions();
        return layoutBuilder == null ? base : layoutBuilder.getActions(base);
    }

    public static void copyToInput(String text) {
        AssistantTopComponent tc = findInstance();
        if (tc != null) {
            tc.setInputText(text);
        } else {
            LOG.warn("copyToInput: no instance, cannot copy text to input area");
        }
    }

    public void renameCurrentSession() {
        sessionActionsController.renameCurrentSession();
    }

    /**
     * Deletes a session on the agent and drops it from the dropdown. Deleting is permanent
     * (unlike archiving), so it is confirmed first; the status line reports a refusal or a
     * failed call instead of removing the row optimistically.
     */
    void deleteSession(String sessionId) {
        sessionActionsController.deleteSession(sessionId);
    }

    /**
     * Forks a session on the agent and switches to the new branch. Forking is
     * non-destructive (the original stays), so no confirmation is needed; a
     * refused or failed call is reported instead of switching.
     */
    void forkSession(String sessionId) {
        sessionActionsController.forkSession(sessionId);
    }

    /** Enable the new-session button only when the binary is available, at
     *  least one project is open, and not processing. */
    private void updateNewSessionBtnState() {
        Project[] projects = projectContext.getAllOpenProjects();
        newSessionBtn.setEnabled(!harnessChooserController.isBinaryNotFound()
                && projects != null && projects.length > 0 && !processing);
    }

    /** Applies harness capability flags to queueing, token-stats, and tooltip. */
    private void applyHarnessCapabilities(Harness caps) {
        queueManager.setEnabled(caps.requiresMessageQueue());
        updateTokenStatsButton();
        if (caps != HarnessCatalog.UNKNOWN && caps.supportsModelSelection()) {
            configPanelController.seedModelsFromCache(caps.id());
        }
        JButton sBtn = layoutBuilder.getSendBtn();
        if (sBtn != null) {
            String goText = UIUtils.msg("BTN_Go");
            sBtn.setToolTipText(goText + " (" + caps.displayName() + ")");
        }
    }

    /** The token-stats button is unconditional: every harness is assumed to
     *  report usage, and a harness that reports nothing shows zeroes. */
    private void updateTokenStatsButton() {
        tokenUsageBtn.setVisible(true);
        tokenUsageBtn.setEnabled(true);
    }

    void showProjectPickerPopup(JComponent parent) {
        componentLifecycleHandler.showProjectPickerPopup(parent);
    }

    public void createNewSession() {
        startNewSession(newSessionBtn);
    }

    /**
     * Starts a chat: one open project binds directly, several ask which one.
     *
     * @param pickerAnchor component the project picker is anchored to
     */
    public void startNewSession(JComponent pickerAnchor) {
        Project[] projects = projectContext.getAllOpenProjects();
        if (projects == null || projects.length == 0) {
            return;
        }
        if (projects.length == 1) {
            sessionService.get().createNewSession(ProjectPaths.nativePath(projects[0]));
        } else {
            componentLifecycleHandler.showProjectPickerPopup(pickerAnchor);
        }
    }

    public void sendMessage() {
        if (messageSender != null) {
            messageSender.sendMessage();
        }
    }

    /** Whether the current session can accept an auxiliary prompt right now. */
    public boolean canSendAuxiliaryPrompt() {
        return messageSender != null && messageSender.canSendAuxiliaryPrompt();
    }

    /** Sends an auxiliary prompt on the current session without touching the composer draft. */
    public boolean sendAuxiliaryPrompt(String prompt, String echoLabel) {
        return sendAuxiliaryPrompt(prompt, echoLabel, null);
    }

    /** Sends an auxiliary prompt with an optional error callback on RPC failure. */
    public boolean sendAuxiliaryPrompt(String prompt, String echoLabel, Consumer<String> onError) {
        return messageSender != null && messageSender.sendAuxiliaryPrompt(prompt, echoLabel, onError);
    }

    public void showInputHistory() {
        if (inputHandler != null) {
            inputHandler.showHistory();
        }
    }

    /** Opens the project-file reference picker dialog. */
    public void selectProjectFiles() {
        if (attachmentUiHandler != null) {
            attachmentUiHandler.selectProjectFiles();
        }
    }

    /**
     * Attaches a batch of local files (open-project files as references, external
     * files as embedded attachments) through the shared single-threaded capped
     * pipeline, updating the toolbar badge and status bar once.
     */
    public void attachFiles(List<File> files) {
        if (files == null || files.isEmpty() || attachmentUiHandler == null) {
            return;
        }
        attachmentUiHandler.attachMixedFiles(files);
        focusInput();
    }

    /**
     * Attaches an open-project file as a reference-only attachment so the agent
     * reads it on demand via its filesystem tools. Falls back to inserting the path
     * text only for non-local virtual {@link FileObject}s that have no disk file.
     */
    public void attachProjectFile(FileObject fo) {
        File f = FileUtil.toFile(fo);
        if (f == null) {
            appendInputText(fo.getPath());
            return;
        }
        final File file = f;
        CompletableFuture.runAsync(() -> {
            AttachedFile ref = AttachedFile.reference(file);
            SwingUtilities.invokeLater(() -> {
                if (attachmentUiHandler != null && attachmentUiHandler.attachFile(ref)) {
                    focusInput();
                }
            });
        }, IO_RP);
    }

    /**
     * Attaches an external (outside-project) file as an embedded attachment.
     * The bytes are read on a background thread; on cap rejection or read
     * failure the file's path is inserted into the input instead (the old
     * send-as-path behavior) so the action never does nothing silently.
     */
    public void attachExternalFile(FileObject fo) {
        File f = FileUtil.toFile(fo);
        if (f == null) {
            // Non-local file (remote or virtual FS): no bytes to embed, keep the path text.
            appendInputText(fo.getPath());
            return;
        }
        final File file = f;
        CompletableFuture.runAsync(() -> {
            try {
                AttachedFile attached = AttachedFile.readEmbedded(file, AttachmentManager.maxAttachmentSize());
                SwingUtilities.invokeLater(() -> {
                    if (attachmentUiHandler != null && attachmentUiHandler.attachFile(attached)) {
                        focusInput();
                    } else {
                        appendInputText(file.getPath());
                    }
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> appendInputText(file.getPath()));
            }
        }, IO_RP);
    }

    public void stopMessage() {
        if (permissionDialogManager != null) {
            permissionDialogManager.rejectAllRequests();
        }
        if (messageSender != null) {
            messageSender.stopMessage();
        }
    }

    /**
     * Draws attention to a pending permission/elicitation prompt without
     * stealing focus from the editor or another application: opens the
     * sidebar if closed and flags its tab via {@link #requestAttention}.
     * Never activates or raises it — activation is the user's click on the
     * notification or tab.
     */
    private void activateAssistant() {
        if (!isOpened()) {
            requestVisible();
        }
        requestAttention(true);
    }

    /**
     * True when a pending prompt could be missed: sidebar collapsed, this
     * component not the activated one, or no IDE window focused (another
     * application is in front).
     */
    private boolean needsPermissionAttention() {
        if (isSidebarCollapsed()) {
            return true;
        }
        TopComponent activated = TopComponent.getRegistry().getActivated();
        if (activated != this) {
            return true;
        }
        return KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() == null;
    }

    /** True when the assistant sidebar is collapsed: closed, not showing, or minimized. */
    private boolean isSidebarCollapsed() {
        if (!isOpened() || !isShowing()) {
            return true;
        }
        WindowManager wm = WindowManager.getDefault();
        return wm != null && wm.isTopComponentMinimized(this);
    }

    /** Opens, un-minimizes, and focuses this sidebar, resurfacing any pending prompt. */
    private void revealAssistant() {
        WindowManager wm = WindowManager.getDefault();
        if (!isOpened()) {
            open();
        }
        if (wm != null && wm.isTopComponentMinimized(this)) {
            wm.setTopComponentMinimized(this, false);
        }
        requestActive();
        toFront();
        if (permissionDialogManager != null && permissionDialogManager.isPermissionPending()) {
            permissionDialogManager.buzzPermissionPanel();
        }
    }

    /** Answers permission requests already pending when break mode is armed: the one on
     *  screen first, then every queued request, instead of prompting for each one. */
    void autoAllowPendingPermissions() {
        if (permissionDialogManager != null) {
            permissionDialogManager.autoAllowPendingRequests();
        }
    }

    /** Dismisses any stuck permission/config-confirm panel so the input is re-enabled.
     *  Invoked on session error (server crash) — see SessionLifecycleHandler. */
    void dismissPendingPermissionUi() {
        if (permissionDialogManager != null) {
            permissionDialogManager.rejectAllRequests();
        }
        PermissionRequestPanel confirm = layoutBuilder != null ? layoutBuilder.getConfigConfirmPanel() : null;
        if (confirm != null) {
            confirm.dismissActiveRequest();
        }
    }

    void setStatus(String key, Object... args) {
        if (statusController != null) {
            statusController.setStatus(key, args);
        }
    }

    public void toggleOptions() {
        if (sessionLifecycleHandler != null) {
            boolean collapsed = !sessionLifecycleHandler.isOptionsPanelCollapsed();
            setOptionsPanelVisible(!collapsed);
        }
    }

    /**
     * Shows or hides the options panel and adjusts the mainSplitPane divider
     * so that the options panel takes space from the chat panel, not the textarea.
     */
    void setOptionsPanelVisible(boolean visible) {
        if (sessionLifecycleHandler == null) return;
        boolean collapsed = !visible;
        sessionLifecycleHandler.setOptionsPanelCollapsed(collapsed);
        if (statusController != null) {
            // Collapsed hides the model dropdown, so the status label has spare
            // width and can show a longer message without truncating it.
            statusController.setOptionsPanelCollapsed(collapsed);
        }

        // Capture the config panel's preferred height before toggling visibility
        int configHeight = configPanelController.getComponent().getPreferredSize().height;

        configPanelController.getComponent().setVisible(visible);
        toggleOptionsBtn.setIcon(ThemeManager.getIcon(visible ? "arrow-down.svg" : "settings.svg", 25));

        ProcessControl pc = PlatformBridge.processControl();
        Harness caps = pc == null ? null : pc.getCapabilities();
        boolean modelSelectable = caps != null && caps.supportsModelSelection();
        // Show the model dropdown even when selection is unsupported (e.g. OpenClaw);
        // the disabled state is managed by applyEnabledState so the tooltip is still readable.
        configPanelController.getModelCombo().setVisible(visible);
        configPanelController.getCopyModelBtn().setVisible(visible && modelSelectable);
        if (visible) {
            configPanelController.applyEnabledState();
        }

        // Adjust split pane divider so the textarea keeps its size:
        // expanding moves the divider UP (taking space from chat), collapsing moves it DOWN.
        if (visible && configHeight > 0) {
            int current = mainSplitPane.getDividerLocation();
            mainSplitPane.setDividerLocation(Math.max(0, current - configHeight));
        } else if (!visible && configHeight > 0) {
            int current = mainSplitPane.getDividerLocation();
            mainSplitPane.setDividerLocation(current + configHeight);
        }

        revalidate();
        repaint();
    }

    public void toggleAllBlocks() {
        if (chatPanel != null) {
            boolean expanded = !chatPanel.isAllBlocksExpanded();
            chatPanel.toggleAllBlocks(expanded);
        }
    }

    public void reloadCurrentSession() {
        String currentId = sessionService.get().getCurrentSessionId();
        if (currentId != null) {
            // A toolbar reload needs the full transcript, so it must replay via
            // session/load even when the agent allows session/resume.
            sessionService.get().reloadSession(currentId);
        }
    }

    public void exportConversation() {
        conversationExportController.exportConversation();
    }

    void exportConversationAs(String format) {
        conversationExportController.exportConversationAs(format);
    }

    private void updateTabName(String modelName) {
        SwingUtilities.invokeLater(() -> {
            if (modelName != null && !modelName.isEmpty()) {
                setName(modelName);
            } else {
                setName(UIUtils.msg("CTL_AssistantTopComponent"));
            }
        });
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(50, 50);
    }

    @Override
    public void componentActivated() {
        cancelRequestAttention();
        if (permissionNotifier != null) {
            permissionNotifier.clear();
        }
        inputArea.setPlaceholder(ChatLayoutBuilder.inputPlaceholderText());
        componentLifecycleHandler.componentActivated();
    }

    @Override
    public void componentDeactivated() {
        super.componentDeactivated();
        componentLifecycleHandler.componentDeactivated();
    }

    public void toggleVisibility() {
        if (isOpened() && isShowing()) {
            close();
        } else {
            if (!isOpened()) {
                open();
            }
            requestActive();
        }
    }

    /** Tracks whether first-time initialization has run. */
    private transient boolean initialized = false;

    @Override
    public void componentClosed() {
        // Resources (listeners, handlers, messages) stay alive across all close/reopen cycles.
        saveDockState();
        if (permissionDialogManager != null) {
            permissionDialogManager.notifyPendingIfCollapsed();
        }
    }

    @Override
    protected void componentHidden() {
        super.componentHidden();
        if (permissionDialogManager != null) {
            // Defer so the minimized/hidden state has settled before the
            // collapsed check inside the notifier runs.
            SwingUtilities.invokeLater(permissionDialogManager::notifyPendingIfCollapsed);
        }
    }

    @Override
    public void componentOpened() {
        if (!initialized) {
            initialized = true;
            componentLifecycleHandler.componentOpened();
        }
        // On subsequent opens, resources are already alive — no reinit needed.
        restoreDockState();
    }

    @Override
    public void addNotify() {
        super.addNotify();
        componentLifecycleHandler.registerKeyEventDispatchers();
        // Re-layout the outer hierarchy (header, split pane, bottom bar)
        // after a hide/show cycle to prevent blank panels.
        // Force layout recalculation on the split pane and its children
        if (mainSplitPane != null) {
            mainSplitPane.revalidate();
            mainSplitPane.repaint();
        }
        revalidate();
        validate();
        repaint();
    }

    @Override
    public void removeNotify() {
        queueManager.stopAnimations();
        if (turnEndFlushTimer != null) {
            turnEndFlushTimer.stop();
        }
        layoutBuilder.cleanup();
        componentLifecycleHandler.removeNotify();
        super.removeNotify();
    }

    void writeProperties(Properties p) {
        p.setProperty("version", "2.0");
        // Persist dock state during NetBeans' own save cycle (before window
        // system teardown). componentClosed() fires too late during upgrades
        // because findMode(this) is already null by then.
        saveDockState();
    }

    void readProperties(Properties p) {
    }

    /**
     * Restores a previously saved dock position and width, so the sidebar
     * stays where the user put it (e.g. moved to another dock) even across
     * plugin reinstalls where NetBeans resets its own window layout.
     */
    private void restoreDockState() {
        PrefStore prefs = PlatformBridge.prefStoreSafe();
        String savedMode = prefs.get(PreferenceKeys.ASSISTANT_DOCK_MODE, null);
        int savedWidth = prefs.getInt(PreferenceKeys.ASSISTANT_DOCK_WIDTH, 0);
        if (savedMode == null || savedMode.isEmpty()) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            // Idempotent restore: only re-dock when the window is not already in
            // the saved mode, and only force a re-layout when the width actually
            // changed. Re-docking an already-docked window on every open re-triggers
            // the window lifecycle and makes the sidebar flash and disappear.
            Mode current = WindowManager.getDefault().findMode(this);
            Mode target = WindowManager.getDefault().findMode(savedMode);
            if (target != null && !target.equals(current)) {
                target.dockInto(this);
            }
            if (savedWidth > 0) {
                int w = Math.max(180, savedWidth);
                if (w != getPreferredSize().width) {
                    setPreferredSize(new Dimension(w, getPreferredSize().height));
                    revalidate();
                }
            }
        });
    }

    /** Persists the current dock mode name and dock width. */
    private void saveDockState() {
        PrefStore prefs = PlatformBridge.prefStoreSafe();
        Mode mode = WindowManager.getDefault().findMode(this);
        if (mode != null) {
            prefs.put(PreferenceKeys.ASSISTANT_DOCK_MODE, mode.getName());
        }
        Rectangle dockBounds = mode == null ? null : mode.getBounds();
        if (dockBounds != null && dockBounds.width > 0) {
            prefs.putInt(PreferenceKeys.ASSISTANT_DOCK_WIDTH, dockBounds.width);
        }
    }

    public static synchronized AssistantTopComponent findInstance() {
        // CHECKSTYLE:SUPPRESS: NoFindTopComponent — lookup of BeanBot's own singleton TopComponent
        TopComponent tc = WindowManager.getDefault().findTopComponent("AssistantTopComponent");
        if (tc instanceof AssistantTopComponent assistantTopComponent) {
            return assistantTopComponent;
        }
        return null;
    }

    public PermissionRequestPanel getPermissionPanel() {
        return permissionPanel;
    }

    private void applyInitialTheme() {
        ColorTheme theme = ThemeManager.getCurrentTheme();

        setBackground(theme.background());
        header.setBackground(theme.background());

        cwdLabel.setForeground(theme.foreground());
        cwdLabel.setOpaque(true);
        cwdLabel.setBackground(theme.sunkenBackground());
        Color bb = theme.bubbleBorder() != null ? theme.bubbleBorder() : Color.LIGHT_GRAY;
        cwdLabel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(bb, 1),
                new EmptyBorder(4, 8, 4, 8)));

        versionLabel.setForeground(theme.base1());

        sessionDropdown.setBackground(theme.background());
        sessionDropdown.setForeground(theme.foreground());

        inputArea.setBackground(theme.background());
        inputArea.setForeground(theme.foreground());
        inputArea.setCaretColor(theme.foreground());

        inputScrollPane.setBorder(BorderFactory.createMatteBorder(
            1, 0, 0, 0, theme.bubbleBorder() != null ? theme.bubbleBorder() : Color.LIGHT_GRAY
        ));

        revalidate();
        repaint();
    }

    public void promptRestartServer() {
        componentLifecycleHandler.promptRestartServer(null);
    }

    /** The harness-chooser (binary-not-found) state machine. */
    HarnessChooserController harnessChooser() {
        return harnessChooserController;
    }

    @Override
    public void handlePermissionRequest(String sessionId, JsonNode params, CompletableFuture<String> response) {
        permissionDialogManager.handlePermissionRequest(sessionId, params, response,
                this::activateAssistant);
    }

    @Override
    public void handleElicitationRequest(ElicitationRequest request,
            CompletableFuture<ElicitationOutcome> response) {
        permissionDialogManager.handleElicitationRequest(request, response,
                this::activateAssistant);
    }

    @Override
    public long currentPermissionEpoch() {
        return permissionDialogManager != null ? permissionDialogManager.currentEpoch() : 0L;
    }

}