package github.anandb.netbeans.ui.components.options;

import java.awt.Component;
import java.awt.Dimension;
import java.util.List;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Builds and refreshes the transient "a restart is pending" bar above the settings pages.
 */
final class PendingRestartBar {

    private final JPanel bar = new JPanel();
    private final JLabel title = new JLabel();
    private final JLabel body = new JLabel(NbBundle.getMessage(UIBundle.class, "RST_Pending_Body"));

    PendingRestartBar() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        bar.setLayout(new BoxLayout(bar, BoxLayout.Y_AXIS));
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setOpaque(true);
        bar.setBackground(theme.sunkenBackground());
        bar.setBorder(new EmptyBorder(6, 12, 6, 12));

        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.setForeground(theme.mutedForeground());
        body.setFont(body.getFont().deriveFont(body.getFont().getSize() - 1f));

        bar.add(title);
        bar.add(body);
        bar.setVisible(false);
    }

    JPanel component() {
        return bar;
    }

    Component strut() {
        return Box.createVerticalStrut(8);
    }

    /** Recomputes pending restarts from stored vs effective values and updates the bar. */
    void refresh() {
        List<String> pending = PluginSettings.getAllPendingRestartKeys();
        boolean visible = !pending.isEmpty();
        if (visible) {
            title.setText(pendingBarText(pending));
            bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, bar.getPreferredSize().height));
        }
        bar.setVisible(visible);
        Component parent = bar.getParent();
        if (parent != null) {
            parent.revalidate();
            parent.repaint();
        }
    }

    private static String pendingBarText(List<String> keys) {
        String first = pendingItemLabel(keys.get(0));
        if (keys.size() == 1) {
            return NbBundle.getMessage(UIBundle.class, "RST_Pending_Single", first);
        }
        return NbBundle.getMessage(UIBundle.class, "RST_Pending_Multiple", first, keys.size() - 1);
    }

    /** Short display name for a restart-scoped preference inside the bar. */
    private static String pendingItemLabel(String key) {
        String bundleKey = switch (key) {
            case PreferenceKeys.ACP_EXECUTABLE_PATH -> "RST_Item_Path";
            case PreferenceKeys.PROCESS_ARGUMENTS -> "RST_Item_Args";
            case PreferenceKeys.USE_WSL -> "RST_Item_Wsl";
            case PreferenceKeys.TOOLBAR_ICON_SIZE -> "RST_Item_IconSize";
            case PreferenceKeys.PROJECT_SWITCH_RESTART_ENABLED -> "RST_Item_ProjectSwitch";
            case PreferenceKeys.MCP_SERVER_ENABLED -> "RST_Item_McpEnabled";
            case PreferenceKeys.MCP_SERVER_PORT -> "RST_Item_McpPort";
            default -> null;
        };
        return bundleKey == null ? key : NbBundle.getMessage(UIBundle.class, bundleKey);
    }
}
