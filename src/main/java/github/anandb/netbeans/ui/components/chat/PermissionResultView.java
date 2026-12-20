package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

import org.openide.util.NbBundle;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.RoundedPanel;
import github.anandb.netbeans.ui.components.permission.PermissionOption;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Renders permission decisions inside the chat thread and merges consecutive results.
 */
final class PermissionResultView {

    /** Client-property keys stored on permission result labels. */
    private static final String PERM_ALLOWED_KEY = "permission.allowed";
    private static final String PERM_COUNT_KEY = "permission.count";

    private final JPanel messagesContainer;
    private final Runnable scrollToBottom;

    PermissionResultView(JPanel messagesContainer, Runnable scrollToBottom) {
        this.messagesContainer = messagesContainer;
        this.scrollToBottom = scrollToBottom;
    }

    void addPermissionResult(String statusText, boolean allowed) {
        addPermissionResult(statusText, allowed, null);
    }

    /**
     * Adds a permission decision to the thread. {@code optionId} is the machine-readable
     * answer (for example {@code allow_once}); the once-variant is detected from it rather
     * than from the displayed name, because the name is prose the harness chooses and may
     * be translated, renamed or absent.
     */
    void addPermissionResult(String statusText, boolean allowed, String optionId) {
        final String displayStatusText = PermissionOption.isAllowOnceId(optionId)
                ? NbBundle.getMessage(UIBundle.class, "MSG_PermissionAllowedOnce")
                : statusText;

        SwingUtilities.invokeLater(() -> {
            ColorTheme theme = ThemeManager.getCurrentTheme();
            // Match the collapsed tool/thought header style: neutral sunken
            // background, muted foreground, plain smaller font. The icon (check
            // vs x) distinguishes allow from deny without colored bars.
            Color bg = theme.sunkenBackground();
            Color fg = theme.secondary2();

            // Merge consecutive same-allowed results into a single bubble.
            // Resolved by scanning the container (not by a cached label
            // reference): intermediate messages that are later hidden,
            // blank-swept or combined no longer break the grouping. A visible
            // user/assistant bubble between two results still prevents merge;
            // tool/thought activity does not.
            JLabel lastLabel = findLastPermissionLabel();
            Boolean lastAllowed = lastLabel == null ? null : (Boolean) lastLabel.getClientProperty(PERM_ALLOWED_KEY);
            boolean sameAllowed = lastAllowed != null && lastAllowed == allowed;
            if (lastLabel != null && sameAllowed) {
                int count = (Integer) lastLabel.getClientProperty(PERM_COUNT_KEY) + 1;
                lastLabel.putClientProperty(PERM_COUNT_KEY, count);
                lastLabel.setText(displayStatusText + " \u00D7" + count);
                lastLabel.getParent().revalidate();
                scrollToBottom.run();
                return;
            }

            appendPermissionResultBubble(displayStatusText, allowed, 1);
            messagesContainer.revalidate();
            scrollToBottom.run();
        });
    }

    /** Appends a permission-result bubble synchronously on the EDT without revalidating or scrolling. */
    void appendPermissionResultBubble(String displayStatusText, boolean allowed, int count) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color bg = theme.sunkenBackground();
        Color fg = theme.secondary2();

        JLabel lbl = new JLabel(displayStatusText,
                ThemeManager.getIcon(allowed ? "check.svg" : "x.svg", 16),
                SwingConstants.LEFT);
        lbl.setIconTextGap(8);
        lbl.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN,
                ThemeManager.getFont().getSize() - 1f));
        lbl.setForeground(fg);
        lbl.setOpaque(true);
        lbl.setBackground(bg);

        lbl.putClientProperty(PERM_ALLOWED_KEY, allowed);
        lbl.putClientProperty(PERM_COUNT_KEY, Math.max(1, count));

        RoundedPanel rp = new RoundedPanel(12);
        rp.setLayout(new BorderLayout());
        rp.setBackground(bg);
        rp.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 10));
        rp.add(lbl, BorderLayout.CENTER);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.setBorder(BorderFactory.createEmptyBorder(4, 20, 4, 20));
        wrapper.setAlignmentX(Component.LEFT_ALIGNMENT);
        wrapper.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        wrapper.add(rp, BorderLayout.CENTER);

        messagesContainer.add(wrapper);
        messagesContainer.add(Box.createVerticalStrut(4));
    }

    /**
     * Scans the message container backwards and returns the label of the
     * closest preceding permission-result bubble, or {@code null} when the
     * merge should not happen.
     *
     * <p>Invisible components (filtered/blank-swept bubbles, struts) are
     * skipped. Any visible message bubble stops the scan — its content
     * belongs between the two permission results.</p>
     */
    private JLabel findLastPermissionLabel() {
        Component[] comps = messagesContainer.getComponents();
        for (int i = comps.length - 1; i >= 0; i--) {
            Component c = comps[i];
            if (c instanceof Box.Filler || !c.isVisible()) {
                continue;
            }
            JLabel lbl = permissionLabel(c);
            if (lbl != null) {
                return lbl;
            }
            if (c instanceof MessageBubble) {
                return null;
            }
        }
        return null;
    }

    /** Unwraps the tagged permission label from a container component, if any. */
    private static JLabel permissionLabel(Component c) {
        if (c instanceof JPanel p && p.getComponentCount() == 1) {
            Component inner = p.getComponent(0);
            if (inner instanceof RoundedPanel rp && rp.getComponentCount() == 1
                    && rp.getComponent(0) instanceof JLabel lbl
                    && lbl.getClientProperty(PERM_ALLOWED_KEY) != null) {
                return lbl;
            }
        }
        return null;
    }

    /** Reads a cached permission entry from a container component, or null when absent. */
    PermissionSnapshot snapshot(Component c) {
        JLabel lbl = permissionLabel(c);
        if (lbl == null) {
            return null;
        }
        Boolean allowed = (Boolean) lbl.getClientProperty(PERM_ALLOWED_KEY);
        Integer count = (Integer) lbl.getClientProperty(PERM_COUNT_KEY);
        return new PermissionSnapshot(lbl.getText(), Boolean.TRUE.equals(allowed),
                count != null ? count : 1);
    }

    record PermissionSnapshot(String text, boolean allowed, int count) {
    }
}
