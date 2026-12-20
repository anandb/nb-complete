package github.anandb.netbeans.ui.components.options;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import org.netbeans.api.editor.mimelookup.MimeLookup;
import org.netbeans.api.editor.mimelookup.MimePath;
import org.netbeans.api.editor.settings.SimpleValueNames;
import org.openide.util.NbBundle;

import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;

import java.util.prefs.Preferences;

/**
 * General System and Experimental pages: updates, MCP server toggle/port, line-height,
 * file access, run-command policy and the restart-scoped experiment switches.
 */
final class GeneralSettingsPanel {

    private final Runnable onChange;
    private final JPanel generalPage;
    private final JPanel experimentalPage;
    private JCheckBox checkForUpdatesCheckbox;
    private JCheckBox mcpServerCheckbox;
    private JSpinner mcpPortSpinner;
    private JSpinner lineHeightCorrectionSpinner;
    private JComboBox<AcpFsPolicy> fsPolicyCombo;
    private JButton runCommandPolicyButton;
    private JCheckBox projectSwitchRestartCheckbox;
    private JCheckBox autoBackupChangesCheckbox;
    private String runCommandAllowlist = "";
    private String runCommandDenylist = "";
    private boolean loadedMcpServerEnabled;
    private int loadedMcpServerPort;
    private boolean loadedProjectSwitchRestart;

    GeneralSettingsPanel(Runnable onChange) {
        this.onChange = onChange;
        this.generalPage = buildGeneralPanel();
        this.experimentalPage = buildExperimentalPanel();
    }

    JPanel generalComponent() {
        return generalPage;
    }

    JPanel experimentalComponent() {
        return experimentalPage;
    }

    JCheckBox mcpServerCheckbox() {
        return mcpServerCheckbox;
    }

    private JPanel buildGeneralPanel() {
        JPanel systemPanel = OptionsUiSupport.createSectionPanel("LBL_GeneralHeader");
        systemPanel.setLayout(new GridBagLayout());

        checkForUpdatesCheckbox = new JCheckBox();
        checkForUpdatesCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_CheckForUpdates"));
        checkForUpdatesCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_CheckForUpdates"));
        checkForUpdatesCheckbox.addActionListener(evt -> onChange.run());
        systemPanel.add(checkForUpdatesCheckbox, UIUtils.createGbc(0, 0, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        mcpServerCheckbox = new JCheckBox();
        mcpServerCheckbox.setText(OptionsUiSupport.scopedLabel("LBL_EnableMcpServers",
                Effect.IDE_RESTART));
        mcpServerCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_EnableMcpServers"));
        mcpServerCheckbox.addActionListener(evt -> onChange.run());
        systemPanel.add(mcpServerCheckbox, UIUtils.createGbc(0, 1, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        JLabel mcpPortLabel = new JLabel(OptionsUiSupport.scopedLabel("LBL_McpServerPort",
                Effect.IDE_RESTART));
        mcpPortLabel.setToolTipText(OptionsUiSupport.tooltip("TT_McpServerPort"));
        systemPanel.add(mcpPortLabel, UIUtils.createGbc(2, 1, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 15, 5, 5)));
        SpinnerNumberModel mcpPortModel = new SpinnerNumberModel(0, 0, 65535, 1);
        mcpPortSpinner = new JSpinner(mcpPortModel);
        mcpPortSpinner.setToolTipText(OptionsUiSupport.tooltip("TT_McpServerPort"));
        ((JSpinner.DefaultEditor) mcpPortSpinner.getEditor()).getTextField().setColumns(6);
        mcpPortSpinner.addChangeListener(evt -> onChange.run());
        systemPanel.add(mcpPortSpinner, UIUtils.createGbc(3, 1, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        JLabel lineHeightLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_LineHeightCorrection"));
        lineHeightLabel.setToolTipText(OptionsUiSupport.tooltip("TT_LineHeightCorrection"));
        systemPanel.add(lineHeightLabel, UIUtils.createGbc(2, 0, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 15, 5, 5)));

        SpinnerNumberModel lineHeightModel = new SpinnerNumberModel(1.0d, 0.5d, 3.0d, 0.1d);
        lineHeightCorrectionSpinner = new JSpinner(lineHeightModel);
        lineHeightCorrectionSpinner.setToolTipText(OptionsUiSupport.tooltip("TT_LineHeightCorrection"));
        ((JSpinner.DefaultEditor) lineHeightCorrectionSpinner.getEditor()).getTextField().setColumns(6);
        lineHeightCorrectionSpinner.addChangeListener(evt -> onChange.run());
        systemPanel.add(lineHeightCorrectionSpinner, UIUtils.createGbc(3, 0, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        JLabel fsLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_FsLabel"));
        fsLabel.setToolTipText(OptionsUiSupport.tooltip("TT_FsNote"));
        systemPanel.add(fsLabel, UIUtils.createGbc(2, 2, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 15, 5, 5)));

        fsPolicyCombo = new JComboBox<>(AcpFsPolicy.values());
        fsPolicyCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                setText(value instanceof AcpFsPolicy policy ? fsPolicyLabel(policy) : "");
                return this;
            }
        });
        fsPolicyCombo.setPrototypeDisplayValue(AcpFsPolicy.READ_ANY_WRITE_PROJECT);
        fsPolicyCombo.addActionListener(evt -> {
            updateFsPolicyTooltip();
            onChange.run();
        });
        systemPanel.add(fsPolicyCombo, UIUtils.createGbc(3, 2, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 0, 12)));

        runCommandPolicyButton = new JButton(
                NbBundle.getMessage(UIBundle.class, "LBL_RunCommandPolicy"));
        runCommandPolicyButton.setToolTipText(OptionsUiSupport.tooltip("TT_RunCommandPolicy"));
        runCommandPolicyButton.addActionListener(evt -> editRunCommandPolicy());
        systemPanel.add(runCommandPolicyButton, UIUtils.createGbc(3, 3, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.NORTHEAST, new Insets(4, 0, 5, 12)));

        // One width for the right-hand controls: the two spinners match the
        // ACP file-access dropdown instead of rendering as narrow boxes.
        int rightColumnWidth = fsPolicyCombo.getPreferredSize().width;
        for (JSpinner spinner : new JSpinner[]{lineHeightCorrectionSpinner, mcpPortSpinner}) {
            Dimension spinnerSize = spinner.getPreferredSize();
            spinner.setPreferredSize(new Dimension(rightColumnWidth, spinnerSize.height));
        }
        Dimension whitelistSize = runCommandPolicyButton.getPreferredSize();
        runCommandPolicyButton.setPreferredSize(
                new Dimension(rightColumnWidth, whitelistSize.height));
        return systemPanel;
    }

    private JPanel buildExperimentalPanel() {
        JPanel experimentalPanel = OptionsUiSupport.createSectionPanel("LBL_ExperimentalHeader");
        experimentalPanel.setLayout(new GridBagLayout());

        projectSwitchRestartCheckbox = new JCheckBox();
        projectSwitchRestartCheckbox.setText(
                OptionsUiSupport.scopedLabel("LBL_ProjectSwitchRestart", Effect.IDE_RESTART));
        // The hint is part of the tooltip: the checkbox no longer prints a paragraph under it.
        projectSwitchRestartCheckbox.setToolTipText(UIUtils.wrapTooltip(
                NbBundle.getMessage(UIBundle.class, "TT_ProjectSwitchRestart")));
        projectSwitchRestartCheckbox.addActionListener(evt -> onChange.run());
        experimentalPanel.add(projectSwitchRestartCheckbox, UIUtils.createGbc(0, 0, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 12)));

        autoBackupChangesCheckbox = new JCheckBox();
        autoBackupChangesCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_AutoBackupChanges"));
        autoBackupChangesCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_AutoBackupChanges"));
        autoBackupChangesCheckbox.addActionListener(evt -> onChange.run());
        experimentalPanel.add(autoBackupChangesCheckbox, UIUtils.createGbc(0, 1, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 12)));
        return experimentalPanel;
    }

    void load() {
        checkForUpdatesCheckbox.setSelected(PluginSettings.isCheckForUpdates());
        Preferences editorPrefs = MimeLookup.getLookup(MimePath.EMPTY).lookup(Preferences.class);
        // The model is Double-based; a Float here fails SpinnerNumberModel's Double.compareTo.
        lineHeightCorrectionSpinner.setValue(
                (double) editorPrefs.getFloat(SimpleValueNames.LINE_HEIGHT_CORRECTION, 1.0f));
        fsPolicyCombo.setSelectedItem(PluginSettings.getAcpFsPolicy());
        updateFsPolicyTooltip();
        runCommandAllowlist = PluginSettings.getRunCommandAllowlist();
        runCommandDenylist = PluginSettings.getRunCommandDenylist();
        updateRunCommandTooltip();
        projectSwitchRestartCheckbox.setSelected(PluginSettings.isProjectSwitchRestartConfigured());
        autoBackupChangesCheckbox.setSelected(PluginSettings.isAutoBackupChanges());
        mcpServerCheckbox.setSelected(PluginSettings.isMcpServerEnabled());
        mcpPortSpinner.setValue(PluginSettings.getMcpServerPort());

        loadedMcpServerEnabled = mcpServerCheckbox.isSelected();
        loadedMcpServerPort = (Integer) mcpPortSpinner.getValue();
        loadedProjectSwitchRestart = projectSwitchRestartCheckbox.isSelected();
    }

    void store() {
        PluginSettings.setAutoBackupChanges(autoBackupChangesCheckbox.isSelected());
        PluginSettings.setCheckForUpdates(checkForUpdatesCheckbox.isSelected());
        Preferences editorPrefs = MimeLookup.getLookup(MimePath.EMPTY).lookup(Preferences.class);
        editorPrefs.putFloat(SimpleValueNames.LINE_HEIGHT_CORRECTION,
                ((Number) lineHeightCorrectionSpinner.getValue()).floatValue());
        PluginSettings.setAcpFsPolicy((AcpFsPolicy) fsPolicyCombo.getSelectedItem());
        PluginSettings.setRunCommandAllowlist(runCommandAllowlist);
        PluginSettings.setRunCommandDenylist(runCommandDenylist);
        boolean projectSwitchToSave = projectSwitchRestartCheckbox.isSelected();
        if (projectSwitchToSave != loadedProjectSwitchRestart) {
            PluginSettings.setProjectSwitchRestartEnabled(projectSwitchToSave);
        }
        boolean mcpEnabledToSave = mcpServerCheckbox.isSelected();
        if (mcpEnabledToSave != loadedMcpServerEnabled) {
            PluginSettings.setMcpServerEnabled(mcpEnabledToSave);
        }
        int mcpPortToSave = (Integer) mcpPortSpinner.getValue();
        if (mcpPortToSave != loadedMcpServerPort) {
            PluginSettings.setMcpServerPort(mcpPortToSave);
        }
        loadedMcpServerEnabled = mcpEnabledToSave;
        loadedMcpServerPort = mcpPortToSave;
        loadedProjectSwitchRestart = projectSwitchToSave;
    }

    /** Short label for one file-access policy option. */
    private static String fsPolicyLabel(AcpFsPolicy policy) {
        String key = switch (policy) {
            case ALLOW -> "LBL_FsAllowShort";
            case READ_ANY_WRITE_PROJECT -> "LBL_FsReadExternalShort";
            case READ_ONLY -> "LBL_FsReadOnlyShort";
        };
        return NbBundle.getMessage(UIBundle.class, key);
    }

    /** Explains the selected policy in the combo's tooltip. */
    private void updateFsPolicyTooltip() {
        Object selected = fsPolicyCombo.getSelectedItem();
        if (selected instanceof AcpFsPolicy policy) {
            fsPolicyCombo.setToolTipText(OptionsUiSupport.tooltip("TT_Fs" + switch (policy) {
                case ALLOW -> "Allow";
                case READ_ANY_WRITE_PROJECT -> "ReadExternal";
                case READ_ONLY -> "ReadOnly";
            }));
        }
    }

    /** Opens the allow/deny editor; settings stay local until Options is applied. */
    private void editRunCommandPolicy() {
        RunCommandPolicyDialog.show(generalPage, runCommandAllowlist, runCommandDenylist)
                .ifPresent(result -> {
                    runCommandAllowlist = result.allowlist();
                    runCommandDenylist = result.denylist();
                    updateRunCommandTooltip();
                    onChange.run();
                });
    }

    /** Summarises the current run_command policy in the button tooltip. */
    private void updateRunCommandTooltip() {
        String summary = NbBundle.getMessage(UIBundle.class, "TT_RunCommandPolicy")
                + "\nAllowed: " + (runCommandAllowlist.isBlank() ? "(any)" : runCommandAllowlist)
                + "\nDenied: " + (runCommandDenylist.isBlank() ? "(none)" : runCommandDenylist);
        runCommandPolicyButton.setToolTipText(UIUtils.wrapTooltip(summary));
    }
}
