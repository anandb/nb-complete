package github.anandb.netbeans.ui.components.options;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

import java.awt.Component;
import java.awt.Insets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pending-restart bar stays hidden until a restart-scoped preference differs from
 * its effective value, then names the first pending item and how many more there are.
 */
class PendingRestartBarTest {

    @Test
    void constructorBuildsHiddenBarWithThemeColors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> ignored = Mockito.mockStatic(PluginSettings.class)) {
                PendingRestartBar pending = new PendingRestartBar();
                JPanel bar = pending.component();
                ColorTheme theme = ThemeManager.getCurrentTheme();

                assertFalse(bar.isVisible(), "bar starts hidden until refresh finds pending keys");
                assertTrue(bar.isOpaque());
                assertEquals(theme.sunkenBackground(), bar.getBackground());
                assertEquals(Component.LEFT_ALIGNMENT, bar.getAlignmentX());

                Insets insets = ((EmptyBorder) bar.getBorder()).getBorderInsets();
                assertEquals(6, insets.top);
                assertEquals(12, insets.left);
                assertEquals(6, insets.bottom);
                assertEquals(12, insets.right);

                assertEquals(2, bar.getComponentCount());
                JLabel title = (JLabel) bar.getComponent(0);
                JLabel body = (JLabel) bar.getComponent(1);
                assertEquals(Component.LEFT_ALIGNMENT, title.getAlignmentX());
                assertEquals(Component.LEFT_ALIGNMENT, body.getAlignmentX());
                assertEquals(UIUtils.msg("RST_Pending_Body"), body.getText());
                assertEquals(theme.mutedForeground(), body.getForeground());
                assertEquals(title.getFont().getSize() - 1, body.getFont().getSize());
            }
        });
    }

    @Test
    void strutIsAnEightPixelVerticalSpacer() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> ignored = Mockito.mockStatic(PluginSettings.class)) {
                Component strut = new PendingRestartBar().strut();

                assertEquals(8, strut.getPreferredSize().height);
            }
        });
    }

    @Test
    void refreshWithNoPendingKeysKeepsBarHidden() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> settings = Mockito.mockStatic(PluginSettings.class)) {
                settings.when(PluginSettings::getAllPendingRestartKeys).thenReturn(List.of());
                PendingRestartBar pending = new PendingRestartBar();

                pending.refresh();

                assertFalse(pending.component().isVisible());
                assertEquals("", ((JLabel) pending.component().getComponent(0)).getText());
            }
        });
    }

    @Test
    void refreshShowsEveryKnownItemLabel() throws Exception {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put(PreferenceKeys.ACP_EXECUTABLE_PATH, "RST_Item_Path");
        expected.put(PreferenceKeys.PROCESS_ARGUMENTS, "RST_Item_Args");
        expected.put(PreferenceKeys.USE_WSL, "RST_Item_Wsl");
        expected.put(PreferenceKeys.TOOLBAR_ICON_SIZE, "RST_Item_IconSize");
        expected.put(PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED, "RST_Item_ProjectSwitch");
        expected.put(PreferenceKeys.MCP_SERVER_ENABLED, "RST_Item_McpEnabled");
        expected.put(PreferenceKeys.MCP_SERVER_PORT, "RST_Item_McpPort");

        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> settings = Mockito.mockStatic(PluginSettings.class)) {
                PendingRestartBar pending = new PendingRestartBar();
                for (Map.Entry<String, String> entry : expected.entrySet()) {
                    settings.when(PluginSettings::getAllPendingRestartKeys)
                            .thenReturn(List.of(entry.getKey()));

                    pending.refresh();

                    assertTrue(pending.component().isVisible(), entry.getKey());
                    JLabel title = (JLabel) pending.component().getComponent(0);
                    assertEquals(UIUtils.msg("RST_Pending_Single", UIUtils.msg(entry.getValue())),
                            title.getText(), entry.getKey());
                }
            }
        });
    }

    @Test
    void unknownPendingKeyFallsBackToTheRawKey() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> settings = Mockito.mockStatic(PluginSettings.class)) {
                settings.when(PluginSettings::getAllPendingRestartKeys)
                        .thenReturn(List.of("unmapped.preference.key"));
                PendingRestartBar pending = new PendingRestartBar();

                pending.refresh();

                JLabel title = (JLabel) pending.component().getComponent(0);
                assertEquals(UIUtils.msg("RST_Pending_Single", "unmapped.preference.key"),
                        title.getText());
            }
        });
    }

    @Test
    void multiplePendingKeysCountTheRestAndFillTheAvailableWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> settings = Mockito.mockStatic(PluginSettings.class)) {
                settings.when(PluginSettings::getAllPendingRestartKeys).thenReturn(List.of(
                        PreferenceKeys.ACP_EXECUTABLE_PATH,
                        PreferenceKeys.PROCESS_ARGUMENTS,
                        PreferenceKeys.USE_WSL));
                PendingRestartBar pending = new PendingRestartBar();

                pending.refresh();

                JPanel bar = pending.component();
                JLabel title = (JLabel) bar.getComponent(0);
                assertEquals(UIUtils.msg("RST_Pending_Multiple", UIUtils.msg("RST_Item_Path"), 2),
                        title.getText());
                assertTrue(bar.isVisible());
                assertEquals(Integer.MAX_VALUE, bar.getMaximumSize().width);
                assertEquals(bar.getPreferredSize().height, bar.getMaximumSize().height);
            }
        });
    }

    @Test
    void refreshRevalidatesParentAndClearsWhenPendingResolves() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<PluginSettings> settings = Mockito.mockStatic(PluginSettings.class)) {
                settings.when(PluginSettings::getAllPendingRestartKeys)
                        .thenReturn(List.of(PreferenceKeys.MCP_SERVER_PORT));
                PendingRestartBar pending = new PendingRestartBar();
                AtomicInteger revalidated = new AtomicInteger();
                AtomicInteger repainted = new AtomicInteger();
                JPanel parent = new JPanel() {
                    @Override
                    public void revalidate() {
                        revalidated.incrementAndGet();
                        super.revalidate();
                    }

                    @Override
                    public void repaint() {
                        repainted.incrementAndGet();
                        super.repaint();
                    }
                };
                parent.add(pending.component());
                int revalidatedBefore = revalidated.get();
                int repaintedBefore = repainted.get();

                pending.refresh();

                assertTrue(pending.component().isVisible());
                assertTrue(revalidated.get() > revalidatedBefore, "refresh must revalidate the parent");
                assertTrue(repainted.get() > repaintedBefore, "refresh must repaint the parent");

                settings.when(PluginSettings::getAllPendingRestartKeys).thenReturn(List.of());
                int revalidatedShowing = revalidated.get();
                int repaintedShowing = repainted.get();
                pending.refresh();

                assertFalse(pending.component().isVisible(), "resolved pending keys hide the bar");
                assertTrue(revalidated.get() > revalidatedShowing,
                        "hiding refresh must revalidate the parent");
                assertTrue(repainted.get() > repaintedShowing,
                        "hiding refresh must repaint the parent");
            }
        });
    }
}
