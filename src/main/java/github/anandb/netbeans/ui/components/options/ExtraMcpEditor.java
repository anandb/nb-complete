package github.anandb.netbeans.ui.components.options;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.prefs.Preferences;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.BadLocationException;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.Style;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.SyntaxScheme;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.openide.awt.HtmlBrowser;
import org.openide.awt.NotificationDisplayer;

import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Extra MCP servers page: JSON editor, template chooser, live validation, formatting and
 * store-time validation.
 */
final class ExtraMcpEditor {

    private static final Logger LOG = Logger.from(ExtraMcpEditor.class);

    private final Runnable onChange;
    private final JPanel panel;
    private RSyntaxTextArea area;
    private JButton httpExampleButton;
    private JButton stdioExampleButton;
    private JButton insertTemplateButton;
    private RTextScrollPane scroll;
    private JLabel validationLabel;
    private boolean loading;
    private boolean formatting;

    ExtraMcpEditor(Runnable onChange) {
        this.onChange = onChange;
        this.panel = buildPanel();
    }

    JPanel component() {
        return panel;
    }

    RSyntaxTextArea area() {
        return area;
    }

    RTextScrollPane scroll() {
        return scroll;
    }

    JLabel validationLabel() {
        return validationLabel;
    }

    private JPanel buildPanel() {
        JPanel mcpPanel = OptionsUiSupport.createSectionPanel("LBL_McpServersHeader");
        mcpPanel.setLayout(new GridBagLayout());

        JLabel extraMcpLabel = new JLabel(
                OptionsUiSupport.scopedLabel("LBL_ExtraMcpServers", Effect.NEW_SESSION));
        extraMcpLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ExtraMcpServers"));
        mcpPanel.add(extraMcpLabel, UIUtils.createGbc(0, 0, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(4, 12, 2, 5)));

        httpExampleButton = new JButton(
                UIUtils.msg("LBL_InsertHttpMcpExample"));
        httpExampleButton.setToolTipText(OptionsUiSupport.tooltip("TT_InsertHttpMcpExample"));
        httpExampleButton.addActionListener(evt -> insertMcpServers(ExtraMcpServers.HTTP_EXAMPLE));
        stdioExampleButton = new JButton(
                UIUtils.msg("LBL_InsertStdioMcpExample"));
        stdioExampleButton.setToolTipText(OptionsUiSupport.tooltip("TT_InsertStdioMcpExample"));
        stdioExampleButton.addActionListener(evt -> insertMcpServers(ExtraMcpServers.STDIO_EXAMPLE));
        insertTemplateButton = new JButton(
                UIUtils.msg("LBL_InsertMcpTemplate"));
        insertTemplateButton.setToolTipText(OptionsUiSupport.tooltip("TT_InsertMcpTemplate"));
        insertTemplateButton.addActionListener(evt -> showMcpTemplateChooser());
        JPanel mcpButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        mcpButtons.setOpaque(false);
        mcpButtons.add(httpExampleButton);
        mcpButtons.add(stdioExampleButton);
        mcpButtons.add(insertTemplateButton);
        mcpPanel.add(mcpButtons, UIUtils.createGbc(1, 0, 0.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.EAST, new Insets(4, 0, 2, 12)));

        area = new RSyntaxTextArea(8, 60);
        area.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_JSON);
        area.setCodeFoldingEnabled(false);
        area.setHighlightCurrentLine(false);
        area.setAntiAliasingEnabled(true);
        area.setTabSize(2);
        UIUtils.configureWrap(area, false);
        area.setFont(ThemeManager.getMonospaceFont().deriveFont(Font.PLAIN));
        scroll = new RTextScrollPane(area, true);
        scroll.setFoldIndicatorEnabled(false);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        applyTheme();
        area.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent evt) {
                onEdited();
            }

            @Override
            public void removeUpdate(DocumentEvent evt) {
                onEdited();
            }

            @Override
            public void changedUpdate(DocumentEvent evt) {
                onEdited();
            }
        });
        GridBagConstraints scrollGbc = UIUtils.createGbc(0, 1, 1.0, 1.0,
                GridBagConstraints.BOTH, GridBagConstraints.WEST, new Insets(0, 12, 8, 12));
        scrollGbc.gridwidth = 2;
        mcpPanel.add(scroll, scrollGbc);

        validationLabel = new JLabel();
        validationLabel.setFont(validationLabel.getFont().deriveFont(Font.PLAIN,
                validationLabel.getFont().getSize() - 1f));
        validationLabel.setIconTextGap(5);
        GridBagConstraints validationGbc = UIUtils.createGbc(0, 2, 1.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 14, 6, 12));
        validationGbc.gridwidth = 2;
        mcpPanel.add(validationLabel, validationGbc);
        updateValidation();
        return mcpPanel;
    }

    void load() {
        loading = true;
        try {
            area.setText(PluginSettings.getExtraMcpServers());
        } finally {
            loading = false;
        }
        area.discardAllEdits();
        area.setCaretPosition(0);
        if (PluginSettings.isLocked(PreferenceKeys.MCP_SERVER_EXTRA)) {
            area.setEnabled(false);
            area.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
            for (JButton button : new JButton[] {httpExampleButton, stdioExampleButton, insertTemplateButton}) {
                button.setEnabled(false);
                button.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
            }
        }
    }

    void store() {
        String toSave = area.getText().trim();
        if (!toSave.equals(PluginSettings.getExtraMcpServers())) {
            storeExtraMcpServers(toSave);
        }
    }

    void refreshThemeAndValidation() {
        applyTheme();
        updateValidation();
    }

    /**
     * Chooses a common service. A list plus filter keeps twenty templates usable;
     * every choice is appended, never replacing a configured server.
     */
    private void showMcpTemplateChooser() {
        List<ExtraMcpServers.Template> all = ExtraMcpServers.TEMPLATES.stream()
                .sorted(Comparator.comparing(ExtraMcpServers.Template::label,
                        String.CASE_INSENSITIVE_ORDER))
                .toList();

        DefaultListModel<ExtraMcpServers.Template> model = new DefaultListModel<>();
        all.forEach(model::addElement);
        JList<ExtraMcpServers.Template> list = new JList<>(model);
        list.setVisibleRowCount(10);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean selected, boolean focus) {
                super.getListCellRendererComponent(list, value, index, selected, focus);
                if (value instanceof ExtraMcpServers.Template template) {
                    setText(template.label());
                }
                return this;
            }
        });

        JEditorPane description = new JEditorPane();
        description.setContentType("text/html");
        description.setEditable(false);
        description.setOpaque(false);
        description.setFont(UIManager.getFont("Label.font"));
        description.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        description.addHyperlinkListener(evt -> {
            if (evt.getEventType() == HyperlinkEvent.EventType.ACTIVATED && evt.getURL() != null) {
                HtmlBrowser.URLDisplayer.getDefault().showURL(evt.getURL());
            }
        });

        // Measure every description at a width below the real viewport so the
        // tallest one fits without a vertical scroll bar.
        int descriptionHeight = 0;
        for (ExtraMcpServers.Template template : all) {
            description.setText(descriptionHtml(template.description()));
            description.setSize(new Dimension(360, Integer.MAX_VALUE));
            description.doLayout();
            try {
                Rectangle2D end = description.modelToView2D(description.getDocument().getLength());
                if (end != null) {
                    descriptionHeight = Math.max(descriptionHeight, (int) Math.ceil(end.getMaxY()));
                }
            } catch (BadLocationException e) {
                // Keep the minimum height; the description still renders.
            }
        }
        descriptionHeight = Math.max(60, descriptionHeight + 16);

        JTextField filter = new JTextField();
        Runnable syncDescription = () -> {
            ExtraMcpServers.Template selected = list.getSelectedValue();
            description.setText(descriptionHtml(selected == null ? "" : selected.description()));
            description.setCaretPosition(0);
        };
        list.addListSelectionListener(evt -> {
            if (!evt.getValueIsAdjusting()) {
                syncDescription.run();
            }
        });
        Runnable applyFilter = () -> {
            String query = filter.getText().trim().toLowerCase(Locale.ROOT);
            ExtraMcpServers.Template previous = list.getSelectedValue();
            model.clear();
            ExtraMcpServers.Template first = null;
            for (ExtraMcpServers.Template choice : all) {
                if (choice.label().toLowerCase(Locale.ROOT).contains(query)
                        || choice.description().toLowerCase(Locale.ROOT).contains(query)) {
                    model.addElement(choice);
                    if (first == null) {
                        first = choice;
                    }
                }
            }
            if (previous != null && model.contains(previous)) {
                list.setSelectedValue(previous, true);
            } else if (first != null) {
                list.setSelectedValue(first, true);
            }
            syncDescription.run();
        };
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent evt) {
                applyFilter.run();
            }

            @Override
            public void removeUpdate(DocumentEvent evt) {
                applyFilter.run();
            }

            @Override
            public void changedUpdate(DocumentEvent evt) {
                applyFilter.run();
            }
        });
        list.setSelectedIndex(0);

        JPanel filterRow = new JPanel(new BorderLayout(6, 0));
        filterRow.add(new JLabel(UIUtils.msg("LBL_McpTemplateFilter")),
                BorderLayout.WEST);
        filterRow.add(filter, BorderLayout.CENTER);
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.add(filterRow, BorderLayout.NORTH);
        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setPreferredSize(new Dimension(420, 220));
        body.add(listScroll, BorderLayout.CENTER);
        JScrollPane descriptionScroll = new JScrollPane(description);
        descriptionScroll.setBorder(new EmptyBorder(6, 2, 0, 2));
        descriptionScroll.setPreferredSize(new Dimension(420, descriptionHeight));
        descriptionScroll.setOpaque(false);
        descriptionScroll.getViewport().setOpaque(false);
        descriptionScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        descriptionScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        body.add(descriptionScroll, BorderLayout.SOUTH);

        JButton insertButton = new JButton(
                UIUtils.msg("LBL_McpTemplateInsert"));
        insertButton.setEnabled(list.getSelectedValue() != null);
        list.addListSelectionListener(evt -> {
            if (!evt.getValueIsAdjusting()) {
                insertButton.setEnabled(list.getSelectedValue() != null);
            }
        });
        JButton cancelButton = new JButton(
                UIUtils.msg("LBL_McpTemplateCancel"));
        JOptionPane pane = new JOptionPane(body, JOptionPane.PLAIN_MESSAGE,
                JOptionPane.OK_CANCEL_OPTION, null, new Object[]{insertButton, cancelButton},
                insertButton);
        JDialog dialog = pane.createDialog(panel,
                UIUtils.msg("LBL_McpTemplateDialogTitle"));
        // Components passed in the options array get no JOptionPane listener, so
        // set the value and close the dialog here.
        insertButton.addActionListener(evt -> {
            pane.setValue(insertButton);
            dialog.setVisible(false);
        });
        cancelButton.addActionListener(evt -> {
            pane.setValue(cancelButton);
            dialog.setVisible(false);
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent evt) {
                if (evt.getClickCount() == 2 && list.getSelectedValue() != null) {
                    pane.setValue(insertButton);
                    dialog.setVisible(false);
                }
            }
        });
        dialog.setVisible(true);
        if (pane.getValue() == insertButton) {
            ExtraMcpServers.Template choice = list.getSelectedValue();
            if (choice != null) {
                insertMcpServers(choice.json());
            }
        }
        dialog.dispose();
    }

    private static String descriptionHtml(String html) {
        return "<html><body style='margin:0'>" + html + "</body></html>";
    }

    private void insertMcpServers(String json) {
        String result;
        try {
            // Always append; appendTemplate validates both sides and renames a
            // collision, so the editor never receives invalid JSON.
            result = ExtraMcpServers.appendTemplate(area.getText(), json);
        } catch (IllegalArgumentException e) {
            warnMcpTemplateInvalid();
            return;
        }
        SyntaxAreaEdits.replaceAll(area, result);
        area.setCaretPosition(area.getDocument().getLength());
    }

    private void warnMcpTemplateInvalid() {
        String title = UIUtils.msg("LBL_InsertMcpTemplate");
        String message = UIUtils.msg("MSG_McpTemplateInvalid");
        SwingUtilities.invokeLater(() -> NotificationDisplayer.getDefault().notify(
                title, NotificationDisplayer.Priority.LOW.getIcon(), message, null,
                NotificationDisplayer.Priority.LOW));
    }

    private void onEdited() {
        if (formatting) {
            return;
        }
        if (updateValidation()) {
            scheduleFormat();
        }
        onChange.run();
    }

    /** Pretty-prints a valid draft with Jackson. */
    private void scheduleFormat() {
        if (!loading) {
            SwingUtilities.invokeLater(this::formatIfPossible);
        }
    }

    private void formatIfPossible() {
        if (area == null) {
            return;
        }
        String text = area.getText();
        if (text.isBlank() || text.length() > Preferences.MAX_VALUE_LENGTH) {
            return;
        }
        String formatted;
        try {
            formatted = ExtraMcpServers.pretty(ExtraMcpServers.parse(text));
        } catch (IllegalArgumentException e) {
            return;
        }
        if (formatted.equals(text)) {
            return;
        }
        int caret = area.getCaretPosition();
        formatting = true;
        try {
            SyntaxAreaEdits.replaceAll(area, formatted);
            area.setCaretPosition(Math.min(caret, formatted.length()));
        } finally {
            formatting = false;
        }
    }

    /** Mirrors the store-time validation so a broken draft is visible while typing. */
    private boolean updateValidation() {
        if (validationLabel == null || area == null) {
            return false;
        }
        ColorTheme theme = ThemeManager.getCurrentTheme();
        boolean dark = SyntaxEditorTheme.isDarkSurface();
        Color validColor = dark ? new Color(0x81C784) : new Color(0x2E7D32);
        Color invalidColor = dark ? new Color(0xFCA5A5) : new Color(0x991B1B);
        String text = area.getText().trim();
        if (text.isEmpty()) {
            validationLabel.setIcon(null);
            validationLabel.setText(UIUtils.msg("MSG_McpJsonEmpty"));
            validationLabel.setForeground(
                    SyntaxEditorTheme.uiColor("Label.disabledForeground", theme.mutedForeground()));
            validationLabel.setToolTipText(null);
            return false;
        }
        try {
            int count = ExtraMcpServers.parse(text).size();
            if (text.length() > Preferences.MAX_VALUE_LENGTH) {
                // Mirror the store-time limit: a valid but oversized draft shows
                // the invalid state instead of a green check that cannot be saved.
                validationLabel.setIcon(ThemeManager.getIcon("x.svg", 14));
                validationLabel.setText(UIUtils.msg("MSG_McpJsonTooLong", Preferences.MAX_VALUE_LENGTH));
                validationLabel.setForeground(invalidColor);
                validationLabel.setToolTipText(null);
                return false;
            }
            validationLabel.setIcon(ThemeManager.getIcon("check.svg", 14));
            validationLabel.setText(UIUtils.msg(count == 1 ? "MSG_McpJsonValidOne" : "MSG_McpJsonValidMany", count));
            validationLabel.setForeground(validColor);
            validationLabel.setToolTipText(null);
            return true;
        } catch (IllegalArgumentException e) {
            String reason = e.getMessage();
            String compact = reason == null ? "" : reason.replace('\n', ' ').trim();
            if (compact.length() > 90) {
                compact = compact.substring(0, 87) + "...";
            }
            validationLabel.setIcon(ThemeManager.getIcon("x.svg", 14));
            validationLabel.setText(UIUtils.msg("MSG_McpJsonInvalid")
                    + (compact.isEmpty() ? "" : " \u00b7 " + compact));
            validationLabel.setForeground(invalidColor);
            validationLabel.setToolTipText(reason);
            return false;
        }
    }

    private void applyTheme() {
        SyntaxEditorTheme.apply(area, scroll, UIUtils.chatFont());
        applyTokenColours(SyntaxEditorTheme.isDarkSurface());
    }

    /** RSyntax paints JSON keys orange, strings pink and separators red; use a neutral palette. */
    private void applyTokenColours(boolean dark) {
        SyntaxScheme scheme = area.getSyntaxScheme();
        Color strings = dark ? new Color(0xA9DC76) : new Color(0x1A7F37);
        for (int token : new int[]{Token.LITERAL_STRING_DOUBLE_QUOTE, Token.LITERAL_CHAR,
                Token.LITERAL_BACKQUOTE}) {
            Style style = scheme.getStyle(token);
            if (style != null) {
                style.foreground = strings;
                style.background = null;
            }
        }
        Style keys = scheme.getStyle(Token.VARIABLE);
        if (keys != null) {
            keys.foreground = dark ? new Color(0x9CDCFE) : new Color(0x0451A5);
            keys.background = null;
        }
        Style separators = scheme.getStyle(Token.SEPARATOR);
        if (separators != null) {
            separators.foreground = dark ? new Color(0xD4D4D4) : new Color(0x333333);
            separators.background = null;
        }
        Style error = scheme.getStyle(Token.ERROR_STRING_DOUBLE);
        if (error != null) {
            error.foreground = dark ? new Color(0xFFD180) : new Color(0x7A3E00);
            error.background = dark ? new Color(0x5A2A00) : new Color(0xFFE0B2);
        }
        area.setSyntaxScheme(scheme);
    }

    /**
     * Stores the ACP {@code mcpServers} array only when it validates, so a broken draft never
     * reaches {@code session/new}/{@code session/load}. The previous value is kept otherwise.
     */
    private void storeExtraMcpServers(String json) {
        try {
            ExtraMcpServers.parse(json);
            if (json.length() > Preferences.MAX_VALUE_LENGTH) {
                throw new IllegalArgumentException("The text is longer than "
                        + Preferences.MAX_VALUE_LENGTH + " characters.");
            }
            PluginSettings.setExtraMcpServers(json);
        } catch (IllegalArgumentException e) {
            warnInvalidExtraMcpServers(e.getMessage());
        }
    }

    private void warnInvalidExtraMcpServers(String reason) {
        String title = UIUtils.msg("LBL_InvalidExtraMcpServers");
        String message = UIUtils.msg("MSG_InvalidExtraMcpServers", reason);
        LOG.log(Level.WARNING, "Extra MCP servers not saved: {0}", reason);
        SwingUtilities.invokeLater(() -> NotificationDisplayer.getDefault().notify(
                title, NotificationDisplayer.Priority.LOW.getIcon(), message, null,
                NotificationDisplayer.Priority.LOW));
    }
}
