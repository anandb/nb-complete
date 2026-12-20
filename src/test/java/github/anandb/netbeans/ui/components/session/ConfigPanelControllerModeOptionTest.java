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
import github.anandb.netbeans.model.Harness;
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

    @Test
    void categoryLessModeOptionBindsTheJunieAgentMode() throws Exception {
        List<SessionConfigOption> options = junieOptions();
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel(HarnessCatalog.JUNIE);
            controller.set(panel);
            panel.updateConfigControls(options);
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                JComboBox<ConfigItem> mode = controller.get().getModeCombo();
                assertTrue(indexOfValue(mode, "default") >= 0, "Default must be listed");
                assertTrue(indexOfValue(mode, "plan") >= 0, "Plan must be listed");
                assertEquals(-1, indexOfValue(mode, "brave-auto"),
                        "Brave Mode must not populate the mode combo");

                controller.get().sendCurrentSelections("s1", options);
                verify(sessionRef.get()).setSessionConfigOption("s1", "mode", "default");
                verify(sessionRef.get(), never())
                        .setSessionConfigOption(eq("s1"), eq("brave_mode"), anyString());
                // The synthetic bootstrap model is selected through session/set_model.
                verify(sessionRef.get()).setSessionModel("s1", "junie-lite");
                verify(sessionRef.get(), never())
                        .setSessionConfigOption(eq("s1"), eq("model"), anyString());

                selectThroughPopup(mode, indexOfValue(mode, "plan"));
                // Junie has no session/set_mode; the switch travels through set_config_option.
                verify(sessionRef.get()).setSessionConfigOption("s1", "mode", "plan");
                verify(sessionRef.get(), never()).setSessionMode(anyString(), anyString());

                JComboBox<ConfigItem> model = controller.get().getModelCombo();
                selectThroughPopup(model, indexOfValue(model, "v1:12:jetbrains-ai:gpt-6-luna"));
                verify(sessionRef.get()).setSessionModel("s1", "v1:12:jetbrains-ai:gpt-6-luna");
            } finally {
                closeStaticMocks();
            }
        });
    }

    /**
     * Dirac sends both {@code reasoning_effort} and {@code thinking_budget} in the
     * {@code thought_level} category. The panel must bind the thinking combo to the primary
     * option only and never send its value to the secondary option (Dirac rejects a numeric
     * thinking budget sent to {@code reasoning_effort}).
     */
    @Test
    void bindsThinkingComboToPrimaryThoughtLevelOptionOnly() throws Exception {
        List<SessionConfigOption> options = diracThoughtLevelOptions();
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(options);
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                JComboBox<ConfigItem> thinking = controller.get().getThinkingCombo();
                assertTrue(indexOfValue(thinking, "medium") >= 0, "Reasoning effort must populate thinking combo");
                assertTrue(indexOfValue(thinking, "high") >= 0, "High reasoning effort must be listed");
                assertEquals(-1, indexOfValue(thinking, "4096"),
                        "Secondary thinking_budget must not overwrite thinking combo");

                controller.get().sendCurrentSelections("s1", options);
                verify(sessionRef.get()).setSessionConfigOption("s1", "reasoning_effort", "medium");
                verify(sessionRef.get(), never())
                        .setSessionConfigOption(eq("s1"), eq("thinking_budget"), anyString());

                selectThroughPopup(thinking, indexOfValue(thinking, "high"));
                verify(sessionRef.get()).setSessionConfigOption("s1", "reasoning_effort", "high");
                verify(sessionRef.get(), never())
                        .setSessionConfigOption(eq("s1"), eq("thinking_budget"), anyString());
            } finally {
                closeStaticMocks();
            }
        });
    }

    @Test
    void preSelectionSkipsSecondaryThoughtLevelOptions() throws Exception {
        List<SessionConfigOption> options = diracThoughtLevelOptions();
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(options);
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                ConfigPanelController panel = controller.get();
                JComboBox<ConfigItem> thinking = panel.getThinkingCombo();
                thinking.setSelectedIndex(indexOfValue(thinking, "high"));
                panel.applyPreSelectedConfigValues("s1", options);

                verify(sessionRef.get()).setSessionConfigOption("s1", "reasoning_effort", "high");
                verify(sessionRef.get(), never())
                        .setSessionConfigOption(eq("s1"), eq("thinking_budget"), anyString());
            } finally {
                closeStaticMocks();
            }
        });
    }

    /** Dirac's sessionConfig.ts shape: reasoning_effort and thinking_budget share thought_level. */
    private static List<SessionConfigOption> diracThoughtLevelOptions() {
        return List.of(
                new SessionConfigOption("reasoning_effort", "Reasoning Effort", null, "thought_level",
                        "select", "medium",
                        List.of(new SessionConfigSelectOption("low", "Low", null),
                                new SessionConfigSelectOption("medium", "Medium", null),
                                new SessionConfigSelectOption("high", "High", null))),
                new SessionConfigOption("thinking_budget", "Thinking Budget", null, "thought_level",
                        "select", "0",
                        List.of(new SessionConfigSelectOption("0", "Off", null),
                                new SessionConfigSelectOption("4096", "4,096 tokens", null))));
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

    /** Junie's session/new shape: the agent mode has no category, Brave Mode has the mode category. */
    private static List<SessionConfigOption> junieOptions() {
        return List.of(
                new SessionConfigOption("model", "Model", "Select the AI model", "model",
                        "select", "junie-lite",
                        List.of(new SessionConfigSelectOption("junie-lite", "junie-lite", null),
                                new SessionConfigSelectOption("v1:12:jetbrains-ai:gpt-6-luna",
                                        "GPT-6 Luna", null))),
                new SessionConfigOption("mode", "Mode", "How Junie approaches your request", null,
                        "select", "default",
                        List.of(new SessionConfigSelectOption("default", "Default", null),
                                new SessionConfigSelectOption("plan", "Plan", null))),
                new SessionConfigOption("brave_mode", "Brave Mode", "How Junie asks before commands",
                        "mode", "select", "brave-auto",
                        List.of(new SessionConfigSelectOption("off", "Safe", null),
                                new SessionConfigSelectOption("brave-auto", "Auto", null),
                                new SessionConfigSelectOption("on", "Brave", null))));
    }

    /** Installs the static mocks, the session double and the controller under test. Runs on the EDT. */
    private ConfigPanelController newPanel() {
        return newPanel(HarnessCatalog.DIRAC);
    }

    /** Installs the static mocks, the session double and the controller under test. Runs on the EDT. */
    private ConfigPanelController newPanel(Harness harness) {
        platformBridgeMock = Mockito.mockStatic(PlatformBridge.class);
        themeManagerMock = Mockito.mockStatic(ThemeManager.class);
        pluginSettingsMock = Mockito.mockStatic(PluginSettings.class);

        SessionControl session = mock(SessionControl.class);
        when(session.getCurrentSessionId()).thenReturn("s1");
        when(session.setSessionConfigOption(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(session.setSessionMode(anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(session.setSessionModel(anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        sessionRef.set(session);

        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.getCapabilities()).thenReturn(harness);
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
