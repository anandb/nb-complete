package github.anandb.netbeans.ui.components.collapsible;

import github.anandb.netbeans.ui.common.UIUtils;

import java.awt.Color;
import java.util.logging.Level;

import javax.swing.BorderFactory;
import javax.swing.Icon;

import github.anandb.netbeans.ui.components.messagebubble.BubbleThemeApplier;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * A collapsible card for displaying ACP and harness {@code <system-notice>} entries.
 *
 * <p>Reuses {@link CollapsibleActivityPane}'s lazy body materialization so collapsed
 * notices (especially verbose background-job outputs on session reload) pay no text-layout
 * cost until the user expands them, while keeping the notice card tint and severity left
 * accent capsule from {@link BubbleThemeApplier#noticeAccent}.</p>
 */
// DSL-LEAF: keep imperative, wrap via UI.of(...) — extends CollapsibleActivityPane;
// notice card with severity accent and lazy JTextArea body.
public class CollapsibleNoticePane extends CollapsibleActivityPane {

    private static final long serialVersionUID = 1L;
    private static final int MAX_HEADER_SUMMARY_CHARS = 200;

    private final Level severity;

    public CollapsibleNoticePane(String title, String content, Level severity, boolean expandedAtStart) {
        super(title, content, resolveAccentOrDefault(severity), expandedAtStart, false);
        this.severity = severity;

        // The base constructor cannot call the overridden title hooks before
        // this subclass is initialized; re-apply the title now that severity
        // is set (also installs the severity icon via getHeaderIcon).
        setTitle(title);
        applyPreviewTooltip(content != null ? content : "");
        updateAppearance();
    }

    /**
     * Builds the header title passed to {@link BaseCollapsiblePane}: always starts with
     * the common {@code System Notice} label, followed by the explicit notice title when
     * present or a compact line count for multiline notices so verbose bodies never
     * clutter the collapsed header.
     */
    public static String buildHeaderTitle(String explicitTitle, String content) {
        String title = firstNonBlankLine(explicitTitle);
        if (!title.isEmpty()) {
            return "notice " + title;
        }
        int lines = countLines(content);
        if (lines > 1) {
            return "notice " + UIUtils.msg("LBL_NoticeLines", lines);
        }
        return UIUtils.msg("LBL_TagNotice");
    }

    private static int countLines(String text) {
        if (text == null) {
            return 0;
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return 0;
        }
        int lines = 1;
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    private static String firstNonBlankLine(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int len = text.length();
        int lineStart = 0;
        while (lineStart < len) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = len;
            }
            String candidate = text.substring(lineStart, lineEnd).replace('\r', ' ').replace('\t', ' ').strip();
            if (!candidate.isEmpty()) {
                return candidate.length() > MAX_HEADER_SUMMARY_CHARS
                        ? candidate.substring(0, MAX_HEADER_SUMMARY_CHARS)
                        : candidate;
            }
            lineStart = lineEnd + 1;
        }
        return "";
    }

    private static Color resolveAccentOrDefault(Level severity) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color accent = BubbleThemeApplier.noticeAccent(theme, severity);
        return accent != null ? accent : theme.accent();
    }

    private static Icon resolveNoticeIcon(Level severity) {
        if (Level.WARNING.equals(severity) || Level.SEVERE.equals(severity)) {
            return ThemeManager.getIcon("warning.svg", 16);
        }
        return ThemeManager.getIcon("info.svg", 16);
    }

    private void applyPreviewTooltip(String content) {
        String preview = firstNonBlankLine(content);
        header.setToolTipText(preview.isEmpty() ? null : preview);
    }

    @Override
    protected boolean isThinkingTitle(String title) {
        return false;
    }

    @Override
    protected String normalizeHeaderTitle(String rawTitle) {
        return rawTitle == null ? "" : rawTitle.trim();
    }

    @Override
    protected Icon getHeaderIcon(String title) {
        return resolveNoticeIcon(severity);
    }

    @Override
    public void setContent(String content) {
        super.setContent(content);
        applyPreviewTooltip(content != null ? content : "");
    }

    @Override
    protected final void updateAppearance() {
        super.updateBaseAppearance();
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color noticeBg = theme.noticeBackground() != null
                ? theme.noticeBackground() : theme.sunkenBackground();
        setBaseColor(noticeBg);
        setLeftAccent(BubbleThemeApplier.noticeAccent(theme, severity));
        header.setBackground(noticeBg);
        header.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        contentPanel.setBackground(noticeBg);
        contentPanel.setBorder(BorderFactory.createEmptyBorder(0, 6, 4, 6));
    }

    @Override
    protected Color getDefaultHeaderBackground() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        return theme.noticeBackground() != null ? theme.noticeBackground() : theme.sunkenBackground();
    }

    @Override
    protected Icon getDefaultIcon() {
        return resolveNoticeIcon(severity);
    }
}
