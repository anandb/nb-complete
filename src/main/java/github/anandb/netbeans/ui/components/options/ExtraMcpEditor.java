package github.anandb.netbeans.ui.components.options;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.openide.awt.NotificationDisplayer;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.McpServersStore;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Extra MCP servers page: the {@code mcp_over_acp.json} file lives in the user directory and
 * is edited in the main editor (via the Open in Editor button, seeded with commented
 * HTTP/STDIO examples on creation; common services insert via Alt+Insert code templates);
 * this page only shows its path,
 * the validity of the stored content, and that button. Failures are logged, never thrown.
 */
final class ExtraMcpEditor {

    private static final Logger LOG = Logger.from(ExtraMcpEditor.class);

    private static final RequestProcessor OPEN_RP = new RequestProcessor("beanbot-mcp-file", 1, true);

    private final JPanel panel;
    private JButton openInEditorButton;
    private JLabel pathLabel;
    private JLabel validationLabel;

    ExtraMcpEditor(Runnable onChange) {
        // onChange is kept for the call-site signature; with no embedded editor there is
        // no draft to mark dirty — the file is edited (and saved) in the main editor.
        JPanel section = buildPanel();
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(section, BorderLayout.NORTH);
        this.panel = wrapper;
        updateValidation();
    }

    private JPanel buildPanel() {
        JPanel mcpPanel = OptionsUiSupport.createSectionPanel("LBL_McpServersHeader");
        mcpPanel.setLayout(new GridBagLayout());

        JLabel extraMcpLabel = new JLabel(
                OptionsUiSupport.scopedLabel("LBL_ExtraMcpServers", Effect.NEW_SESSION));
        extraMcpLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ExtraMcpServers"));
        mcpPanel.add(extraMcpLabel, UIUtils.createGbc(0, 0, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(4, 12, 7, 5)));

        openInEditorButton = new JButton(UIUtils.msg("LBL_OpenMcpServersInEditor"));
        openInEditorButton.setToolTipText(McpServersStore.storeFile().toString());
        openInEditorButton.addActionListener(evt -> openInEditor());
        JPanel mcpButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        mcpButtons.setOpaque(false);
        mcpButtons.add(openInEditorButton);
        mcpPanel.add(mcpButtons, UIUtils.createGbc(1, 0, 0.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.EAST, new Insets(4, 0, 7, 12)));

        pathLabel = new JLabel();
        pathLabel.setFont(pathLabel.getFont().deriveFont(pathLabel.getFont().getSize() - 1f));
        mcpPanel.add(pathLabel, UIUtils.createGbc(0, 1, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 14, 7, 12)));

        validationLabel = new JLabel();
        validationLabel.setFont(validationLabel.getFont().deriveFont(validationLabel.getFont().getSize() - 1f));
        validationLabel.setIconTextGap(5);
        mcpPanel.add(validationLabel, UIUtils.createGbc(0, 2, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 14, 6, 12)));
        return mcpPanel;
    }

    JPanel component() {
        return panel;
    }

    JLabel validationLabel() {
        return validationLabel;
    }

    void load() {
        String path = McpServersStore.storeFile().toString();
        pathLabel.setText(path);
        pathLabel.setToolTipText(path);
        if (PluginSettings.isLocked(PreferenceKeys.MCP_SERVER_EXTRA)) {
            openInEditorButton.setEnabled(false);
            openInEditorButton.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
        } else {
            openInEditorButton.setEnabled(true);
            openInEditorButton.setToolTipText(path);
        }
        updateValidation();
    }

    /** The file is edited directly in the main editor; Options store has nothing to write. */
    void store() {
    }

    void refreshThemeAndValidation() {
        updateValidation();
    }

    /** Ensures {@code mcp_over_acp.json} exists (seeded with commented examples), then opens it. */
    private void openInEditor() {
        OPEN_RP.post(() -> {
            Path file;
            try {
                file = McpServersStore.ensureFileForEditor();
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Failed to create MCP servers file", ex);
                return;
            }
            SwingUtilities.invokeLater(() -> {
                try {
                    BehaviorSettingsPanel.openInEditor(file);
                } catch (Exception ex) {
                    LOG.log(Level.WARNING, "Failed to open MCP servers file in editor", ex);
                    warnOpenFailed(ex.getMessage());
                }
            });
        });
    }

    private void warnOpenFailed(String reason) {
        SwingUtilities.invokeLater(() -> {
            try {
                NotificationDisplayer.getDefault().notify(
                        UIUtils.msg("LBL_OpenMcpServersInEditor"),
                        NotificationDisplayer.Priority.LOW.getIcon(),
                        reason == null ? "" : reason, null,
                        NotificationDisplayer.Priority.LOW);
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Could not notify about MCP servers file open failure", ex);
            }
        });
    }

    /** Mirrors the stored-content validation so a broken file is visible in Settings. */
    private void updateValidation() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        boolean dark = SyntaxEditorTheme.isDarkSurface();
        Color validColor = dark ? new Color(0x81C784) : new Color(0x2E7D32);
        Color invalidColor = dark ? new Color(0xFCA5A5) : new Color(0x991B1B);
        try {
            int count = loadServerCountForValidation();
            if (count == 0) {
                validationLabel.setIcon(null);
                validationLabel.setText(UIUtils.msg("MSG_McpJsonEmpty"));
                validationLabel.setForeground(
                        SyntaxEditorTheme.uiColor("Label.disabledForeground", theme.mutedForeground()));
                validationLabel.setToolTipText(null);
                return;
            }
            validationLabel.setIcon(ThemeManager.getIcon("check.svg", 14));
            validationLabel.setText(UIUtils.msg(count == 1 ? "MSG_McpTomlValidOne" : "MSG_McpTomlValidMany", count));
            validationLabel.setForeground(validColor);
            validationLabel.setToolTipText(null);
        } catch (IllegalArgumentException | IOException e) {
            String reason = e.getMessage();
            String compact = reason == null ? "" : reason.replace('\n', ' ').trim();
            if (compact.length() > 90) {
                compact = compact.substring(0, 87) + "...";
            }
            validationLabel.setIcon(ThemeManager.getIcon("x.svg", 14));
            validationLabel.setText(UIUtils.msg("MSG_McpTomlInvalid", compact));
            validationLabel.setForeground(invalidColor);
            validationLabel.setToolTipText(reason);
        }
    }

    /**
     * Counts servers from the raw TOML file so a broken file surfaces as invalid here even
     * though the store's fail-safe load would fall back to an empty list for sessions.
     * Locked values live in preferences as JSON and are parsed as such.
     */
    private int loadServerCountForValidation() throws IOException {
        if (PluginSettings.isLocked(PreferenceKeys.MCP_SERVER_EXTRA)) {
            return ExtraMcpServers.parse(PluginSettings.getExtraMcpServers()).size();
        }
        Path file = McpServersStore.storeFile();
        if (Files.isRegularFile(file)) {
            return ExtraMcpServers.parseToml(Files.readString(file, StandardCharsets.UTF_8)).size();
        }
        return ExtraMcpServers.parse(PluginSettings.getExtraMcpServers()).size();
    }
}
