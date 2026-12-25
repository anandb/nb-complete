package github.anandb.netbeans.ui.components.diffviewer;

import github.anandb.netbeans.ui.common.UIUtils;

import java.awt.Component;
import java.awt.event.ActionEvent;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.Preferences;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openide.nodes.Node;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies {@link StashDiffAction} toolbar enablement, fallback opening of the
 * Git Repository Browser when no stash is selected, and stash node detection.
 */
class StashDiffActionTest {

    private MockedStatic<PluginSettings> settingsMock;

    @AfterEach
    void tearDown() {
        if (settingsMock != null) {
            settingsMock.close();
            settingsMock = null;
        }
    }

    private void mockStashDiffEnabled(boolean enabled) {
        settingsMock = mockStatic(PluginSettings.class);
        settingsMock.when(PluginSettings::isStashDiffEnabled).thenReturn(enabled);
        settingsMock.when(PluginSettings::getToolbarIconSize).thenReturn(16);
    }

    @Test
    void opensGitRepositoriesWhenNoStashSelected() {
        mockStashDiffEnabled(true);
        AtomicInteger openCalls = new AtomicInteger();
        StashDiffAction action = new StashDiffAction(() -> null, openCalls::incrementAndGet);

        action.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "click"));

        assertEquals(1, openCalls.get());
    }

    @Test
    void doesNothingWhenFeatureDisabled() {
        mockStashDiffEnabled(false);
        AtomicInteger openCalls = new AtomicInteger();
        StashDiffAction action = new StashDiffAction(() -> null, openCalls::incrementAndGet);

        action.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "click"));

        assertEquals(0, openCalls.get());
    }

    @Test
    void openGitRepositoriesOpensAndActivatesClosedWindow() {
        WindowManager wm = mock(WindowManager.class);
        TopComponent tc = mock(TopComponent.class);
        when(wm.findTopComponent("GitRepositories")).thenReturn(tc);
        when(tc.isOpened()).thenReturn(false);

        StashDiffAction.openGitRepositories(wm);

        verify(tc).open();
        verify(tc).requestActive();
    }

    @Test
    void openGitRepositoriesActivatesAlreadyOpenWindowWithoutReopening() {
        WindowManager wm = mock(WindowManager.class);
        TopComponent tc = mock(TopComponent.class);
        when(wm.findTopComponent("GitRepositories")).thenReturn(tc);
        when(tc.isOpened()).thenReturn(true);

        StashDiffAction.openGitRepositories(wm);

        verify(tc, never()).open();
        verify(tc).requestActive();
    }

    @Test
    void openGitRepositoriesHandlesMissingWindow() {
        WindowManager wm = mock(WindowManager.class);
        when(wm.findTopComponent("GitRepositories")).thenReturn(null);

        assertDoesNotThrow(() -> StashDiffAction.openGitRepositories(wm));
    }

    @Test
    void toolbarButtonIsEnabledEvenWhenGitRepositoriesIsClosedAndOpensItOnClick() throws Exception {
        AtomicInteger openCalls = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> mocked = mockStatic(PluginSettings.class)) {
                mocked.when(PluginSettings::isStashDiffEnabled).thenReturn(true);
                mocked.when(PluginSettings::getToolbarIconSize).thenReturn(16);
                StashDiffAction action = new StashDiffAction(() -> null, openCalls::incrementAndGet);

                Component presenter = action.getToolbarPresenter();
                JButton button = assertInstanceOf(JButton.class, presenter);

                assertTrue(button.isVisible());
                assertTrue(button.isEnabled());
                assertTrue(action.isEnabled());
                assertEquals(UIUtils.msg("CTL_StashDiffAction_Tip"),
                        button.getToolTipText());

                button.doClick();
                assertEquals(1, openCalls.get());
            }
        });
    }

    @Test
    void toolbarButtonHiddenWhenFeatureDisabled() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> mocked = mockStatic(PluginSettings.class)) {
                mocked.when(PluginSettings::isStashDiffEnabled).thenReturn(false);
                mocked.when(PluginSettings::getToolbarIconSize).thenReturn(16);
                StashDiffAction action = new StashDiffAction(() -> null, () -> {});

                JButton button = assertInstanceOf(JButton.class, action.getToolbarPresenter());

                assertFalse(button.isVisible());
                assertFalse(button.isEnabled());
                assertFalse(action.isEnabled());
                assertEquals(UIUtils.msg("CTL_StashDiffAction_DisabledTip"),
                        button.getToolTipText());
            }
        });
    }

    @Test
    void toolbarButtonTogglesVisibilityOnPreferenceChange() throws Exception {
        boolean original = PluginSettings.isStashDiffEnabled();
        try {
            PluginSettings.setStashDiffEnabled(true);
            StashDiffAction action = new StashDiffAction(() -> null, () -> {});
            Component[] presenter = new Component[1];
            SwingUtilities.invokeAndWait(() -> presenter[0] = action.getToolbarPresenter());
            StashDiffAction.ToolbarButton button = assertInstanceOf(
                    StashDiffAction.ToolbarButton.class, presenter[0]);
            assertTrue(button.isVisible());
            assertTrue(button.isEnabled());

            PluginSettings.setStashDiffEnabled(false);
            SwingUtilities.invokeAndWait(() -> button.preferenceChanged(
                    new PreferenceChangeEvent(Preferences.userRoot(),
                            PreferenceKeys.ACTIONS_STASH_DIFF, "false")));
            SwingUtilities.invokeAndWait(() -> { });
            assertFalse(button.isVisible());
            assertFalse(button.isEnabled());

            PluginSettings.setStashDiffEnabled(true);
            SwingUtilities.invokeAndWait(() -> button.preferenceChanged(
                    new PreferenceChangeEvent(Preferences.userRoot(),
                            PreferenceKeys.ACTIONS_STASH_DIFF, "true")));
            SwingUtilities.invokeAndWait(() -> { });
            assertTrue(button.isVisible());
            assertTrue(button.isEnabled());
        } finally {
            PluginSettings.setStashDiffEnabled(original);
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    @Test
    void findSelectedStashNodeMatchesOnlyStashRefs() {
        assertNull(StashDiffAction.findSelectedStashNode(Lookup.EMPTY));

        Node branchNode = mock(Node.class);
        when(branchNode.getDisplayName()).thenReturn("main");
        assertNull(StashDiffAction.findSelectedStashNode(Lookups.singleton(branchNode)));

        Node stashNode = mock(Node.class);
        when(stashNode.getDisplayName()).thenReturn("stash@{0}: WIP on main");
        assertSame(stashNode, StashDiffAction.findSelectedStashNode(Lookups.singleton(stashNode)));
    }
}
