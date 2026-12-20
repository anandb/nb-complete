package github.anandb.netbeans.ui.components.permission;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;

import com.fasterxml.jackson.databind.JsonNode;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.support.XmlUtils;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Builds the file-list, diff-error and execute-command rows for a permission request. */
final class PermissionContentBlocks {

    private PermissionContentBlocks() {
    }

    /**
     * Runs on EDT. Builds the file-list UI rows from the pre-computed
     * FileChange list produced by {@link PermissionDiffLoader}.
     */
    static void populateFileListUI(JPanel contentBlocks, List<FileChange> expanded) {
        // Count occurrences per file path to detect duplicates
        Map<String, Integer> pathCount = new HashMap<>();
        for (FileChange fc : expanded) {
            pathCount.merge(fc.filePath(), 1, Integer::sum);
        }

        ColorTheme theme = ThemeManager.getCurrentTheme();
        Font monoFont = ThemeManager.getPermissionMonospaceFont();

        // Track per-file hunk index
        Map<String, Integer> hunkIndex = new HashMap<>();

        for (int i = 0; i < expanded.size(); i++) {
            FileChange fc = expanded.get(i);
            if (i > 0) contentBlocks.add(Box.createVerticalStrut(4));

            JPanel row = new JPanel(new BorderLayout(4, 0));
            row.setBorder(BorderFactory.createEmptyBorder(0, 0, 2, 0));
            row.setOpaque(false);

            String dispPath = PermissionDiffLoader.displayPath(fc.filePath());
            String name = new File(fc.filePath()).getName();
            int count = pathCount.getOrDefault(fc.filePath(), 1);
            if (count > 1) {
                int n = hunkIndex.merge(fc.filePath(), 1, Integer::sum);
                name = name + " (H" + n + ")";
            }

            // Show filename prominently, parent path greyed out
            JLabel nameLabel = new JLabel();
            nameLabel.setIcon(ThemeManager.getIcon("file.svg", 14));
            nameLabel.setIconTextGap(6);
            nameLabel.setToolTipText(fc.filePath());

            String parent = dispPath.substring(0, Math.max(0, dispPath.length() - new File(fc.filePath()).getName().length()));
            String fnameHex = Integer.toHexString(theme.permissionFilename().getRGB() & 0xFFFFFF);
            String pathHex = Integer.toHexString(theme.permissionPath().getRGB() & 0xFFFFFF);
            if (!parent.isEmpty() && !parent.equals(new File(fc.filePath()).getName())) {
                nameLabel.setText("<html><font color='#" + fnameHex
                        + "'><b>" + XmlUtils.escapeHtml(name) + "</b></font> <font color='#"
                        + pathHex + "'>" + XmlUtils.escapeHtml(parent) + "</font></html>");
            } else {
                nameLabel.setText("<html><font color='#" + fnameHex
                        + "'><b>" + XmlUtils.escapeHtml(name) + "</b></font></html>");
            }

            String statusStr = "(" + fc.status() + ")";
            JLabel statusLabel = new JLabel(statusStr);
            statusLabel.setFont(monoFont);
            statusLabel.setForeground(statusColor(fc.status()));

            row.add(nameLabel, BorderLayout.CENTER);
            row.add(statusLabel, BorderLayout.EAST);
            contentBlocks.add(row);
        }
    }

    static void showUnparseableDiffMessage(JPanel contentBlocks) {
        JLabel msgLabel = new JLabel(
                NbBundle.getMessage(UIBundle.class, "MSG_UnparseableDiffPreview"));
        msgLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        row.setOpaque(false);
        row.add(msgLabel);
        contentBlocks.add(row);
    }

    /** Builds context for execute (bash) tool calls: shows command + workdir. */
    static void buildExecuteContext(JPanel contentBlocks, JsonNode toolCall) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Font monoFont = ThemeManager.getPermissionMonospaceFont();
        String command = null;
        String workdir = null;

        // Extract from rawInput (ACP permission format)
        if (toolCall.has("rawInput") && toolCall.get("rawInput").isObject()) {
            JsonNode rawInput = toolCall.get("rawInput");
            if (rawInput.has("command")) command = rawInput.get("command").asText();
            if (rawInput.has("workdir")) workdir = rawInput.get("workdir").asText();
        }
        // Fallback to args
        if (command == null && (toolCall.has("args") || toolCall.has("arguments"))) {
            JsonNode args = toolCall.has("args") ? toolCall.get("args") : toolCall.get("arguments");
            if (args.has("command")) command = args.get("command").asText();
            if (args.has("workdir")) workdir = args.get("workdir").asText();
        }

        if (command == null) return;

        // Command row
        JPanel cmdRow = new JPanel(new BorderLayout(4, 0));
        cmdRow.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        cmdRow.setOpaque(false);
        JLabel cmdIcon = new JLabel(ThemeManager.getIcon("tool.svg", 14));
        cmdIcon.setVerticalAlignment(SwingConstants.TOP);

        JTextArea cmdText = new JTextArea(command);
        cmdText.setEditable(false);
        cmdText.setLineWrap(true);
        cmdText.setWrapStyleWord(true);
        cmdText.setFont(monoFont);
        cmdText.setForeground(theme.permissionFilename());
        cmdText.setOpaque(false);
        cmdText.setBackground(new Color(0, 0, 0, 0));
        cmdText.setBorder(null);
        cmdText.setToolTipText(command);

        cmdRow.add(cmdIcon, BorderLayout.WEST);
        cmdRow.add(cmdText, BorderLayout.CENTER);
        contentBlocks.add(cmdRow);

        // Workdir row (if available)
        if (workdir != null && !workdir.isEmpty()) {
            JPanel wdRow = new JPanel(new BorderLayout(4, 0));
            wdRow.setOpaque(false);
            // Indent with empty label of icon width
            JLabel wdIcon = new JLabel(ThemeManager.getIcon("file.svg", 14));
            wdIcon.setVerticalAlignment(SwingConstants.TOP);

            String dispWd = PermissionDiffLoader.displayPath(workdir);
            JTextArea wdText = new JTextArea(dispWd);
            wdText.setEditable(false);
            wdText.setLineWrap(true);
            wdText.setWrapStyleWord(true);
            wdText.setFont(monoFont);
            wdText.setForeground(theme.permissionPath());
            wdText.setOpaque(false);
            wdText.setBackground(new Color(0, 0, 0, 0));
            wdText.setBorder(null);
            wdText.setToolTipText(workdir);

            wdRow.add(wdIcon, BorderLayout.WEST);
            wdRow.add(wdText, BorderLayout.CENTER);
            contentBlocks.add(wdRow);
        }
    }

    private static Color statusColor(char status) {
        return switch (status) {
            case 'A' -> new Color(0x28a745);
            case 'D' -> new Color(0xd73a49);
            default -> new Color(0x0366d6);
        };
    }
}
