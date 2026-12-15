package github.anandb.netbeans.ui.chat;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.GridBagConstraints;
import java.awt.Insets;

import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;

import org.openide.util.NbBundle;

import java.util.logging.Level;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.components.UIUtils;
import github.anandb.netbeans.ui.components.RoundedPanel;

/**
 * Package-private helper that extracts theme/appearance logic from {@link MessageBubble}.
 */
// DSL-LEAF: not a controller — applies theme colors/icons to the bubble shell
// (user avatar, TTF label). Migration target: BubbleAvatarSpec; theme
// re-application hook stays imperative (ThemeManager rebind).
public class BubbleThemeApplier {

    private static final Color TRANSPARENT = new Color(0, 0, 0, 0);

    private final MessageBubble owner;
    private final JPanel segments;
    private final JPanel bubblePanel;
    private final String messageId;
    private final String role;

    BubbleThemeApplier(MessageBubble owner, JPanel segments, JPanel bubblePanel,
                       String messageId, String role) {
        this.owner = owner;
        this.segments = segments;
        this.bubblePanel = bubblePanel;
        this.messageId = messageId;
        this.role = role;
    }

    /**
     * Apply background color and RoundedPanel base color for a message bubble.
     *
     * @param theme the current theme
     * @param type  the message type (user, error, assistant, tool, thought)
     */
    void applyBubbleTheme(ColorTheme theme, String type) {
        applyBubbleTheme(theme, type, null);
    }

    /**
     * Applies the bubble fill and, for a notice with a severity, its left accent capsule.
     * The accent reuses the card-bar motif already used by queued messages and apply
     * actions: info is the theme accent, warning the yellow token, error the dedicated
     * red token; {@code null} (a plugin-authored notice with no severity) draws no bar.
     */
    void applyBubbleTheme(ColorTheme theme, String type, Level noticeSeverity) {
        Color bgColor;
        if (null == type) {
            bgColor = TRANSPARENT;
        } else bgColor = switch (type) {
            case "assistant" -> theme.bubbleAssistant();
            case "user" -> theme.bubbleUser();
            case "error" -> theme.errorBackground();
            case "info" -> theme.sunkenBackground();
            // Notices are plugin-authored cards, not permission prompts: a dedicated
            // fixed tint (like the chat bubbles) that no LaF key can turn brown or grey.
            case "notice" -> theme.noticeBackground() != null
                    ? theme.noticeBackground() : theme.sunkenBackground();
            default -> TRANSPARENT;
        };

        owner.setBackground(theme.sunkenBackground());
        owner.setOpaque(true);

        bubblePanel.setBackground(bgColor);
        bubblePanel.setOpaque(true);
        segments.setBackground(bgColor);
        segments.setOpaque(false);

        if (bubblePanel instanceof RoundedPanel rp) {
            // Both chat cards keep the default 1px hairline; no shadows anywhere.
            rp.setBaseColor(bgColor);
            rp.setOpaque(false);
            if ("notice".equals(type)) {
                rp.setLeftAccent(noticeAccent(theme, noticeSeverity));
            }
        }
    }

    /** Severity to accent-capsule color; null when the notice carries no severity. */
    static Color noticeAccent(ColorTheme theme, Level severity) {
        if (severity == null || Level.OFF.equals(severity)) {
            return null;
        }
        if (Level.WARNING.equals(severity)) {
            return theme.yellow();
        }
        if (Level.SEVERE.equals(severity)) {
            return theme.noticeErrorAccent();
        }
        return theme.accent();
    }

    /**
     * Creates the user avatar label with click-to-copy behavior.
     * Used when the avatar is positioned outside the bubble (LEFT or RIGHT).
     */
    JLabel createUserAvatar() {
        Icon userIcon = UIUtils.loadUserIcon(44);
        JLabel userLabel = new JLabel(userIcon);
        userLabel.setBorder(new EmptyBorder(10, 8, 0, 10));
        userLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        userLabel.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_CopyToInput"));

        userLabel.addMouseListener(new MessageCopyMouseAdapter(
            userLabel,
            userIcon,
            ThemeManager.getIcon("copy.svg", 44),
            ThemeManager.getIcon("check.svg", 44),
            messageId, role, owner
        ));
        return userLabel;
    }

    /**
     * Creates and adds a TTFT (time-to-first-token) label with elapsed time formatting.
     */
    void setResponseTimeMs(long ms) {
        if (ms <= 0) return;
        String label = formatElapsed(ms);
        JLabel ttftLabel = new JLabel(label);
        ttftLabel.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_TimeToFirstToken", label));
        ttftLabel.setFont(ThemeManager.getFont().deriveFont(10f));
        ttftLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        ttftLabel.setBorder(new EmptyBorder(0, 0, 0, 12));
        owner.add(ttftLabel, UIUtils.createGbc(0, 1, 1.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.SOUTHEAST,
                new Insets(0, 12, 2, 12)));
        owner.revalidate();
    }

    public static String formatElapsed(long ms) {
        if (ms < 10000) return String.format("%.1fs", ms / 1000.0);
        if (ms < 60000) return String.format("%ds", ms / 1000);
        long mins = ms / 60000;
        long secs = (ms % 60000) / 1000;
        return String.format("%dm %ds", mins, secs);
    }
}
