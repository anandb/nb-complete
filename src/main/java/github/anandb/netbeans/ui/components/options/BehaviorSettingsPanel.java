package github.anandb.netbeans.ui.components.options;

import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.text.BadLocationException;
import javax.swing.text.StyledDocument;

import org.openide.awt.NotificationDisplayer;
import org.openide.cookies.EditorCookie;
import org.openide.cookies.OpenCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreambleTemplateException;
import github.anandb.netbeans.support.PreambleTemplateStore;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Chat page: chat display controls in the Chat group, with session-preamble
 * controls (enable, edit, copy assembled prompt, reset) in a group below.
 */
final class BehaviorSettingsPanel {

    private static final RequestProcessor TEMPLATE_IO = new RequestProcessor("preamble-template-io", 1);
    private static final Logger LOG = Logger.from(BehaviorSettingsPanel.class);

    /** Wrap box for the copy tooltip. Swing's HTML view renders it wider than this
     *  number (roughly 1.3×), so 320 lands the popup near the 420px other tooltips use. */
    private static final int TOOLTIP_WIDTH_PX = 320;

    private final Runnable onChange;
    private final JPanel panel;
    private final AtomicBoolean templateBusy = new AtomicBoolean();
    private JCheckBox echoCheckbox;
    private JCheckBox combineCheckbox;
    private JComboBox<String> scrollSpeedCombo;
    private JButton editPreambleButton;
    private JButton copyPreambleButton;
    private JButton resetPreambleButton;
    private JCheckBox preambleEnabledCheckbox;
    private JLabel templatePathLabel;

    /** Shown above the copy button on hover; stays until the pointer leaves. */
    private Popup copyTipPopup;
    private Popup copiedTipPopup;
    private Timer copiedTimer;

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

    JButton copyPreambleButton() {
        return copyPreambleButton;
    }

    JButton resetPreambleButton() {
        return resetPreambleButton;
    }

    JCheckBox preambleEnabledCheckbox() {
        return preambleEnabledCheckbox;
    }

    private JPanel buildPanel() {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.addComponentListener(new ComponentAdapter() {
            @Override public void componentHidden(ComponentEvent e) {
                hideCopyTooltip();
                hideCopiedTooltip();
            }
        });
        root.add(buildChatSection());
        root.add(Box.createVerticalStrut(8));
        root.add(buildPreambleSection());
        return root;
    }

    private JPanel buildChatSection() {
        JPanel behaviorPanel = OptionsUiSupport.createSectionPanel("LBL_BehaviorHeader");
        behaviorPanel.setLayout(new GridBagLayout());
        int row = 0;

        echoCheckbox = OptionsUiSupport.addActionToggle(behaviorPanel, row,
                "LBL_EchoInput", "TT_EchoInput", onChange);

        JLabel scrollSpeedLabel = UIUtils.createLabel(
                UIUtils.msg("LBL_ScrollSpeed"), OptionsUiSupport.tooltip("TT_ScrollSpeed"));
        behaviorPanel.add(scrollSpeedLabel, UIUtils.createGbc(2, row, 0.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.EAST, new Insets(0, 0, 5, 5)));

        scrollSpeedCombo = new JComboBox<>(new String[]{
            UIUtils.msg("LBL_ScrollSpeedSlow"),
            UIUtils.msg("LBL_ScrollSpeedNormal"),
            UIUtils.msg("LBL_ScrollSpeedFast"),
            UIUtils.msg("LBL_ScrollSpeedFastest")
        });
        scrollSpeedCombo.setToolTipText(OptionsUiSupport.tooltip("TT_ScrollSpeed"));
        scrollSpeedCombo.addActionListener(evt -> onChange.run());
        scrollSpeedLabel.setLabelFor(scrollSpeedCombo);
        behaviorPanel.add(scrollSpeedCombo, UIUtils.createGbc(3, row, 0.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.EAST, new Insets(0, 0, 5, 12)));

        combineCheckbox = OptionsUiSupport.addCheckBox(behaviorPanel, ++row,
                OptionsUiSupport.scopedLabel("LBL_CombineToolThought", Effect.SESSION_RELOAD),
                "TT_CombineToolThought", onChange);
        return behaviorPanel;
    }

    private JPanel buildPreambleSection() {
        JPanel preamblePanel = OptionsUiSupport.createSectionPanel("LBL_PreambleHeader");
        preamblePanel.setLayout(new GridBagLayout());
        int row = 0;

        preambleEnabledCheckbox = OptionsUiSupport.addCheckBox(preamblePanel, row,
                OptionsUiSupport.scopedLabel("LBL_PreambleEnabled", Effect.NEW_SESSION), "TT_PreambleEnabled",
                () -> {
                    updatePreambleControlsEnabled();
                    onChange.run();
                });

        editPreambleButton = new JButton(UIUtils.msg("LBL_EditPreamble"));
        editPreambleButton.setIcon(ThemeManager.getIcon("pencil.svg", 16));
        editPreambleButton.setToolTipText(OptionsUiSupport.tooltip("TT_PreambleEditor"));
        editPreambleButton.addActionListener(evt -> openPreambleInEditor());

        copyPreambleButton = new JButton(UIUtils.msg("LBL_PreambleCopySystem"));
        // Standard tooltip is dismissed too quickly for the long text; a persistent
        // popup above the button replaces it (hidden on mouse exit).
        copyPreambleButton.setToolTipText(null);
        copyPreambleButton.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { showCopyTooltip(); }

            @Override public void mouseExited(MouseEvent e) { hideCopyTooltip(); }
        });
        copyPreambleButton.addActionListener(e -> copyFinalAssembledPrompt());

        resetPreambleButton = new JButton(UIUtils.msg("LBL_PreambleReset"));
        resetPreambleButton.setToolTipText(OptionsUiSupport.tooltip("TT_PreambleReset"));
        resetPreambleButton.addActionListener(e -> resetPreambleTemplates());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.add(editPreambleButton);
        buttons.add(copyPreambleButton);
        buttons.add(resetPreambleButton);
        preamblePanel.add(buttons, UIUtils.createGbc(0, ++row, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        templatePathLabel = new JLabel(PreambleTemplateStore.templateFile().toString());
        templatePathLabel.setToolTipText(PreambleTemplateStore.templateFile().toString());
        templatePathLabel.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                SwingUtilities.invokeLater(BehaviorSettingsPanel.this::updateTemplatePathLabel);
            }
        });
        preamblePanel.add(templatePathLabel, UIUtils.createGbc(0, ++row, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(10, 12, 5, 12)));
        SwingUtilities.invokeLater(this::updateTemplatePathLabel);
        return preamblePanel;
    }

    /** Shows the full template path, abbreviated in the middle when the panel is too narrow. */
    private void updateTemplatePathLabel() {
        String fullPath = PreambleTemplateStore.templateFile().toString();
        int width = templatePathLabel.getWidth();
        if (width <= 0) {
            templatePathLabel.setText(abbreviateMiddle(fullPath, 64));
            templatePathLabel.setToolTipText(fullPath);
            return;
        }
        FontMetrics metrics = templatePathLabel.getFontMetrics(templatePathLabel.getFont());
        if (metrics.stringWidth(fullPath) <= width) {
            templatePathLabel.setText(fullPath);
        } else {
            int low = 10;
            int high = fullPath.length();
            int best = low;
            while (low <= high) {
                int mid = (low + high) / 2;
                if (metrics.stringWidth(abbreviateMiddle(fullPath, mid)) <= width) {
                    best = mid;
                    low = mid + 1;
                } else {
                    high = mid - 1;
                }
            }
            templatePathLabel.setText(abbreviateMiddle(fullPath, best));
        }
        templatePathLabel.setToolTipText(fullPath);
    }

    /** Shortens {@code path} to at most {@code maxLength} chars by replacing its middle with an ellipsis. */
    static String abbreviateMiddle(String path, int maxLength) {
        if (path.length() <= maxLength || maxLength < 3) {
            return path.length() <= maxLength ? path : path.substring(0, Math.max(0, maxLength));
        }
        int head = (maxLength - 1) / 2;
        int tail = maxLength - 1 - head;
        return path.substring(0, head) + "…" + path.substring(path.length() - tail);
    }

    private void updatePreambleControlsEnabled() {
        boolean enabled = preambleEnabledCheckbox.isSelected() && !templateBusy.get();
        editPreambleButton.setEnabled(enabled);
        copyPreambleButton.setEnabled(enabled);
        resetPreambleButton.setEnabled(enabled);
    }

    /** Claims the busy slot and disables the preamble buttons so in-flight work is visible. Caller on EDT. */
    private boolean tryStartTemplateOperation() {
        if (!templateBusy.compareAndSet(false, true)) {
            return false;
        }
        updatePreambleControlsEnabled();
        return true;
    }

    /** Releases the busy slot and restores button state from the Enable checkbox. */
    private void finishTemplateOperation() {
        templateBusy.set(false);
        SwingUtilities.invokeLater(this::updatePreambleControlsEnabled);
    }

    void load() {
        echoCheckbox.setSelected(PluginSettings.isEchoUserInput());
        combineCheckbox.setSelected(PluginSettings.isCombineToolThoughtEnabled());
        scrollSpeedCombo.setSelectedIndex(scrollSpeedIndex(PluginSettings.getChatScrollSpeed()));
        preambleEnabledCheckbox.setSelected(PluginSettings.isPreambleEnabled());
        updatePreambleControlsEnabled();
    }

    void store() {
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

    /** Ensures the global template exists, then opens it at the top of the main NetBeans editor. */
    private void openPreambleInEditor() {
        if (!tryStartTemplateOperation()) {
            return;
        }
        TEMPLATE_IO.post(() -> {
            try {
                PreambleTemplateStore.load();
                SwingUtilities.invokeLater(() -> {
                    try {
                        openInEditor(PreambleTemplateStore.templateFile());
                    } catch (IOException e) {
                        LOG.log(Level.WARNING, "Failed to open preamble template in editor", e);
                        notifyTemplateError(e);
                    } finally {
                        finishTemplateOperation();
                    }
                });
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Failed to open preamble template in editor", e);
                notifyTemplateError(e);
                finishTemplateOperation();
            }
        });
    }

    /** Copies the cached evaluated prompt (template edits apply after a restart). */
    private void copyFinalAssembledPrompt() {
        if (!tryStartTemplateOperation()) {
            return;
        }
        TEMPLATE_IO.post(() -> {
            try {
                String rendered = PreambleTemplateStore.evaluatedPreamble(
                        ExternalToolAvailability::preambleLine);
                SwingUtilities.invokeLater(() -> {
                    hideCopyTooltip();
                    UIUtils.copyToClipboard(rendered);
                    showCopiedTooltip();
                });
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Failed to copy final assembled prompt", e);
                notifyTemplateError(e);
            } finally {
                finishTemplateOperation();
            }
        });
    }

    /** Confirms, then copies the bundled template over the userdir copy (modified files move to {@code .orig}). */
    private void resetPreambleTemplates() {
        if (!tryStartTemplateOperation()) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(panel,
                UIUtils.msg("MSG_PreambleResetConfirm"),
                UIUtils.msg("LBL_PreambleReset"),
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            finishTemplateOperation();
            return;
        }
        TEMPLATE_IO.post(() -> {
            try {
                Path backup = PreambleTemplateStore.resetBundledTemplates();
                // Let NetBeans see the external change so an open editor goes through
                // its own reload/conflict handling instead of overwriting the reset.
                FileUtil.refreshFor(PreambleTemplateStore.templateFile().toFile());
                SwingUtilities.invokeLater(() -> {
                    String detail = backup != null
                            ? UIUtils.msg("MSG_PreambleResetBackedUp", backup.toString())
                            : UIUtils.msg("MSG_PreambleResetNoBackup");
                    NotificationDisplayer.getDefault().notify(
                            UIUtils.msg("STATUS_PreambleTemplatesReset"),
                            NotificationDisplayer.Priority.LOW.getIcon(), detail, null,
                            NotificationDisplayer.Priority.LOW);
                });
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Failed to reset preamble templates", e);
                notifyTemplateError(e);
            } finally {
                finishTemplateOperation();
            }
        });
    }

    private void notifyTemplateError(Exception e) {
        String message = e instanceof PreambleTemplateException
                ? e.getMessage() : "Preamble template error: " + e.getMessage();
        SwingUtilities.invokeLater(() -> NotificationDisplayer.getDefault().notify(
                UIUtils.msg("LBL_PreambleTemplateError"),
                NotificationDisplayer.Priority.HIGH.getIcon(), message, null,
                NotificationDisplayer.Priority.HIGH));
    }

    /** Opens {@code file} in the main editor with the caret at the top. Caller must be on the EDT. */
    static void openInEditor(Path file) throws IOException {
        File normalized = FileUtil.normalizeFile(file.toFile());
        FileUtil.refreshFor(normalized);
        FileObject fileObject = FileUtil.toFileObject(normalized);
        if (fileObject == null) {
            throw new IOException("FileObject not found for " + normalized.getPath());
        }
        DataObject dataObject = DataObject.find(fileObject);
        EditorCookie editor = dataObject.getLookup().lookup(EditorCookie.class);
        if (editor == null) {
            OpenCookie open = dataObject.getLookup().lookup(OpenCookie.class);
            if (open != null) {
                open.open();
                return;
            }
            throw new IOException("No editor available for " + normalized.getName());
        }
        StyledDocument document = editor.openDocument();
        if (document == null) {
            editor.open();
            return;
        }
        editor.open();
        // Follow up on the next EDT turn after the TopComponent attaches, then
        // place the caret at the very top as documented.
        SwingUtilities.invokeLater(() -> positionCaretAtTop(editor));
    }

    private static void positionCaretAtTop(EditorCookie editor) {
        JEditorPane[] panes = editor.getOpenedPanes();
        if (panes != null && panes.length > 0 && panes[0] != null) {
            positionCaretAtTop(panes[0]);
        }
    }

    static void positionCaretAtTop(JEditorPane pane) {
        pane.setCaretPosition(0);
        try {
            Rectangle2D rect = pane.modelToView2D(0);
            if (rect != null) {
                pane.scrollRectToVisible(rect.getBounds());
            }
        } catch (BadLocationException ignored) {
            // Empty document: caret is already at the only valid offset.
        }
        pane.requestFocusInWindow();
    }

    /** Shows the copy-button tooltip above the button; see {@link #copyTooltipHtml(String)}. */
    private void showCopyTooltip() {
        if (copyTipPopup != null || !SwingUtilities.isEventDispatchThread()) {
            return;
        }
        String text = UIUtils.msg("TT_PreambleCopySystem");
        JLabel tip = new JLabel(copyTooltipHtml(text));
        tip.setOpaque(true);
        tip.setBackground(UIManager.getColor("ToolTip.background"));
        tip.setForeground(UIManager.getColor("ToolTip.foreground"));
        Border border = UIManager.getBorder("ToolTip.border");
        tip.setBorder(border != null ? border : BorderFactory.createLineBorder(
                UIManager.getColor("ToolTip.foreground")));

        try {
            Point loc = copyPreambleButton.getLocationOnScreen();
            Dimension size = tip.getPreferredSize();
            copyTipPopup = PopupFactory.getSharedInstance().getPopup(copyPreambleButton, tip,
                    loc.x, loc.y - size.height - 4);
            copyTipPopup.show();
        } catch (IllegalStateException ex) {
            // Button not yet on screen — ignore hover before the panel shows.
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

    /** Briefly shows that the final prompt was copied, below the copy button. */
    private void showCopiedTooltip() {
        hideCopiedTooltip();
        hideCopyTooltip();
        if (!SwingUtilities.isEventDispatchThread()) {
            return;
        }
        JLabel tip = new JLabel(UIUtils.msg("STATUS_PreambleCopied"));
        tip.setOpaque(true);
        tip.setBackground(UIManager.getColor("ToolTip.background"));
        tip.setForeground(UIManager.getColor("ToolTip.foreground"));
        Border border = UIManager.getBorder("ToolTip.border");
        tip.setBorder(border != null ? border : BorderFactory.createLineBorder(
                UIManager.getColor("ToolTip.foreground")));

        try {
            Point loc = copyPreambleButton.getLocationOnScreen();
            copiedTipPopup = PopupFactory.getSharedInstance().getPopup(copyPreambleButton, tip,
                    loc.x, loc.y + copyPreambleButton.getHeight() + 4);
            copiedTipPopup.show();
        } catch (IllegalStateException ex) {
            copiedTipPopup = null;
            return;
        }
        if (copiedTimer == null) {
            copiedTimer = new Timer(1500, e -> hideCopiedTooltip());
            copiedTimer.setRepeats(false);
        }
        copiedTimer.restart();
    }

    private void hideCopiedTooltip() {
        if (copiedTimer != null) {
            copiedTimer.stop();
        }
        if (copiedTipPopup != null) {
            copiedTipPopup.hide();
            copiedTipPopup = null;
        }
    }

    private void hideCopyTooltip() {
        if (copyTipPopup != null) {
            copyTipPopup.hide();
            copyTipPopup = null;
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
}
