package github.anandb.netbeans.ui.session;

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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Dirac before 0.6.4 reported Auto-approve and YOLO in the {@code mode} category
 * next to Plan/Act. The panel must bind the mode combo to the option identified as
 * {@code mode} and never send a shared-category control with the mode value.
 *
 * <p>Headless: popup listeners are invoked directly instead of showing a popup.
 */
class ConfigPanelControllerModeOptionTest {

    private final AtomicReference<ConfigPanelController> controller = new AtomicReference<>();
    private final AtomicReference<SessionControl> sessionRef = new AtomicReference<>();

    private MockedStatic<PlatformBridge> platformBridgeMock;
    private MockedStatic<ThemeManager> themeManagerMock;
    private MockedStatic<PluginSettings> pluginSettingsMock;

    @Test
    void bindsTheModeComboToTheOperatingModeOptionOnly() throws Exception {
        ModeAgentMapping.populate(new ModesInfo(List.of(
                new AvailableMode("plan", "Plan", null),
                new AvailableMode("act", "Act", null)), "act"));

        List<SessionConfigOption> options = diracOptions();
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(options);
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                JComboBox<ConfigItem> mode = controller.get().getModeCombo();
                assertTrue(indexOfValue(mode, "plan") >= 0, "Plan must be listed");
                assertTrue(indexOfValue(mode, "act") >= 0, "Act must be listed");
                assertEquals(-1, indexOfValue(mode, "true"), "YOLO must not populate the mode combo");
                assertEquals(-1, indexOfValue(mode, "false"), "Auto-approve must not populate the mode combo");

                // Neither confirmation send nor a new-session pre-selection may use an
                // off/on value as a mode (or send the mode value to YOLO/Auto-approve).
                controller.get().sendCurrentSelections("s1", options);
                verify(sessionRef.get()).setSessionConfigOption("s1", "mode", "act");
                verify(sessionRef.get(), never()).setSessionConfigOption(eq("s1"), eq("yolo"), anyString());
                verify(sessionRef.get(), never()).setSessionConfigOption(eq("s1"), eq("auto_approve"), anyString());

                selectThroughPopup(mode, indexOfValue(mode, "plan"));
                verify(sessionRef.get()).setSessionMode("s1", "plan");
            } finally {
                closeStaticMocks();
            }
        });
    }

    /**
     * The new-session path calls {@code applyPreSelectedConfigValues} before the queued
     * populate runs, so {@code modeConfigId} is still null (the load-start reset cleared it).
     * The skip must come from the option list itself or Auto-approve/YOLO receive the mode
     * value.
     */
    @Test
    void preSelectionBeforeTheQueuedPopulateSkipsSecondaryModeOptions() throws Exception {
        ModeAgentMapping.populate(new ModesInfo(List.of(
                new AvailableMode("plan", "Plan", null),
                new AvailableMode("act", "Act", null)), "act"));

        List<SessionConfigOption> options = diracOptions();
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(options);
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                ConfigPanelController panel = controller.get();
                // What onSessionLoading does before a session reports its own options.
                panel.clearSessionConfig();
                panel.applyPreSelectedConfigValues("s1", options);

                verify(sessionRef.get(), never()).setSessionConfigOption(eq("s1"), eq("yolo"), anyString());
                verify(sessionRef.get(), never())
                        .setSessionConfigOption(eq("s1"), eq("auto_approve"), anyString());
            } finally {
                closeStaticMocks();
            }
        });
    }

    /** The installed 0.6.0 shape: booleans converted to select rows in the mode category. */
    private static List<SessionConfigOption> diracOptions() {
        return List.of(
                new SessionConfigOption("mode", "Mode", "Session operating mode", "mode", "select", "act",
                        List.of(new SessionConfigSelectOption("plan", "Plan", null),
                                new SessionConfigSelectOption("act", "Act", null))),
                new SessionConfigOption("auto_approve", "Auto-approve", null, "mode", "select", "false",
                        List.of(new SessionConfigSelectOption("false", "Off", null),
                                new SessionConfigSelectOption("true", "On", null))),
                new SessionConfigOption("yolo", "YOLO", null, "mode", "select", "false",
                        List.of(new SessionConfigSelectOption("false", "Off", null),
                                new SessionConfigSelectOption("true", "On", null))));
    }

    /** Installs the static mocks, the session double and the controller under test. Runs on the EDT. */
    private ConfigPanelController newPanel() {
        platformBridgeMock = Mockito.mockStatic(PlatformBridge.class);
        themeManagerMock = Mockito.mockStatic(ThemeManager.class);
        pluginSettingsMock = Mockito.mockStatic(PluginSettings.class);

        SessionControl session = mock(SessionControl.class);
        when(session.getCurrentSessionId()).thenReturn("s1");
        when(session.setSessionConfigOption(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(session.setSessionMode(anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        sessionRef.set(session);

        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.getCapabilities()).thenReturn(HarnessCatalog.DIRAC);
        platformBridgeMock.when(PlatformBridge::processServiceSafe)
                .thenReturn((ProcessService) () -> processControl);
        platformBridgeMock.when(PlatformBridge::sessionServiceSafe)
                .thenReturn((SessionService) () -> session);
        platformBridgeMock.when(PlatformBridge::prefStoreSafe).thenCallRealMethod();
        platformBridgeMock.when(PlatformBridge::sessionControl).thenCallRealMethod();
        platformBridgeMock.when(PlatformBridge::processControl).thenCallRealMethod();
        themeManagerMock.when(() -> ThemeManager.getIcon(anyString(), anyInt())).thenReturn(null);
        pluginSettingsMock.when(PluginSettings::getToolbarIconSize).thenReturn(16);

        return new ConfigPanelController(tabName -> { });
    }

    /** Simulates the user picking {@code index} in the combo's popup. */
    private static void selectThroughPopup(JComboBox<ConfigItem> combo, int index) {
        for (PopupMenuListener listener : combo.getPopupMenuListeners()) {
            listener.popupMenuWillBecomeVisible(null);
        }
        combo.setSelectedIndex(index);
        for (PopupMenuListener listener : combo.getPopupMenuListeners()) {
            listener.popupMenuWillBecomeInvisible(null);
        }
    }

    private static int indexOfValue(JComboBox<ConfigItem> combo, String value) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (value.equals(combo.getItemAt(i).value())) {
                return i;
            }
        }
        return -1;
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
