package github.anandb.netbeans.ui.components.permission;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

import com.fasterxml.jackson.databind.JsonNode;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.ToolContextExtractor;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.StartTruncatingLabel;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.FitEditorPane;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Prompt row for a permission request, including clamping, toggle and tool context. */
final class PermissionPromptView {

    /** Max prompt lines shown before truncating with a "Show more" toggle. */
    private static final int MAX_PROMPT_LINES = 5;

    private final JPanel messageRow;
    private final JPanel promptWrapper;
    private final FitEditorPane promptLabel;

    /** Full, untruncated prompt text for the active request. */
    private String promptFullText = "";

    /** True when the truncated prompt has been expanded via the toggle. */
    private boolean promptExpanded;

    /** "Show more"/"Show less" toggle, present only when the prompt was clamped. */
    private JButton promptToggle;

    PermissionPromptView() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        messageRow = new JPanel(new BorderLayout(8, 0)) {
            @Override
            public Dimension getMinimumSize() {
                return getPreferredSize();
            }
        };
        messageRow.setOpaque(false);
        JLabel iconLabel = new JLabel(ThemeManager.getIcon("shield.svg", 18));
        iconLabel.setAlignmentY(Component.TOP_ALIGNMENT);
        messageRow.add(iconLabel, BorderLayout.WEST);

        promptLabel = FitEditorPane.createHtmlPane(" ", null, "system", false);
        promptLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        promptLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
        promptLabel.setForeground(theme.permissionTitle());
        promptLabel.setAlignmentY(Component.TOP_ALIGNMENT);

        promptWrapper = new JPanel();
        promptWrapper.setLayout(new BoxLayout(promptWrapper, BoxLayout.Y_AXIS));
        promptWrapper.setOpaque(false);
        promptWrapper.add(promptLabel);
        messageRow.add(promptWrapper, BorderLayout.CENTER);
        messageRow.setAlignmentX(Component.LEFT_ALIGNMENT);
    }

    JPanel component() {
        return messageRow;
    }

    /**
     * Sets the prompt text, truncating it to {@link #MAX_PROMPT_LINES} lines with a
     * "Show more" toggle when the message is longer. Keeps a verbose agent prompt
     * from crowding out the body and the decision buttons.
     */
    void setPrompt(String text) {
        promptFullText = text == null ? "" : text;
        promptExpanded = false;
        removePromptToggle();
        if (countPromptLines(promptFullText) > MAX_PROMPT_LINES) {
            setPromptHtml(clampedPromptText());
            addPromptToggle();
        } else {
            setPromptHtml(promptFullText);
        }
    }

    /** Renders the prompt and injects a tool-context row when the prompt carries its marker. */
    void setPrompt(String prompt, JsonNode toolCall) {
        while (promptWrapper.getComponentCount() > 1) {
            promptWrapper.remove(1); // remove old context label
        }

        String context = toolCall != null ?
            ToolContextExtractor.extractToolContext(toolCall, Integer.MAX_VALUE) : null;
        String contextLabelText = NbBundle.getMessage(UIBundle.class, "LBL_ContextLabel");
        String splitToken = "\n<b>" + contextLabelText
                + ":</b> <font face=\"monospace\" color=\"#F44336\"></font>\n";

        if (context != null && !context.isEmpty() && prompt.contains(splitToken)) {
            // Split the prompt to inject the context label
            String[] parts = prompt.split(Pattern.quote(splitToken));
            setPrompt(parts[0]);

            JPanel contextRow = new JPanel(new BorderLayout(4, 0));
            contextRow.setOpaque(false);
            contextRow.setAlignmentX(Component.LEFT_ALIGNMENT);

            JLabel prefixLabel = new JLabel("<html><b>" + contextLabelText + ":</b> </html>");
            prefixLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
            prefixLabel.setForeground(ThemeManager.getCurrentTheme().permissionTitle());
            contextRow.add(prefixLabel, BorderLayout.WEST);

            StartTruncatingLabel contextLabel = new StartTruncatingLabel(context);
            contextLabel.setFont(ThemeManager.getPermissionMonospaceFont().deriveFont(Font.PLAIN));
            contextLabel.setForeground(new Color(0xF44336));
            contextRow.add(contextLabel, BorderLayout.CENTER);

            promptWrapper.add(contextRow);

            if (parts.length > 1) {
                String suffixHtml = "<html>" + parts[1].replace("\n", "<br>") + "</html>";
                FitEditorPane suffixLabel = FitEditorPane.createHtmlPane(suffixHtml, null, "system", false);
                suffixLabel.setBorder(BorderFactory.createEmptyBorder(8, 0, 8, 0));
                suffixLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
                suffixLabel.setForeground(ThemeManager.getCurrentTheme().permissionTitle());
                promptWrapper.add(suffixLabel);
            }
        } else {
            setPrompt(prompt);
        }
    }

    private static int countPromptLines(String text) {
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    /** First {@link #MAX_PROMPT_LINES} source lines with a trailing ellipsis. */
    private String clampedPromptText() {
        StringBuilder sb = new StringBuilder();
        int line = 0;
        for (int i = 0; i < promptFullText.length() && line < MAX_PROMPT_LINES; i++) {
            char c = promptFullText.charAt(i);
            sb.append(c);
            if (c == '\n') {
                line++;
            }
        }
        return sb.toString().stripTrailing() + " \u2026";
    }

    private void setPromptHtml(String plainText) {
        promptLabel.setText("<html>" + plainText.replace("\n", "<br>") + "</html>");
    }

    private void addPromptToggle() {
        promptToggle = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowMorePrompt"));
        promptToggle.setBorder(BorderFactory.createEmptyBorder(2, 0, 4, 0));
        promptToggle.setContentAreaFilled(false);
        promptToggle.setBorderPainted(false);
        promptToggle.setFocusPainted(false);
        promptToggle.setOpaque(false);
        promptToggle.setForeground(ThemeManager.getCurrentTheme().permissionAccent());
        promptToggle.setFont(promptLabel.getFont().deriveFont(Font.PLAIN));
        promptToggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        promptToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        promptToggle.addActionListener(e -> togglePromptExpanded());
        promptWrapper.add(promptToggle, 1);
    }

    private void removePromptToggle() {
        if (promptToggle != null) {
            Container parent = promptToggle.getParent();
            if (parent != null) {
                parent.remove(promptToggle);
            }
            promptToggle = null;
        }
    }

    private void togglePromptExpanded() {
        promptExpanded = !promptExpanded;
        if (promptExpanded) {
            setPromptHtml(promptFullText);
            promptToggle.setText(NbBundle.getMessage(UIBundle.class, "BTN_ShowLessPrompt"));
        } else {
            setPromptHtml(clampedPromptText());
            promptToggle.setText(NbBundle.getMessage(UIBundle.class, "BTN_ShowMorePrompt"));
        }
        promptWrapper.revalidate();
        promptWrapper.repaint();
    }
}
