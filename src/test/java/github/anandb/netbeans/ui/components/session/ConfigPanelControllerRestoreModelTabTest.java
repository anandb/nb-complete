package github.anandb.netbeans.ui.components.session;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JComboBox;
import javax.swing.SwingUtilities;
import javax.swing.event.PopupMenuListener;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.AvailableMode;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.ModeAgentMapping;
import github.anandb.netbeans.model.ModelRecords.ConfigItem;
import github.anandb.netbeans.model.ModesInfo;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.ProcessService;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.rendering.ThemeManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A model switch Hermes refuses (the lost-turn / revision gate answers -32603) must
 * put both the combo and the tab label back on the model the session still runs.
 * The restore is guarded against re-sending, so the tab label is not refreshed by
 * the combo's own listener.
 */
class ConfigPanelControllerRestoreModelTabTest {

    private static final String OLD_MODEL = "opencode-go:deepseek-v4.1-flash";
    private static final String NEW_MODEL = "opencode-go:muse-ember-1.1";

    private final AtomicReference<ConfigPanelController> controller = new AtomicReference<>();
    private final AtomicReference<String> tabName = new AtomicReference<>();
    private MockedStatic<PlatformBridge> platformBridgeMock;
    private MockedStatic<ThemeManager> themeManagerMock;
    private MockedStatic<PluginSettings> pluginSettingsMock;

    @Test
    void rejectedModelSwitchRestoresComboAndTabLabel() throws Exception {
        ModeAgentMapping.populate(new ModesInfo(List.of(
                new AvailableMode("default", "Default", null)), "default"));
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(List.of(modelOption(OLD_MODEL)));
        });
        SwingUtilities.invokeAndWait(() -> { });

        SwingUtilities.invokeAndWait(() -> {
            assertEquals("opencode go · deepseek-v4.1-flash", tabName.get(),
                    "the tab labels the loaded model");
            selectThroughPopup(controller.get().getModelCombo(), NEW_MODEL);
        });
        SwingUtilities.invokeAndWait(() -> { });

        SwingUtilities.invokeAndWait(() -> {
            try {
                Object selected = controller.get().getModelCombo().getSelectedItem();
                assertEquals(OLD_MODEL, selected == null ? null : ((ConfigItem) selected).value(),
                        "a refused switch must restore the combo");
                assertEquals("opencode go · deepseek-v4.1-flash", tabName.get(),
                        "the tab must not keep the model the server refused");
            } finally {
                closeStaticMocks();
            }
        });
    }

    private static SessionConfigOption modelOption(String current) {
        return new SessionConfigOption("model", "Model", null, "model", "select", current,
                List.of(new SessionConfigSelectOption(OLD_MODEL,
                                "OpenCode Go · deepseek-v4.1-flash", null),
                        new SessionConfigSelectOption(NEW_MODEL,
                                "OpenCode Go · muse-ember-1.1", null)));
    }

    /** Simulates the user picking {@code value} in the combo's popup. */
    private static void selectThroughPopup(JComboBox<ConfigItem> combo, String value) {
        int index = -1;
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (value.equals(combo.getItemAt(i).value())) {
                index = i;
                break;
            }
        }
        for (PopupMenuListener listener : combo.getPopupMenuListeners()) {
            listener.popupMenuWillBecomeVisible(null);
        }
        combo.setSelectedIndex(index);
        for (PopupMenuListener listener : combo.getPopupMenuListeners()) {
            listener.popupMenuWillBecomeInvisible(null);
        }
    }

    /** Runs on the EDT. The server rejects the switch, as Hermes does for a fenced model. */
    private ConfigPanelController newPanel() {
        platformBridgeMock = Mockito.mockStatic(PlatformBridge.class);
        themeManagerMock = Mockito.mockStatic(ThemeManager.class);
        pluginSettingsMock = Mockito.mockStatic(PluginSettings.class);

        SessionControl session = mock(SessionControl.class);
        when(session.getCurrentSessionId()).thenReturn("s1");
        when(session.setSessionConfigOption(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(session.setSessionModel(anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("revision_conflict")));

        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.getCapabilities()).thenReturn(HarnessCatalog.HERMES);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        platformBridgeMock.when(PlatformBridge::sessionServiceSafe)
                .thenReturn((SessionService) () -> session);
        platformBridgeMock.when(PlatformBridge::prefStoreSafe).thenCallRealMethod();
        platformBridgeMock.when(PlatformBridge::sessionControl).thenCallRealMethod();
        platformBridgeMock.when(PlatformBridge::processControl).thenCallRealMethod();
        themeManagerMock.when(() -> ThemeManager.getIcon(anyString(), anyInt())).thenReturn(null);
        pluginSettingsMock.when(PluginSettings::getToolbarIconSize).thenReturn(16);

        return new ConfigPanelController(tabName::set);
    }

    private void closeStaticMocks() {
        if (platformBridgeMock != null) {
            platformBridgeMock.close();
            platformBridgeMock = null;
        }
        if (themeManagerMock != null) {
            themeManagerMock.close();
            themeManagerMock = null;
        }
        if (pluginSettingsMock != null) {
            pluginSettingsMock.close();
            pluginSettingsMock = null;
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(this::closeStaticMocks);
        ModeAgentMapping.populate(null);
    }
}
