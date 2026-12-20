package github.anandb.netbeans.ui.components.options;

import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.Insets;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.TitledBorder;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Shared label, tooltip, section and action-row helpers for the ACP options pages.
 */
final class OptionsUiSupport {

    private OptionsUiSupport() {
    }

    static JPanel createSectionPanel(String headerKey) {
        JPanel panel = new JPanel();
        TitledBorder border = BorderFactory.createTitledBorder(
                BorderFactory.createEtchedBorder(),
                NbBundle.getMessage(UIBundle.class, headerKey),
                TitledBorder.LEADING,
                TitledBorder.TOP,
                panel.getFont().deriveFont(Font.BOLD),
                ThemeManager.getCurrentTheme().foreground());
        panel.setBorder(border);
        return panel;
    }

    static JLabel caption(String key) {
        return new JLabel(NbBundle.getMessage(UIBundle.class, key));
    }

    /** Bundle-backed tooltip, wrapped so long hints stay readable. */
    static String tooltip(String key) {
        return UIUtils.wrapTooltip(NbBundle.getMessage(UIBundle.class, key));
    }

    /**
     * Permanent footnote marker for an option whose value the running IDE only reads at
     * startup (or at session creation). One character, appended to the control's own text
     * so it is part of the accessible name and mirrors under RTL; {@link #createScopeLegendIcon}
     * explains the markers in its tooltip.
     */
    static String scopeSuffix(Effect effect) {
        return switch (effect) {
            case IDE_RESTART -> NbBundle.getMessage(UIBundle.class, "SCOPE_Restart");
            case NEW_SESSION -> NbBundle.getMessage(UIBundle.class, "SCOPE_NewSession");
            case SESSION_RELOAD -> NbBundle.getMessage(UIBundle.class, "SCOPE_SessionReload");
            case IMMEDIATE -> "";
        };
    }

    /** Info icon whose tooltip explains the footnote markers appended by {@link #scopedLabel}. */
    static JLabel createScopeLegendIcon() {
        String legend = NbBundle.getMessage(UIBundle.class, "SCOPE_Legend");
        JLabel icon = new JLabel(ThemeManager.getIcon("info.svg", 14));
        icon.setToolTipText(UIUtils.wrapTooltip(legend));
        icon.getAccessibleContext().setAccessibleName(legend);
        return icon;
    }

    /** Bundle label plus its permanent scope marker. */
    static String scopedLabel(String key, Effect effect) {
        return NbBundle.getMessage(UIBundle.class, key) + scopeSuffix(effect);
    }

    static JCheckBox addCheckBox(JPanel panel, int row, String label, String tooltipKey,
            Runnable onChange) {
        JCheckBox box = UIUtils.createCheckBox(label, tooltip(tooltipKey), onChange);
        panel.add(box, UIUtils.createGbc(0, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));
        return box;
    }

    static JCheckBox addActionToggle(JPanel panel, int row, String labelKey, String tooltipKey,
            Runnable onChange) {
        return addCheckBox(panel, row, NbBundle.getMessage(UIBundle.class, labelKey), tooltipKey, onChange);
    }
}
