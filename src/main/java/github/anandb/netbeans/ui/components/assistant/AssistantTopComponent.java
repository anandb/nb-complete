package github.anandb.netbeans.ui.components.assistant;

import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.components.session.RenameSessionDialog;
import static org.apache.commons.lang3.StringUtils.defaultIfBlank;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.left;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.KeyboardFocusManager;
import java.awt.FontMetrics;
import java.awt.Desktop;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import github.anandb.netbeans.model.AttachedFile;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

import org.netbeans.api.settings.ConvertAsProperties;
import org.openide.awt.ActionID;
import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;
import org.openide.windows.Mode;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.contract.PermissionHandler;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.SystemLauncher;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ProjectPaths;

import java.awt.Frame;
import java.awt.Window;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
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
import github.anandb.netbeans.ui.components.permission.PermissionDialogManager;
import github.anandb.netbeans.ui.components.permission.PermissionRequestPanel;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.platform.ProjectContext;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.export.HtmlConversationExporter;
import github.anandb.netbeans.ui.components.export.ConversationExporter;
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

    /** How long the "Exported: …" confirmation stays in the status row. */
    private static final int EXPORT_STATUS_MS = 2000;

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
    private final JLabel cwdLabel;

    private final JScrollPane inputScrollPane;
    private final JPanel header;
    private final transient MessageHistory messageHistory = new MessageHistory();
    private final transient StatusController statusController;
    private final transient AttachmentUiHandler attachmentUiHandler;
    private final transient SessionDropdownHandler sessionDropdownHandler;
    private final transient ComponentLifecycleHandler componentLifecycleHandler;
    private final transient InputHandler inputHandler;
    private final transient SessionLifecycleHandler sessionLifecycleHandler;
    private final transient MessageSender messageSender;

    private final transient AttachmentManager attachmentManager = new AttachmentManager();
    private final transient ConfigPanelController configPanelController;
    private final transient AutocompleteManager autocompleteManager;

    private final transient PermissionDialogManager permissionDialogManager;
    private final transient PermissionRequestPanel permissionPanel;
    private final transient JSplitPane mainSplitPane;
    private final transient ChatLayoutBuilder layoutBuilder;
    private final transient PlanPanel planPanel;

    private volatile boolean sessionActive = false;
    private volatile boolean processing = false;
    private volatile boolean binaryNotFound = false;

    /** Enables/disables all session toolbar controls. Used by session lifecycle and processing listener. */
    private Consumer<Boolean> sessionActiveCallback;

    /** One-shot timer that fires the combined queued-message send 400ms after
     *  turn end. Kept in a field so removeNotify() can cancel a pending send
     *  instead of leaking a timer that holds the panel. */
    private transient Timer turnEndFlushTimer;

    public AssistantTopComponent() {
        setName(NbBundle.getMessage(UIBundle.class, "CTL_AssistantTopComponent"));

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

        statusController = new StatusController(statusLabel, sendBtn, stopBtn, inputArea, toggleOptionsBtn, layoutBuilder.getContextUsageMeter());
        statusController.setProcessingListener(
                processing -> {
                    this.processing = processing;
                    configPanelController.setProcessing(processing);
                    // updateNewSessionBtnState() gates on !processing but is
                    // otherwise only refreshed on session/project changes — a
                    // refresh firing mid-turn disables the button and nothing
                    // re-enables it at turn end without this call.
                    updateNewSessionBtnState();
                });
        attachmentUiHandler = new AttachmentUiHandler(attachmentManager, statusController, inputArea, AssistantTopComponent.this);

        sessionActiveCallback = sessionActive -> {
            this.sessionActive = sessionActive;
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
                NbBundle.getMessage(UIBundle.class, "TT_TokenStats"), e -> {
            Window win = SwingUtilities.getWindowAncestor(AssistantTopComponent.this);
            if (win instanceof Frame frame) {
                TokenUsageDialog.show(frame);
            } else {
                TokenUsageDialog.show(null);
            }
        });
        layoutBuilder.getRightStatusPanel().add(tokenUsageBtn, 2);

        if (pc != null) {
            pc.setHarnessListener(caps -> SwingUtilities.invokeLater(
                    () -> applyHarnessCapabilities(caps)));
            // Handshake may have finished before this listener was registered.
            applyHarnessCapabilities(pc.getCapabilities());
        }

        sessionLifecycleHandler = new SessionLifecycleHandler(
            chatPanel, sessionDropdown, hideBtn, newSessionBtn, renameSessionBtn,
            configPanelController, inputArea, statusController, planPanel,
            this::startNewSession, this::updateTabName, this::updateCwdLabel,
            sessionActiveCallback,
            this::setOptionsPanelVisible,
            this::dismissPendingPermissionUi
        );
        sessionDropdownHandler = new SessionDropdownHandler(
            sessionDropdown, inputArea,
            session -> sessionLifecycleHandler.switchToSession(session));
        // Track project open/close to disable new-session button when no projects are open
        projectContext.addProjectChangeListener(this::updateNewSessionBtnState);
        updateNewSessionBtnState();

        // Register handler that opens the options panel (agent/model/level)
        // and shows a slide-in confirmation bar (like the permission UI)
        // after session/new, before the preamble.
        sessionService.get().setBeforePreambleHandler((sessionId, configOptions) -> {
            CompletableFuture<Void> configFuture = new CompletableFuture<>();
            try {
                SwingUtilities.invokeLater(() -> {
                    newSessionBtn.setEnabled(false);

                    // Populate the bottom config panel combos with the options
                    configPanelController.updateConfigControls(configOptions);
                    // Open the options panel so the user can see/change selections
                    setOptionsPanelVisible(true);
                    statusController.setStatus("STATUS_LoadingModels");

                    // Show a slide-in confirm bar below the session dropdown,
                    // reusing the permission-panel look and slide animation.
                    CompletableFuture<String> uiFuture = new CompletableFuture<>();
                    ProcessControl currentPc = PlatformBridge.processControl();
                    Harness caps = currentPc == null ? null : currentPc.getCapabilities();
                    // The model is fixed in settings (Gemini's default in
                    // its launch args; Muse's per process via muse acp
                    // --model), so the panel offers no model choice.
                    boolean noModelChoice = caps != null && caps.requiresModelInSettings();
                    String promptMsg = noModelChoice
                        ? NbBundle.getMessage(UIBundle.class, "MSG_SelectAgentLevel")
                        : NbBundle.getMessage(UIBundle.class, "MSG_SelectAgentModelLevel");
                    layoutBuilder.getConfigConfirmPanel().showConfigConfirm(promptMsg, uiFuture);
                    // Lock combos — SSE/RPC config_option_update must not
                    // repopulate while the user is choosing model/level.
                    configPanelController.setConfigConfirmActive(true);

                    uiFuture.whenComplete((res, ex) -> {
                        // Continue was clicked: open the composer here, first, on every outcome.
                        // Nothing downstream (config sends, the preamble request, a failure) may
                        // be able to keep Go dead — and running on the click itself means the
                        // release can never be lost.
                        statusController.setComposerLocked(false);
                        // Hop to the EDT no matter which thread completes the
                        // future (normally the Continue button on the EDT).
                        SwingUtilities.invokeLater(() -> {
                            configPanelController.setConfigConfirmActive(false);
                            statusController.setStatus("STATUS_Ready");
                            setOptionsPanelVisible(false);
                            updateNewSessionBtnState();
                            if (ex != null) {
                                configFuture.completeExceptionally(ex);
                                return;
                            }
                            if (sessionId.equals(sessionService.get().getCurrentSessionId())) {
                                chatPanel.startupCard().setSelection(new StartupInfoBubble.Selection(
                                        configPanelController.selectedModeName(),
                                        configPanelController.selectedModelName(),
                                        configPanelController.selectedThinkingName()));
                            }
                            // setSessionConfigOption performs pipe I/O — keep it
                            // off the EDT. Complete the gate only after the sends
                            // finish so the preamble starts with config applied.
                            CompletableFuture.runAsync(() -> {
                                try {
                                    configPanelController.sendCurrentSelections(sessionId, configOptions);
                                    configFuture.complete(null);
                                } catch (Exception e) {
                                    configFuture.completeExceptionally(e);
                                }
                            });
                        });
                    });

                    // Hold Go and the composer shut until Continue: a prompt sent before the
                    // preamble would land first and make the preamble a second session/prompt.
                    // Locked AFTER the release hook is registered, so a click can never find the
                    // composer locked with nothing left to open it.
                    statusController.setComposerLocked(true);
                });
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Config confirmation interrupted", e);
                configFuture.completeExceptionally(e);
            }
            return configFuture;
        });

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

        // Turn-end callback: flush queued messages as a single combined prompt.
        // Returns true if messages were flushed (callers must NOT set Ready/Go).
        Supplier<Boolean> turnEndFlush = () -> {
            // A transcript capture owns the session: keep the queue intact; it
            // flushes at the next turn end instead of racing the capture's load.
            if (exportCaptureActive()) {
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
            if (exportCaptureActive()) {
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
        permissionDialogManager = new PermissionDialogManager(chatPanel, permissionPanel,
                this::activateAssistant);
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

    public static void copyToInput(String text) {
        AssistantTopComponent tc = findInstance();
        if (tc != null) {
            tc.setInputText(text);
        } else {
            LOG.warn("copyToInput: no instance, cannot copy text to input area");
        }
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
        RenameSessionDialog.Result result = RenameSessionDialog.prompt(this, currentTitle);
        if (result.choice() == RenameSessionDialog.Choice.SUGGEST) {
            if (messageSender != null) {
                messageSender.sendTitleCommand();
            }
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
    void deleteSession(String sessionId) {
        if (isBlank(sessionId)) {
            return;
        }
        SessionControl sc = sessionService.get();
        if (!sc.canDeleteSession()) {
            setStatus("STATUS_DeleteSessionUnsupported");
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
                        setStatus(deleted ? "STATUS_SessionDeleted" : "STATUS_DeleteSessionFailed")));
    }

    /**
     * Forks a session on the agent and switches to the new branch. Forking is
     * non-destructive (the original stays), so no confirmation is needed; a
     * refused or failed call is reported instead of switching.
     */
    void forkSession(String sessionId) {
        if (isBlank(sessionId)) {
            return;
        }
        SessionControl sc = sessionService.get();
        if (!sc.canForkSession()) {
            setStatus("STATUS_ForkSessionUnsupported");
            return;
        }
        String projectDir = sc.getSessionDirectory(sessionId);
        sc.forkSession(sessionId).thenAccept(forkedId ->
                SwingUtilities.invokeLater(() -> {
                    if (forkedId == null) {
                        setStatus("STATUS_ForkSessionFailed");
                        return;
                    }
                    setStatus("STATUS_SessionForked");
                    Session target = Session.builder()
                            .id(forkedId).title(forkedId).cwd(projectDir).build();
                    sessionService.get().loadSession(target);
                }));
    }

    private String selectedIdToTitle(Session session) {
        String title = defaultIfBlank(session.title(), NbBundle.getMessage(UIBundle.class, "LBL_ChatDefault", left(session.id(), 8)));
        return sessionService.get().getCustomTitle(session.id(), title);
    }

    /** Enable the new-session button only when the binary is available, at
     *  least one project is open, and not processing. */
    private void updateNewSessionBtnState() {
        Project[] projects = projectContext.getAllOpenProjects();
        newSessionBtn.setEnabled(!binaryNotFound && projects != null && projects.length > 0 && !processing);
    }

    /** Applies harness capability flags to queueing, token-stats, and tooltip. */
    private void applyHarnessCapabilities(Harness caps) {
        queueManager.setEnabled(caps.requiresMessageQueue());
        updateTokenStatsButton();
        if (caps != HarnessCatalog.UNKNOWN && caps.supportsModelSelection()) {
            configPanelController.seedModelsFromCache(caps.id());
        }
        JButton sendBtn = layoutBuilder.getSendBtn();
        if (sendBtn != null) {
            String goText = NbBundle.getMessage(UIBundle.class, "BTN_Go");
            sendBtn.setToolTipText(goText + " (" + caps.displayName() + ")");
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

    public void showInputHistory() {
        if (inputHandler != null) {
            inputHandler.showHistory();
        }
    }

    /**
     * Sends the composer text plus externally-held attachments (Mini Assistant).
     * The given files are merged into the composer attachment list, honoring its
     * caps; files that do not fit are returned so the caller can keep them.
     */
    public List<AttachedFile> sendMessageWithAttachments(
            List<AttachedFile> extras) {
        List<AttachedFile> leftover = new ArrayList<>();
        if (extras != null) {
            for (AttachedFile file : extras) {
                if (!attachmentManager.add(file)) {
                    leftover.add(file);
                }
            }
        }
        sendMessage();
        return leftover;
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
                    if (attachmentUiHandler.attachFile(attached)) {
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

    /** True while a permission request is awaiting a decision. The mini-assistant uses
     *  this to block new sends (keeping the typed text) instead of superseding it. */
    public boolean isPermissionPending() {
        return permissionDialogManager != null && permissionDialogManager.isPermissionPending();
    }

    /** Re-surfaces a pending permission request (which may have been missed) and brings
     *  the assistant to the front so the user can answer it. Used when a new message
     *  send is blocked while a permission is pending. */
    public void resurfacePendingPermission() {
        if (permissionDialogManager != null) {
            permissionDialogManager.buzzPermissionPanel();
        }
    }

    /** Activates this sidebar for permission and elicitation prompts. */
    private void activateAssistant() {
        requestActive();
        toFront();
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
    public ConfigPanelController getConfigPanelController() {
        return configPanelController;
    }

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
            HtmlConversationExporter.export(this, html,
                    HtmlConversationExporter.defaultFileName(title), exportOutcomeListener());
        } else {
            String markdown = chatPanel.getConversationAsMarkdown(title);
            if (isBlank(markdown)) return;
            ConversationExporter.export(this, markdown,
                    ConversationExporter.defaultFileName(title), exportOutcomeListener());
        }
    }

    /** True while a transcript capture owns the current session; prompt sends must wait. */
    private boolean exportCaptureActive() {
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
        if (!sessionLifecycleHandler.isTurnEnded()) {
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
                    HtmlConversationExporter.export(AssistantTopComponent.this, content,
                            HtmlConversationExporter.defaultFileName(title), exportOutcomeListener());
                } else {
                    ConversationExporter.export(AssistantTopComponent.this, content,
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

    private void updateTabName(String modelName) {
        SwingUtilities.invokeLater(() -> {
            if (modelName != null && !modelName.isEmpty()) {
                setName(modelName);
            } else {
                setName(NbBundle.getMessage(UIBundle.class, "CTL_AssistantTopComponent"));
            }
        });
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(50, 50);
    }

    public ChatThreadPanel getChatThreadPanel() {
        return chatPanel;
    }

    private void updateCwdLabel(String path) {
        SwingUtilities.invokeLater(() -> {
            String effectivePath = path;

            if (effectivePath == null || effectivePath.isEmpty()) {
                effectivePath = sessionService.get().getCurrentSessionDirectory();
            }

            if (effectivePath == null || effectivePath.isEmpty()) {
                cwdLabel.setText("");
                cwdLabel.setToolTipText(null);
            } else {
                FontMetrics fm = cwdLabel.getFontMetrics(cwdLabel.getFont());
                int availableWidth = cwdLabel.getWidth() - 10;
                String displayPath = effectivePath;

                if (availableWidth > 30 && fm.stringWidth(effectivePath) > availableWidth) {
                    while (displayPath.length() > 5 && fm.stringWidth("..." + displayPath) > availableWidth) {
                        displayPath = displayPath.substring(1);
                    }
                    displayPath = "..." + displayPath;
                }
                cwdLabel.setText(displayPath);
                cwdLabel.setToolTipText(effectivePath);
            }
        });
    }

    @Override
    public void componentActivated() {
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
        TopComponent tc = WindowManager.getDefault().findTopComponent("AssistantTopComponent");
        if (tc instanceof AssistantTopComponent assistantTopComponent) {
            return assistantTopComponent;
        }
        return null;
    }

    public PermissionRequestPanel getPermissionPanel() {
        return permissionPanel;
    }

    void showCwdContextMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        String cwd = cwdLabel.getToolTipText();
        if (cwd == null || cwd.isEmpty()) return;

        JPopupMenu popup = new JPopupMenu();
        JMenuItem locateItem = new JMenuItem(NbBundle.getMessage(UIBundle.class, "CTL_LocateInSystem"));
        locateItem.addActionListener(ev -> openCwdInSystemBrowser(cwd));
        popup.add(locateItem);

        // Live cwd move for a harness that supports it: no restart, no terminated sessions.
        JMenuItem changeDir = new JMenuItem(
                NbBundle.getMessage(UIBundle.class, "LBL_ChangeWorkingDir"));
        changeDir.setEnabled(sessionService.get().canChangeWorkingDirectory());
        changeDir.addActionListener(ev -> changeWorkingDirectory(cwd));
        popup.add(changeDir);

        popup.show(cwdLabel, e.getX(), e.getY());
    }

    /** Picks a directory and moves the current session there without restarting the harness. */
    private void changeWorkingDirectory(String currentCwd) {
        String sessionId = sessionService.get().getCurrentSessionId();
        if (sessionId == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser(currentCwd);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle(NbBundle.getMessage(UIBundle.class, "TITLE_ChangeWorkingDir"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        String directory = chooser.getSelectedFile().getAbsolutePath();
        String targetSession = sessionId;
        sessionService.get().changeWorkingDirectory(targetSession, directory).thenAccept(changed ->
                SwingUtilities.invokeLater(() -> {
                    if (!changed) {
                        setStatus("STATUS_WorkingDirUnsupported");
                        return;
                    }
                    if (targetSession.equals(sessionService.get().getCurrentSessionId())) {
                        updateCwdLabel(directory);
                    }
                    setStatus("STATUS_WorkingDirChanged");
                }));
    }

    private void openCwdInSystemBrowser(String path) {
        File dir = new File(path);
        // Desktop.open forks the file manager: local I/O that can stall, never on the EDT.
        SystemLauncher.launch("open the working directory", () -> {
            if (dir.exists() && dir.isDirectory()
                    && Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                try {
                    Desktop.getDesktop().open(dir);
                } catch (Exception ex) {
                    LOG.log(Level.WARNING, "Failed to open directory in system browser: {0}", ex);
                }
            }
        });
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

    /** Dismisses the manual harness-chooser (Close button) and puts the chat thread back
     *  exactly as it was, without a session reload: reloading the loaded session resumes it
     *  and replays no history, so the chooser used to stay on screen. */
    void dismissHarnessChooser() {
        showHarnessChooser(null);
        if (sessionService.get().getCurrentSessionId() != null) {
            statusController.setStatus("STATUS_Ready");
        } else {
            statusController.setStatus(projectContext.getAllOpenProjects().length == 0
                    ? "STATUS_OpenProject" : "STATUS_NewChat");
        }
    }

    void promptRestartServer(Runnable onRestarted) {
        componentLifecycleHandler.promptRestartServer(onRestarted);
    }

    /**
     * Enters or exits the "binary not found" state. When entered, all toolbar
     * buttons except restart are disabled, a warning message is shown in the
     * chat panel, and the status bar displays the error. When exited, buttons
     * are restored to their normal session-aware state.
     */
    /** Returns true when the agent binary could not be located. */
    boolean isBinaryNotFound() {
        return binaryNotFound;
    }

    void setBinaryNotFoundState(boolean notFound) {
        showHarnessChooser(notFound ? List.of() : null);
    }

    /**
     * Enters or exits the harness-chooser (binary-not-found) state. When
     * entered with a non-null list, the onboarding bubble lists each catalog
     * harness with its detection status; an empty list means nothing was
     * found (install-only view). When exited (null), buttons are restored to
     * their normal session-aware state.
     */
    void showHarnessChooser(List<BinaryResolver.FoundBinary> foundBinaries) {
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
                Runnable dismiss = available
                        ? () -> dismissHarnessChooser()
                        : null;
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
                updateNewSessionBtnState();
                renameSessionBtn.setEnabled(hasSession);
                toggleBlocksBtn.setEnabled(hasSession);
                keepBtn.setEnabled(hasSession);
                filterBtn.setEnabled(hasSession);
                refreshBtn.setEnabled(hasSession);
                exportBtn.setEnabled(hasSession);
                helpBtn.setEnabled(true);
                // Restore the unconditional token-stats button.
                updateTokenStatsButton();

                // updateButtonState derives the Go button from sessionActive;
                // setInputEnabled no longer touches buttons.
                statusController.updateButtonState(false);
                statusController.setInputEnabled(true);
            }
        });
    }

    /**
     * Persists the user's harness choice (executable path + harness-specific
     * launch arguments) on a background thread, then shows the restart hint on
     * the status line. Called from the onboarding bubble's "Use" button.
     *
     * <p>The server is deliberately NOT restarted here: a harness switch takes
     * effect when the IDE starts, and the user may still have to sign in to the
     * new harness's CLI. Restarting the server now would launch the new harness
     * immediately, into an unauthenticated session.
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
            // Active; showHarnessChooser() computes availability here (off the
            // EDT) and marshals its own UI update. Then show the restart hint
            // that applies the choice.
            List<BinaryResolver.FoundBinary> found = BinaryResolver.findAllKnownOnPath();
            showHarnessChooser(found);
            SwingUtilities.invokeLater(
                    () -> statusController.setStatus("STATUS_RestartIdeToApply", harness.displayName()));
        }, IO_RP);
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