package github.anandb.netbeans.ui.components.options;

import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Limits and timing page: idle timeout, message cap and process warm-up wait.
 */
final class LimitsSettingsPanel {

    private final Runnable onChange;
    private final JPanel panel;
    private JSpinner idleTimeoutSpinner;
    private JSpinner maxMessagesSpinner;
    private JSpinner processWarmupSpinner;

    LimitsSettingsPanel(Runnable onChange) {
        this.onChange = onChange;
        this.panel = buildPanel();
    }

    JPanel component() {
        return panel;
    }

    private JPanel buildPanel() {
        JPanel limitsPanel = OptionsUiSupport.createSectionPanel("LBL_LimitsHeader");
        limitsPanel.setLayout(new GridBagLayout());
        int row = 0;

        JLabel idleTimeoutLabel = UIUtils.createLabel(
                NbBundle.getMessage(UIBundle.class, "LBL_SessionIdleTimeout"),
                OptionsUiSupport.tooltip("TT_SessionIdleTimeout"));
        limitsPanel.add(idleTimeoutLabel, UIUtils.createGbc(0, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));
        SpinnerNumberModel spinnerModel = new SpinnerNumberModel(600, 0, 3600, 5);
        idleTimeoutSpinner = new JSpinner(spinnerModel);
        ((JSpinner.DefaultEditor) idleTimeoutSpinner.getEditor()).getTextField().setColumns(4);
        idleTimeoutSpinner.setToolTipText(OptionsUiSupport.tooltip("TT_SessionIdleTimeout"));
        idleTimeoutSpinner.addChangeListener(evt -> onChange.run());
        limitsPanel.add(idleTimeoutSpinner, UIUtils.createGbc(3, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        JLabel maxMessagesLabel = UIUtils.createLabel(
                NbBundle.getMessage(UIBundle.class, "LBL_MaxMessages"),
                OptionsUiSupport.tooltip("TT_MaxMessages"));
        limitsPanel.add(maxMessagesLabel, UIUtils.createGbc(0, ++row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));
        SpinnerNumberModel maxMessagesModel = new SpinnerNumberModel(25, 10, 200, 5);
        maxMessagesSpinner = new JSpinner(maxMessagesModel);
        ((JSpinner.DefaultEditor) maxMessagesSpinner.getEditor()).getTextField().setColumns(4);
        maxMessagesSpinner.setToolTipText(OptionsUiSupport.tooltip("TT_MaxMessages"));
        maxMessagesSpinner.addChangeListener(evt -> onChange.run());
        limitsPanel.add(maxMessagesSpinner, UIUtils.createGbc(3, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        JLabel processWarmupLabel = UIUtils.createLabel(
                NbBundle.getMessage(UIBundle.class, "LBL_ProcessWarmup"),
                OptionsUiSupport.tooltip("TT_ProcessWarmup"));
        limitsPanel.add(processWarmupLabel, UIUtils.createGbc(0, ++row, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));
        SpinnerNumberModel processWarmupModel = new SpinnerNumberModel(5, 0, 600, 1);
        processWarmupSpinner = new JSpinner(processWarmupModel);
        ((JSpinner.DefaultEditor) processWarmupSpinner.getEditor()).getTextField().setColumns(4);
        processWarmupSpinner.setToolTipText(OptionsUiSupport.tooltip("TT_ProcessWarmup"));
        processWarmupSpinner.addChangeListener(evt -> onChange.run());
        processWarmupLabel.setLabelFor(processWarmupSpinner);
        limitsPanel.add(processWarmupSpinner, UIUtils.createGbc(3, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        // Equal widths keep the three right-aligned spinners on one vertical edge.
        int limitsSpinnerWidth = Math.max(idleTimeoutSpinner.getPreferredSize().width,
                Math.max(maxMessagesSpinner.getPreferredSize().width,
                        processWarmupSpinner.getPreferredSize().width));
        for (JSpinner spinner : new JSpinner[]{
                idleTimeoutSpinner, maxMessagesSpinner, processWarmupSpinner}) {
            spinner.setPreferredSize(new Dimension(limitsSpinnerWidth,
                    spinner.getPreferredSize().height));
        }
        return limitsPanel;
    }

    void load() {
        idleTimeoutSpinner.setValue(PluginSettings.getSessionIdleTimeout());
        maxMessagesSpinner.setValue(PluginSettings.getMaxMessages());
        processWarmupSpinner.setValue(PluginSettings.getProcessWarmupSeconds());
    }

    void store() {
        PluginSettings.setSessionIdleTimeout((Integer) idleTimeoutSpinner.getValue());
        PluginSettings.setMaxMessages((Integer) maxMessagesSpinner.getValue());
        PluginSettings.setProcessWarmupSeconds((Integer) processWarmupSpinner.getValue());
    }
}
