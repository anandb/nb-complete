package github.anandb.netbeans.ui.components.session;


import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.ProcessService;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.rendering.ThemeManager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Boolean ACP config options render as checkboxes and travel as typed boolean values,
 * never as string select values. Headless EDT test.
 */
class ConfigPanelControllerBooleanOptionTest {

    private final AtomicReference<ConfigPanelController> controller = new AtomicReference<>();
    private final AtomicReference<SessionControl> sessionRef = new AtomicReference<>();

    private MockedStatic<PlatformBridge> platformBridgeMock;
    private MockedStatic<ThemeManager> themeManagerMock;
    private MockedStatic<PluginSettings> pluginSettingsMock;

    private static List<SessionConfigOption> options(boolean fast) {
        return List.of(
                new SessionConfigOption("fast", "Fast mode", "Use faster replies", "speed",
                        "boolean", String.valueOf(fast), null),
                new SessionConfigOption("mode", "Mode", null, "mode", "select", "default",
                        List.of(new SessionConfigSelectOption("default", "Default", null))));
    }

    @Test
    void booleanOptionRendersAsToggleAndSendsTypedBoolean() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(options(true));
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                JCheckBox fast = controller.get().getBooleanToggles().get("fast");
                assertNotNull(fast, "boolean option must create a checkbox");
                assertTrue(fast.isSelected(), "currentValue true selects the checkbox");
                assertFalse(controller.get().getBooleanToggles().containsKey("mode"),
                        "select options must not become checkboxes");

                fast.doClick();
                verify(sessionRef.get()).setSessionConfigOption("s1", "fast", false);
                verify(sessionRef.get(), never()).setSessionConfigOption("s1", "fast", "true");
            } finally {
                closeStaticMocks();
            }
        });
    }

    @Test
    void serverUpdateChangesToggleStateWithoutSending() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(options(true));
        });

        SwingUtilities.invokeAndWait(() -> controller.get().updateConfigControls(options(false)));

        SwingUtilities.invokeAndWait(() -> {
            try {
                JCheckBox fast = controller.get().getBooleanToggles().get("fast");
                assertNotNull(fast);
                assertFalse(fast.isSelected(), "server currentValue false must uncheck the toggle");
            } finally {
                closeStaticMocks();
            }
        });
    }

    @Test
    void sendCurrentSelectionsIncludesBooleanValues() throws Exception {
        List<SessionConfigOption> opts = options(true);
        SwingUtilities.invokeAndWait(() -> {
            ConfigPanelController panel = newPanel();
            controller.set(panel);
            panel.updateConfigControls(opts);
        });

        SwingUtilities.invokeAndWait(() -> {
            try {
                controller.get().sendCurrentSelections("s1", opts);
                verify(sessionRef.get()).setSessionConfigOption(eq("s1"), eq("fast"), eq(true));
                verify(sessionRef.get(), never()).setSessionConfigOption(eq("s1"), eq("fast"), eq("true"));
            } finally {
                closeStaticMocks();
            }
        });
    }

    private ConfigPanelController newPanel() {
        platformBridgeMock = Mockito.mockStatic(PlatformBridge.class);
        themeManagerMock = Mockito.mockStatic(ThemeManager.class);
        pluginSettingsMock = Mockito.mockStatic(PluginSettings.class);

        SessionControl session = mock(SessionControl.class);
        when(session.getCurrentSessionId()).thenReturn("s1");
        when(session.setSessionConfigOption(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(session.setSessionConfigOption(anyString(), anyString(), anyBoolean()))
                .thenReturn(CompletableFuture.completedFuture(null));
        sessionRef.set(session);

        ProcessControl processControl = mock(ProcessControl.class);
        when(processControl.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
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
    }
}
