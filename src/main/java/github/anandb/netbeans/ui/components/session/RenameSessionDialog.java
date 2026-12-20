package github.anandb.netbeans.ui.components.session;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyEvent;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import org.openide.util.NbBundle;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Modal rename prompt with a centered button row and a Suggest action that asks the
 * assistant for a title instead of using the text field.
 */
public final class RenameSessionDialog extends JDialog {

    public enum Choice { RENAME, SUGGEST, CANCEL }

    public record Result(Choice choice, String title) { }

    private Choice choice = Choice.CANCEL;
    private final JTextField titleField;

    private RenameSessionDialog(Window owner, String currentTitle) {
        super(owner, NbBundle.getMessage(UIBundle.class, "HINT_RenameSession"),
                ModalityType.APPLICATION_MODAL);
        setLayout(new BorderLayout());
        getRootPane().setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        titleField = new JTextField(currentTitle, 30);
        titleField.selectAll();

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.add(new JLabel(NbBundle.getMessage(UIBundle.class, "MSG_EnterTitle")),
                BorderLayout.NORTH);
        content.add(titleField, BorderLayout.CENTER);

        String suggestHint = NbBundle.getMessage(UIBundle.class, "HINT_SuggestTitle");
        JButton suggestButton = new JButton(
                NbBundle.getMessage(UIBundle.class, "BTN_SuggestTitle"),
                ThemeManager.getIcon("magic-wand.svg", 18));
        suggestButton.setToolTipText(suggestHint);
        suggestButton.getAccessibleContext().setAccessibleName(suggestHint);
        suggestButton.getAccessibleContext().setAccessibleDescription(suggestHint);
        ColorTheme theme = ThemeManager.getCurrentTheme();
        suggestButton.setBackground(theme.yellow());
        suggestButton.setForeground(Color.BLACK);
        suggestButton.setFont(suggestButton.getFont().deriveFont(Font.BOLD));
        suggestButton.addActionListener(evt -> {
            choice = Choice.SUGGEST;
            dispose();
        });

        JButton okButton = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_OK"));
        okButton.addActionListener(evt -> {
            choice = Choice.RENAME;
            dispose();
        });
        JButton cancelButton = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Cancel"));
        cancelButton.addActionListener(evt -> dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        buttons.add(suggestButton);
        buttons.add(okButton);
        buttons.add(cancelButton);
        content.add(buttons, BorderLayout.SOUTH);
        add(content, BorderLayout.CENTER);

        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(evt -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        pack();
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    public static Result prompt(Component parent, String currentTitle) {
        Window owner = parent != null ? SwingUtilities.getWindowAncestor(parent) : null;
        RenameSessionDialog dialog = new RenameSessionDialog(owner, currentTitle);
        dialog.setVisible(true);
        Result result = new Result(dialog.choice, dialog.titleField.getText());
        dialog.dispose();
        return result;
    }
}
