package github.anandb.netbeans.ui.components.coverage;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Window;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;

import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Modal filter dialog for the Code Coverage report: one textbox and Search/Clear buttons.
 * Search submits the entered text; Clear submits an empty filter. Closing the dialog
 * without either button leaves the persisted filter unchanged.
 */
final class CoverageFilterDialog extends JDialog {

    private static final long serialVersionUID = 1L;

    private final JTextField filterField = new JTextField(28);
    private boolean submitted;

    CoverageFilterDialog(Window owner, String initialFilter) {
        super(owner, UIUtils.msg("TITLE_CoverageFilter"), ModalityType.APPLICATION_MODAL);
        filterField.setText(initialFilter == null ? "" : initialFilter);
        filterField.setToolTipText(UIUtils.msg("TT_CoverageFilter"));

        JButton searchButton = new JButton(UIUtils.msg("BTN_CoverageFilterSearch"));
        searchButton.addActionListener(event -> submit());
        JButton clearButton = new JButton(UIUtils.msg("BTN_CoverageFilterClear"));
        clearButton.addActionListener(event -> {
            filterField.setText("");
            submit();
        });

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(searchButton);
        buttons.add(clearButton);

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(new EmptyBorder(10, 10, 10, 10));
        content.add(filterField, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        setContentPane(content);
        getRootPane().setDefaultButton(searchButton);
        pack();
        setLocationRelativeTo(owner);
    }

    private void submit() {
        submitted = true;
        dispose();
    }

    boolean isSubmitted() {
        return submitted;
    }

    String getFilterText() {
        return filterField.getText().trim();
    }

    JTextField filterField() {
        return filterField;
    }
}
