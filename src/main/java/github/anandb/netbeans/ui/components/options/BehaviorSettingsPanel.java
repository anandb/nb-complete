package github.anandb.netbeans.ui.components.options;

import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.openide.awt.NotificationDisplayer;
import org.openide.util.NbBundle;

import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

import java.util.logging.Level;

/**
 * Chat Behavior page: echo/combine toggles, scroll speed and the system preamble button.
 */
final class BehaviorSettingsPanel {

    private static final Logger LOG = Logger.from(BehaviorSettingsPanel.class);

    private final Runnable onChange;
    private final JPanel panel;
    private JCheckBox echoCheckbox;
    private JCheckBox combineCheckbox;
    private JComboBox<String> scrollSpeedCombo;
    private JButton editPreambleButton;
    private JCheckBox preambleEnabledCheckbox;
    private String preambleText;

    BehaviorSettingsPanel(Runnable onChange) {
        this.onChange = onChange;
        this.panel = buildPanel();
    }

    JPanel component() {
        return panel;
    }

    JComboBox<String> scrollSpeedCombo() {
        return scrollSpeedCombo;
    }

    JButton editPreambleButton() {
        return editPreambleButton;
    }

    private JPanel buildPanel() {
        JPanel behaviorPanel = OptionsUiSupport.createSectionPanel("LBL_BehaviorHeader");
        behaviorPanel.setLayout(new GridBagLayout());
        int row = 0;

        echoCheckbox = new JCheckBox();
        echoCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_EchoInput"));
        echoCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_EchoInput"));
        echoCheckbox.addActionListener(evt -> onChange.run());
        behaviorPanel.add(echoCheckbox, UIUtils.createGbc(0, row, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        // Scroll speed shares the first row's right-hand columns with the preamble
        // button below it, so it no longer splits the checkbox rhythm.
        JLabel scrollSpeedLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_ScrollSpeed"));
        scrollSpeedLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ScrollSpeed"));
        behaviorPanel.add(scrollSpeedLabel, UIUtils.createGbc(2, row, 0.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.EAST, new Insets(0, 0, 5, 5)));

        scrollSpeedCombo = new JComboBox<>(new String[]{
            NbBundle.getMessage(UIBundle.class, "LBL_ScrollSpeedSlow"),
            NbBundle.getMessage(UIBundle.class, "LBL_ScrollSpeedNormal"),
            NbBundle.getMessage(UIBundle.class, "LBL_ScrollSpeedFast"),
            NbBundle.getMessage(UIBundle.class, "LBL_ScrollSpeedFastest")
        });
        scrollSpeedCombo.setToolTipText(OptionsUiSupport.tooltip("TT_ScrollSpeed"));
        scrollSpeedCombo.addActionListener(evt -> onChange.run());
        scrollSpeedLabel.setLabelFor(scrollSpeedCombo);
        behaviorPanel.add(scrollSpeedCombo, UIUtils.createGbc(3, row, 0.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        combineCheckbox = new JCheckBox();
        combineCheckbox.setText(OptionsUiSupport.scopedLabel("LBL_CombineToolThought",
                Effect.SESSION_RELOAD));
        combineCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_CombineToolThought"));
        combineCheckbox.addActionListener(evt -> onChange.run());
        behaviorPanel.add(combineCheckbox, UIUtils.createGbc(0, ++row, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        editPreambleButton = new JButton();
        editPreambleButton.setIcon(ThemeManager.getIcon("pencil.svg", 16));
        editPreambleButton.setText(NbBundle.getMessage(UIBundle.class, "LBL_EditPreamble"));
        editPreambleButton.setToolTipText(OptionsUiSupport.tooltip("TT_PreambleEditor"));
        editPreambleButton.addActionListener(evt -> openPreambleDialog());
        // Match the dropdown to the preamble button so the right-hand column reads as
        // one block: both controls then share the same left and right edges.
        scrollSpeedCombo.setPreferredSize(new Dimension(
                editPreambleButton.getPreferredSize().width,
                scrollSpeedCombo.getPreferredSize().height));

        preambleEnabledCheckbox = new JCheckBox();
        preambleEnabledCheckbox.setText(OptionsUiSupport.scopedLabel("LBL_PreambleEnabled",
                Effect.NEW_SESSION));
        preambleEnabledCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_PreambleEnabled"));
        preambleEnabledCheckbox.addActionListener(evt -> {
            editPreambleButton.setEnabled(preambleEnabledCheckbox.isSelected());
            onChange.run();
        });
        behaviorPanel.add(preambleEnabledCheckbox, UIUtils.createGbc(0, ++row, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));
        behaviorPanel.add(editPreambleButton, UIUtils.createGbc(3, row, 0.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));
        return behaviorPanel;
    }

    void load() {
        preambleText = PluginSettings.getPreamble();
        echoCheckbox.setSelected(PluginSettings.isEchoUserInput());
        combineCheckbox.setSelected(PluginSettings.isCombineToolThoughtEnabled());
        scrollSpeedCombo.setSelectedIndex(scrollSpeedIndex(PluginSettings.getChatScrollSpeed()));
        preambleEnabledCheckbox.setSelected(PluginSettings.isPreambleEnabled());
        editPreambleButton.setEnabled(preambleEnabledCheckbox.isSelected());
    }

    void store() {
        if (PluginSettings.isPreambleTooLong(preambleText)) {
            // One preference value is capped at 8192 chars. Keep the previously
            // stored preamble and explain, instead of letting put() throw out of store().
            warnPreambleTooLong(preambleText.length());
        } else {
            PluginSettings.setPreamble(preambleText);
        }
        PluginSettings.setPreambleEnabled(preambleEnabledCheckbox.isSelected());
        PluginSettings.setEchoUserInput(echoCheckbox.isSelected());
        PluginSettings.setCombineToolThoughtEnabled(combineCheckbox.isSelected());
        int[] speedOptions = PluginSettings.getChatScrollSpeedOptions();
        int speedIndex = Math.max(0, Math.min(scrollSpeedCombo.getSelectedIndex(),
                speedOptions.length - 1));
        if (speedOptions[speedIndex] != PluginSettings.getChatScrollSpeed()) {
            PluginSettings.setChatScrollSpeed(speedOptions[speedIndex]);
        }
    }

    private void openPreambleDialog() {
        Window owner = SwingUtilities.getWindowAncestor(panel);
        PreambleDialog dialog = new PreambleDialog(owner, preambleText);
        dialog.setVisible(true);
        if (dialog.isConfirmed()) {
            preambleText = dialog.getPreambleText();
            onChange.run();
        }
    }

    /** Maps a stored chat scroll speed to its combo index; Normal (1) when unknown. */
    private static int scrollSpeedIndex(int speed) {
        int[] options = PluginSettings.getChatScrollSpeedOptions();
        for (int i = 0; i < options.length; i++) {
            if (options[i] == speed) {
                return i;
            }
        }
        return 1;
    }

    /**
     * Tells the user why the edited preamble was not stored. Non-modal on purpose:
     * the rest of the Options save still applies, and the previous preamble is kept.
     */
    private void warnPreambleTooLong(int length) {
        String title = NbBundle.getMessage(UIBundle.class, "LBL_PreambleTooLong");
        String message = NbBundle.getMessage(UIBundle.class, "MSG_PreambleTooLong",
                length, PluginSettings.MAX_PREAMBLE_LENGTH);
        LOG.log(Level.WARNING, "Session preamble not saved: {0} characters", length);
        SwingUtilities.invokeLater(() -> NotificationDisplayer.getDefault().notify(
                title, NotificationDisplayer.Priority.LOW.getIcon(), message, null,
                NotificationDisplayer.Priority.LOW));
    }
}
