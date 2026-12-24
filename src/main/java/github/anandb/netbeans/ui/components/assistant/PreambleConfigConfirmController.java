package github.anandb.netbeans.ui.components.assistant;

import github.anandb.netbeans.ui.common.UIUtils;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;

import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.permission.PermissionRequestPanel;
import github.anandb.netbeans.ui.components.session.ConfigPanelController;
import github.anandb.netbeans.ui.components.session.StatusController;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;

/**
 * The pre-preamble config confirmation: after {@code session/new}, opens the options
 * panel with the agent/model/level combos and a slide-in confirm bar (the permission
 * panel look), holds Go and the composer shut until Continue, then applies the picks
 * off the EDT and completes the preamble gate. Extracted from
 * {@link AssistantTopComponent}'s constructor.
 */
final class PreambleConfigConfirmController {

    private static final Logger LOG = Logger.from(PreambleConfigConfirmController.class);
    private static final RequestProcessor CONFIG_RP =
            new RequestProcessor("ACP-PreambleConfigConfirm", 1, true);

    private final ChatThreadPanel chatPanel;
    private final ConfigPanelController configPanelController;
    private final StatusController statusController;
    private final SessionService sessionService;
    private final JButton newSessionBtn;
    private final PermissionRequestPanel confirmPanel;
    private final Consumer<Boolean> setOptionsPanelVisible;
    private final Runnable updateNewSessionBtnState;

    PreambleConfigConfirmController(ChatThreadPanel chatPanel,
            ConfigPanelController configPanelController, StatusController statusController,
            SessionService sessionService, JButton newSessionBtn,
            PermissionRequestPanel confirmPanel, Consumer<Boolean> setOptionsPanelVisible,
            Runnable updateNewSessionBtnState) {
        this.chatPanel = chatPanel;
        this.configPanelController = configPanelController;
        this.statusController = statusController;
        this.sessionService = sessionService;
        this.newSessionBtn = newSessionBtn;
        this.confirmPanel = confirmPanel;
        this.setOptionsPanelVisible = setOptionsPanelVisible;
        this.updateNewSessionBtnState = updateNewSessionBtnState;
    }

    CompletableFuture<Void> onBeforePreamble(String sessionId, List<SessionConfigOption> configOptions) {
        CompletableFuture<Void> configFuture = new CompletableFuture<>();
        try {
            SwingUtilities.invokeLater(() -> {
                newSessionBtn.setEnabled(false);

                // Populate the bottom config panel combos with the options
                configPanelController.updateConfigControls(configOptions);
                // Open the options panel so the user can see/change selections
                setOptionsPanelVisible.accept(true);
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
                    ? UIUtils.msg("MSG_SelectAgentLevel")
                    : UIUtils.msg("MSG_SelectAgentModelLevel");
                confirmPanel.showConfigConfirm(promptMsg, uiFuture);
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
                        setOptionsPanelVisible.accept(false);
                        updateNewSessionBtnState.run();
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
                        }, CONFIG_RP);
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
    }
}
