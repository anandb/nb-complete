package github.anandb.netbeans.ui.components.gotofile;


import java.awt.Component;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.Preferences;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link GoToFileAction} hides its BeanBot toolbar button while Quick Jump is disabled
 * and restores it when re-enabled.
 */
class GoToFileActionTest {

    private boolean original;

    @BeforeEach
    void rememberSetting() {
        original = PluginSettings.isQuickJumpEnabled();
    }

    @AfterEach
    void restoreSetting() throws Exception {
        PluginSettings.setQuickJumpEnabled(original);
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test
    void toolbarButtonStartsHiddenWhenDisabled() throws Exception {
        PluginSettings.setQuickJumpEnabled(false);
        GoToFileAction action = new GoToFileAction();

        Component[] presenter = new Component[1];
        SwingUtilities.invokeAndWait(() -> presenter[0] = action.getToolbarPresenter());
        GoToFileAction.ToolbarButton button = assertInstanceOf(
                GoToFileAction.ToolbarButton.class, presenter[0]);

        assertFalse(button.isVisible());
        assertFalse(button.isEnabled());
        assertFalse(action.isEnabled());
    }

    @Test
    void toolbarButtonHidesAndShowsOnPreferenceChange() throws Exception {
        PluginSettings.setQuickJumpEnabled(true);
        GoToFileAction action = new GoToFileAction();
        Component[] presenter = new Component[1];
        SwingUtilities.invokeAndWait(() -> presenter[0] = action.getToolbarPresenter());
        GoToFileAction.ToolbarButton button = assertInstanceOf(
                GoToFileAction.ToolbarButton.class, presenter[0]);

        assertTrue(button.isVisible());
        assertTrue(button.isEnabled());

        PluginSettings.setQuickJumpEnabled(false);
        SwingUtilities.invokeAndWait(() -> button.preferenceChanged(
                new PreferenceChangeEvent(Preferences.userRoot(),
                        PreferenceKeys.ACTIONS_QUICK_JUMP, "false")));
        SwingUtilities.invokeAndWait(() -> { });
        assertFalse(button.isVisible());
        assertFalse(button.isEnabled());

        PluginSettings.setQuickJumpEnabled(true);
        SwingUtilities.invokeAndWait(() -> button.preferenceChanged(
                new PreferenceChangeEvent(Preferences.userRoot(),
                        PreferenceKeys.ACTIONS_QUICK_JUMP, "true")));
        SwingUtilities.invokeAndWait(() -> { });
        assertTrue(button.isVisible());
        assertTrue(button.isEnabled());
    }

    @Test
    void unrelatedPreferenceKeyDoesNotToggleButton() throws Exception {
        PluginSettings.setQuickJumpEnabled(true);
        GoToFileAction action = new GoToFileAction();
        Component[] presenter = new Component[1];
        SwingUtilities.invokeAndWait(() -> presenter[0] = action.getToolbarPresenter());
        GoToFileAction.ToolbarButton button = assertInstanceOf(
                GoToFileAction.ToolbarButton.class, presenter[0]);

        PluginSettings.setQuickJumpEnabled(false);
        SwingUtilities.invokeAndWait(() -> button.preferenceChanged(
                new PreferenceChangeEvent(Preferences.userRoot(), "some.other.key", "false")));
        SwingUtilities.invokeAndWait(() -> { });
        assertTrue(button.isVisible(), "unrelated key must not refresh the button");
    }
}
