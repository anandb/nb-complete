package github.anandb.netbeans.ui.components.miniassistant;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntSupplier;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.apache.commons.lang3.StringUtils;
import com.fasterxml.jackson.databind.JsonNode;
import org.openide.util.NbBundle;

import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.support.ToolContextExtractor;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;
import github.anandb.netbeans.ui.common.ButtonMnemonics;
import github.anandb.netbeans.ui.common.ButtonRowLayout;
import github.anandb.netbeans.ui.common.WobblePanel;
import github.anandb.netbeans.ui.components.permission.ElicitationCard;
import github.anandb.netbeans.ui.components.permission.PermissionOption;
import github.anandb.netbeans.ui.components.permission.PermissionRequestPanel;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Bottom strip shared by permission requests and elicitation forms. */
final class MiniAssistantInteractionStrip {

    private final IntSupplier hostHeight;
    private final Runnable onLayoutChanged;
    private final WobblePanel panel;
    private final JLabel titleLabel;
    private final JTextArea contextLabel;
    private final JPanel buttonRow;
    private CompletableFuture<String> activePermissionFuture;
    private String permissionBaseContext;
    private boolean permissionParseFailed;

    /** Elicitation form fields, shown in the same strip between the prompt and the buttons. */
    private final JPanel elicitationBody;
    private CompletableFuture<ElicitationOutcome> activeElicitationFuture;
    private ElicitationRequest activeElicitationRequest;

    MiniAssistantInteractionStrip(IntSupplier hostHeight, Runnable onLayoutChanged) {
        this.hostHeight = hostHeight;
        this.onLayoutChanged = onLayoutChanged;
        panel = new WobblePanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setVisible(false);
        panel.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(0, 0, 0, 0)));

        JPanel labelRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        labelRow.setOpaque(false);
        labelRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        titleLabel = new JLabel();
        labelRow.add(titleLabel);

        // Two-line-capped context/filename display: word-wraps and truncates
        // (clips) anything beyond two lines instead of growing the panel.
        contextLabel = new JTextArea() {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                int maxHeight = getFontMetrics(getFont()).getHeight() * 2;
                if (size.height > maxHeight) {
                    size.height = maxHeight;
                }
                return size;
            }
        };
        contextLabel.setEditable(false);
        contextLabel.setFocusable(false);
        contextLabel.setOpaque(false);
        contextLabel.setLineWrap(true);
        contextLabel.setWrapStyleWord(true);
        contextLabel.setRows(2);
        contextLabel.setBorder(BorderFactory.createEmptyBorder());
        contextLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        contextLabel.setFont(ThemeManager.getPermissionMonospaceFont());
        contextLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        FontMetrics fm = contextLabel.getFontMetrics(contextLabel.getFont());
        contextLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, fm.getHeight() * 2));

        buttonRow = new JPanel(new ButtonRowLayout(8, 4));
        buttonRow.setOpaque(false);
        buttonRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        elicitationBody = new JPanel();
        elicitationBody.setLayout(new BoxLayout(elicitationBody, BoxLayout.Y_AXIS));
        elicitationBody.setOpaque(false);
        elicitationBody.setVisible(false);

        panel.add(labelRow);
        panel.add(contextLabel);
        panel.add(elicitationBody);
        panel.add(buttonRow);
    }

    WobblePanel component() {
        return panel;
    }

    void stopWobble() {
        panel.stopWobble();
    }

    void scheduleWobbleIfVisible() {
        if (panel.isVisible()) {
            panel.scheduleWobble();
        }
    }

    void applyTheme() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        panel.setBackground(theme.permissionBg());
        panel.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, theme.permissionAccent()));
        titleLabel.setForeground(theme.permissionTitle());
        titleLabel.setFont(ThemeManager.getFont().deriveFont(Font.BOLD));
    }

    void showPermissionRequest(
            String prompt, JsonNode options, CompletableFuture<String> responseFuture, JsonNode toolCall,
            List<FileChange> fileChanges) {
        SwingUtilities.invokeLater(() -> {
            this.activePermissionFuture = responseFuture;

            String toolName = "tool";
            if (toolCall != null) {
                if (toolCall.has("kind") && !toolCall.get("kind").asText().isEmpty()) {
                    toolName = toolCall.get("kind").asText();
                } else if (toolCall.has("title")) {
                    toolName = toolCall.get("title").asText();
                } else if (toolCall.has("name")) {
                    toolName = toolCall.get("name").asText();
                }
            }

            titleLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_PermissionRequired")
                    + ": " + toolName);
            titleLabel.setIcon(ThemeManager.getIcon("shield.svg", 16));

            String contextStr = toolCall != null ? ToolContextExtractor.extractToolContext(toolCall, 64) : null;
            if (contextStr == null) contextStr = "";
            permissionBaseContext = contextStr;
            permissionParseFailed = false;

            boolean requiresDiff = "edit".equals(toolName)
                    || "replace_file_content".equals(toolName)
                    || "multi_replace_file_content".equals(toolName);
            if (requiresDiff && (fileChanges == null || fileChanges.isEmpty())) {
                permissionParseFailed = true;
                if (!contextStr.isEmpty()) contextStr += " - ";
                contextStr += NbBundle.getMessage(UIBundle.class, "MSG_UnparseableDiffPreview");
            }

            if (!contextStr.isEmpty()) {
                // Keep the leading/trailing parts (e.g. filename) and abbreviate the
                // middle so it stays within the two-line cap.
                contextLabel.setText(StringUtils.abbreviateMiddle(contextStr, "...", 130));
                contextLabel.setVisible(true);
            } else {
                contextLabel.setVisible(false);
            }

            buttonRow.removeAll();
            ColorTheme theme = ThemeManager.getCurrentTheme();

            if (fileChanges != null && !fileChanges.isEmpty()) {
                JButton showDiffBtn = createShowDiffButton(fileChanges, theme);
                buttonRow.add(showDiffBtn);
            }

            if (options != null && options.isArray() && !options.isEmpty()) {
                for (PermissionOption.Choice choice : PermissionOption.choices(options)) {
                    PermissionOption po = choice.option();
                    char mnemonic = choice.mnemonic();

                    JButton btn = new JButton(po.name());
                    btn.setFocusPainted(false);
                    ButtonMnemonics.apply(btn, mnemonic);
                    if (po.kind().contains("allow")) {
                        btn.setForeground(theme.permissionGrantFg());
                        btn.setBackground(theme.permissionGrantBg());
                        btn.setBorder(BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(theme.permissionGrantBorder(), 1),
                                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                    } else if (po.kind().contains("reject") || po.kind().contains("deny")) {
                        btn.setForeground(theme.permissionDenyFg());
                        btn.setBackground(theme.permissionDenyBg());
                        btn.setBorder(BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(theme.permissionDenyBorder(), 1),
                                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                    } else {
                        btn.setBorder(BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(theme.bubbleBorder(), 1),
                                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                    }

                    btn.addActionListener(e -> {
                        if (activePermissionFuture != null) {
                            activePermissionFuture.complete(po.id());
                            AssistantTopComponent tc = AssistantTopComponent.findInstance();
                            if (tc != null) {
                                tc.getChatThreadPanel().addPermissionResult(
                                        po.name(), po.kind().contains("allow"), po.id());
                            }
                        }
                    });
                    buttonRow.add(btn);
                }
            } else {
                JButton denyBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Deny"));
                denyBtn.setFocusPainted(false);
                ButtonMnemonics.apply(denyBtn, 'R');
                denyBtn.setForeground(theme.permissionDenyFg());
                denyBtn.setBackground(theme.permissionDenyBg());
                denyBtn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.permissionDenyBorder(), 1),
                        BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                denyBtn.addActionListener(e -> {
                    if (activePermissionFuture != null) {
                        activePermissionFuture.complete("reject");
                        AssistantTopComponent tc = AssistantTopComponent.findInstance();
                        if (tc != null) {
                            tc.getChatThreadPanel().addPermissionResult(
                                    NbBundle.getMessage(UIBundle.class, "MSG_PermissionDenied"),
                                    false, "reject");
                        }
                    }
                });

                JButton allowBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Allow"));
                allowBtn.setFocusPainted(false);
                ButtonMnemonics.apply(allowBtn, 'A');
                allowBtn.setForeground(theme.permissionGrantFg());
                allowBtn.setBackground(theme.permissionGrantBg());
                allowBtn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.permissionGrantBorder(), 1),
                        BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                allowBtn.addActionListener(e -> {
                    if (activePermissionFuture != null) {
                        activePermissionFuture.complete("allow");
                        AssistantTopComponent tc = AssistantTopComponent.findInstance();
                        if (tc != null) {
                            tc.getChatThreadPanel().addPermissionResult(
                                    NbBundle.getMessage(UIBundle.class, "MSG_PermissionGranted"),
                                    true, "allow");
                        }
                    }
                });

                buttonRow.add(denyBtn);
                buttonRow.add(allowBtn);
            }

            panel.setVisible(true);
            panel.scheduleWobble();
            onLayoutChanged.run();
        });
    }

    void hidePermissionRequest() {
        SwingUtilities.invokeLater(() -> {
            activePermissionFuture = null;
            panel.stopWobble();
            panel.setVisible(false);
            onLayoutChanged.run();
        });
    }

    /**
     * Shows an {@code elicitation/create} form in the strip that permissions use: the same
     * {@link ElicitationCard} the sidebar renders, so both surfaces ask and validate
     * identically. The fields scroll inside a height cap; the dialog itself does not grow.
     */
    void showElicitation(ElicitationRequest request,
            CompletableFuture<ElicitationOutcome> responseFuture) {
        SwingUtilities.invokeLater(() -> {
            if (request == null || responseFuture == null) {
                return;
            }
            activeElicitationRequest = request;
            activeElicitationFuture = responseFuture;

            ElicitationCard card = new ElicitationCard(request);
            card.setOutcomeHandler(this::settleElicitation);

            titleLabel.setText(
                    NbBundle.getMessage(UIBundle.class, "MSG_ElicitationRequested"));
            titleLabel.setIcon(ThemeManager.getIcon("help.svg", 16));

            String prompt = request.message();
            if (prompt == null || prompt.isBlank()) {
                prompt = request.schema() != null && request.schema().title() != null
                        ? request.schema().title() : "";
            }
            if (prompt.isBlank()) {
                contextLabel.setVisible(false);
            } else {
                contextLabel.setText(prompt);
                contextLabel.setVisible(true);
            }

            buttonRow.removeAll();
            for (JButton button : card.buttons()) {
                buttonRow.add(button);
            }

            elicitationBody.removeAll();
            JComponent form = card.form();
            if (form != null) {
                JScrollPane formScroll = new JScrollPane(form);
                formScroll.setBorder(null);
                formScroll.setOpaque(false);
                formScroll.getViewport().setOpaque(false);
                formScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
                int host = hostHeight.getAsInt();
                int chrome = titleLabel.getParent().getPreferredSize().height
                        + (contextLabel.isVisible()
                                ? contextLabel.getPreferredSize().height : 0)
                        + buttonRow.getPreferredSize().height
                        + panel.getInsets().top
                        + panel.getInsets().bottom;
                int stripCap = Math.max(120, host / 2);
                int formCap = Math.max(48, stripCap - chrome);
                int height = Math.min(form.getPreferredSize().height + 8, formCap);
                formScroll.setPreferredSize(new Dimension(0, height));
                formScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
                formScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
                elicitationBody.setAlignmentX(Component.LEFT_ALIGNMENT);
                elicitationBody.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
                elicitationBody.add(formScroll);
            }
            elicitationBody.setVisible(form != null);

            panel.setVisible(true);
            panel.scheduleWobble();
            onLayoutChanged.run();

            responseFuture.whenComplete(
                    (outcome, error) -> SwingUtilities.invokeLater(this::hideElicitation));
        });
    }

    /** Hides the elicitation parts; the strip itself is shared with permission requests. */
    void hideElicitation() {
        SwingUtilities.invokeLater(() -> {
            activeElicitationFuture = null;
            activeElicitationRequest = null;
            elicitationBody.removeAll();
            elicitationBody.setVisible(false);
            buttonRow.removeAll();
            panel.stopWobble();
            panel.setVisible(false);
            onLayoutChanged.run();
        });
    }

    /**
     * Completes the open elicitation and records the same result line the sidebar posts, so
     * answering in either surface leaves one identical trace in the thread.
     */
    private void settleElicitation(ElicitationOutcome outcome) {
        CompletableFuture<ElicitationOutcome> future = activeElicitationFuture;
        if (future == null || future.isDone()) {
            return;
        }
        ElicitationRequest request = activeElicitationRequest;
        future.complete(outcome);
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc == null) {
            return;
        }
        if (outcome.action() == Action.ACCEPT) {
            tc.getChatThreadPanel().addPermissionResult(
                    NbBundle.getMessage(UIBundle.class, "MSG_ElicitationAnswered",
                            ElicitationCard.summaryOf(request, outcome)),
                    true, null);
        } else if (outcome.action() == Action.DECLINE) {
            tc.getChatThreadPanel().addPermissionResult(
                    NbBundle.getMessage(UIBundle.class, "MSG_ElicitationDeclined"), false, null);
        }
    }

    /**
     * Adds the Show Diff button once file changes become available. File changes
     * are computed asynchronously, so the permission panel is shown first without
     * the button and this method is called when they are ready.
     */
    void refreshPermissionDiffButton(List<FileChange> fileChanges) {
        SwingUtilities.invokeLater(() -> {
            if (!panel.isVisible() || activePermissionFuture == null) {
                return;
            }
            // Drop any existing Show Diff button (e.g. a stale one from a prior request).
            for (Component c : buttonRow.getComponents()) {
                if (c instanceof JButton b && NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff").equals(b.getText())) {
                    buttonRow.remove(b);
                }
            }
            if (fileChanges != null && !fileChanges.isEmpty()) {
                // The diff parsed successfully after an async load; drop the
                // stale "Unable to parse diff preview." fallback message.
                if (permissionParseFailed) {
                    permissionParseFailed = false;
                    if (permissionBaseContext != null && !permissionBaseContext.isEmpty()) {
                        contextLabel.setText(StringUtils.abbreviateMiddle(permissionBaseContext, "...", 130));
                        contextLabel.setVisible(true);
                    } else {
                        contextLabel.setVisible(false);
                    }
                }
                ColorTheme theme = ThemeManager.getCurrentTheme();
                JButton showDiffBtn = createShowDiffButton(fileChanges, theme);
                buttonRow.add(showDiffBtn, 0);
            }
            buttonRow.revalidate();
            buttonRow.repaint();
        });
    }

    private JButton createShowDiffButton(List<FileChange> fileChanges, ColorTheme theme) {
        JButton showDiffBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff"));
        showDiffBtn.setFocusPainted(false);
        ButtonMnemonics.apply(showDiffBtn, 'D');
        showDiffBtn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.bubbleBorder(), 1),
                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
        showDiffBtn.addActionListener(e -> PermissionRequestPanel.openDiffView(fileChanges));
        return showDiffBtn;
    }
}
