package github.anandb.netbeans.ui.components.options;

import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.FlowLayout;
import java.awt.IllegalComponentStateException;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.Border;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.openide.util.NbBundle;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Modal dialog for editing the session preamble text.
 * Replaces the inline textarea that was previously embedded in the options panel.
 */
final class PreambleDialog extends JDialog {
    private static final long serialVersionUID = 1L;
    private static final Dimension TEXT_SIZE = new Dimension(500, 300);

    /** Wrap box for the copy tooltip. Swing's HTML view renders it wider than this
     *  number (roughly 1.3×), so 320 lands the popup near the 420px other tooltips use. */
    private static final int TOOLTIP_WIDTH_PX = 320;
    private final RSyntaxTextArea preambleArea;
    private final JButton copySystemButton;

    /** Shown above the copy button on hover; stays until the dialog closes. */
    private Popup copyTipPopup;
    private boolean confirmed;

    PreambleDialog(Window owner, String currentText) {
        super(owner, NbBundle.getMessage(UIBundle.class, "TITLE_PreambleDialog"), Dialog.ModalityType.APPLICATION_MODAL);
        this.confirmed = false;

        preambleArea = new RSyntaxTextArea(15, 50);
        preambleArea.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_MARKDOWN);
        preambleArea.setCodeFoldingEnabled(false);
        preambleArea.setHighlightCurrentLine(false);
        preambleArea.setAntiAliasingEnabled(true);
        preambleArea.setLineWrap(true);
        preambleArea.setWrapStyleWord(true);
        preambleArea.setTabSize(2);
        preambleArea.setText(currentText);
        preambleArea.discardAllEdits();

        RTextScrollPane scrollPane = new RTextScrollPane(preambleArea, true);
        scrollPane.setFoldIndicatorEnabled(false);
        scrollPane.setPreferredSize(TEXT_SIZE);
        scrollPane.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
        SyntaxEditorTheme.apply(preambleArea, scrollPane, UIUtils.chatFont());
        preambleArea.setCaretPosition(0);

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        copySystemButton = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_PreambleCopySystem"));
        // Standard tooltip is dismissed too quickly for the long text; a
        // persistent popup above the button replaces it (hidden on dialog
        // close or mouse exit).
        copySystemButton.setToolTipText(null);
        copySystemButton.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { showCopyTooltip(); }

            @Override public void mouseExited(MouseEvent e) { hideCopyTooltip(); }
        });
        copySystemButton.addActionListener(e -> copyConsolidatedPrompt());

        JButton resetButton = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_PreambleReset"));
        resetButton.addActionListener(e ->
                SyntaxAreaEdits.replaceAll(preambleArea, PluginSettings.getDefaultPreamble()));

        JButton clearButton = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_PreambleClear"));
        clearButton.addActionListener(e -> SyntaxAreaEdits.replaceAll(preambleArea, ""));

        JButton cancelButton = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Cancel"));
        cancelButton.addActionListener(e -> dispose());

        JButton okButton = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Ok"));
        okButton.addActionListener(e -> {
            confirmed = true;
            dispose();
        });

        buttonPanel.add(copySystemButton);
        buttonPanel.add(resetButton);
        buttonPanel.add(clearButton);
        buttonPanel.add(cancelButton);
        buttonPanel.add(okButton);

        JPanel contentPanel = new JPanel(new BorderLayout());

        JLabel descLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_PreambleDescription"));
        descLabel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        contentPanel.add(descLabel, BorderLayout.NORTH);

        contentPanel.add(scrollPane, BorderLayout.CENTER);
        contentPanel.add(buttonPanel, BorderLayout.SOUTH);

        setContentPane(contentPanel);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { hideCopyTooltip(); }

            @Override public void windowClosing(WindowEvent e) { hideCopyTooltip(); }
        });

        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(
                e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        pack();
        setLocationRelativeTo(owner);
        setResizable(true);
    }

    /** Shows the copy-button tooltip above the button. Plain Swing tooltips
     *  are dismissed by ToolTipManager before the long text can be read, so
     *  this is a manual popup that stays while the pointer is over the
     *  button and on dialog close. */
    private void showCopyTooltip() {
        if (copyTipPopup != null || !SwingUtilities.isEventDispatchThread()) {
            return;
        }
        String text = NbBundle.getMessage(UIBundle.class, "TT_PreambleCopySystem");
        JLabel tip = new JLabel(copyTooltipHtml(text));
        tip.setOpaque(true);
        tip.setBackground(UIManager.getColor("ToolTip.background"));
        tip.setForeground(UIManager.getColor("ToolTip.foreground"));
        Border border = UIManager.getBorder("ToolTip.border");
        tip.setBorder(border != null ? border : BorderFactory.createLineBorder(UIManager.getColor("ToolTip.foreground")));

        try {
            Point loc = copySystemButton.getLocationOnScreen();
            Dimension size = tip.getPreferredSize();
            copyTipPopup = PopupFactory.getSharedInstance().getPopup(copySystemButton, tip,
                    loc.x, loc.y - size.height - 4);
            copyTipPopup.show();
        } catch (IllegalComponentStateException ex) {
            // Button not yet on screen — ignore hover before the dialog shows.
            copyTipPopup = null;
        }
    }

    /**
     * Renders the copy-button tooltip: the first line is the bold lead sentence, each
     * following line becomes its own paragraph. Explicit {@code \n}s carry the structure,
     * so the bundle text does not depend on character counts to break lines.
     */
    static String copyTooltipHtml(String text) {
        String[] paragraphs = text == null ? new String[0] : text.split("\n");
        StringBuilder html = new StringBuilder("<html><body style='width: ")
                .append(TOOLTIP_WIDTH_PX).append("px'>");
        boolean first = true;
        for (String paragraph : paragraphs) {
            String line = paragraph.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (!first) {
                html.append("<br><br>");
            }
            html.append(first ? "<b>" + line + "</b>" : line);
            first = false;
        }
        return html.append("</body></html>").toString();
    }

    private void hideCopyTooltip() {
        if (copyTipPopup != null) {
            copyTipPopup.hide();
            copyTipPopup = null;
        }
    }

    boolean isConfirmed() { return confirmed; }

    String getPreambleText() { return preambleArea.getText(); }

    /** Copies the consolidated startup prompt (critical rules + WSL guidance
     *  + the current preamble) to the clipboard, mirroring what sendPreamble
     *  injects via the user role. */
    private void copyConsolidatedPrompt() {
        String preamble = preambleArea.getText();
        StringBuilder combined = new StringBuilder();
        String rules = PluginSettings.getCriticalRules();
        if (rules != null && !rules.isBlank()) {
            combined.append(rules);
        }
        if (preamble != null && !preamble.isBlank()) {
            if (!combined.isEmpty()) {
                combined.append("\n\n");
            }
            combined.append(preamble);
        }
        StringSelection selection = new StringSelection(combined.toString());
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
    }
}
