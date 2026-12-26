package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.common.UIUtils;

import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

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
    private static final String PERM_TEXT_KEY = "permission.text";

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
                ? UIUtils.msg("MSG_PermissionAllowedOnce")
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
            // reference): intermediate messages that are later hidden or
            // blank-swept no longer break the grouping. Any visible message
            // bubble between two results still prevents the merge.
            JLabel lastLabel = findLastPermissionLabel();
            Boolean lastAllowed = lastLabel == null ? null : (Boolean) lastLabel.getClientProperty(PERM_ALLOWED_KEY);
            String lastText = lastLabel == null ? null : baseText(lastLabel);
            boolean sameResult = lastAllowed != null
                    && lastAllowed == allowed
                    && displayStatusText.equals(lastText);
            if (lastLabel != null && sameResult) {
                int count = count(lastLabel) + 1;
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

    /**
     * Folds separate permission-result rows that are now adjacent into one row with a count.
     * Any visible component between two rows breaks the run. Idempotent, and safe to call
     * after tool activity is combined.
     */
    void mergeAdjacent() {
        Component[] comps = messagesContainer.getComponents();
        List<Component> toRemove = new ArrayList<>();
        JLabel later = null;
        for (int i = comps.length - 1; i >= 0; i--) {
            Component c = comps[i];
            if (isSkippable(c)) {
                continue;
            }
            JLabel lbl = permissionLabel(c);
            if (lbl != null) {
                if (later != null && sameResult(later, lbl)) {
                    int total = count(later) + count(lbl);
                    later.putClientProperty(PERM_COUNT_KEY, total);
                    later.setText(baseText(later) + " \u00D7" + total);
                    toRemove.add(c);
                    if (i + 1 < comps.length && comps[i + 1] instanceof Box.Filler) {
                        toRemove.add(comps[i + 1]);
                    }
                } else {
                    later = lbl;
                }
                continue;
            }
            later = null;
        }
        if (!toRemove.isEmpty()) {
            for (Component c : toRemove) {
                messagesContainer.remove(c);
            }
            messagesContainer.revalidate();
        }
    }

    /** Fillers and invisible components (filtered/blank-swept bubbles, struts) never join a merge scan. */
    private static boolean isSkippable(Component c) {
        return c instanceof Box.Filler || !c.isVisible();
    }

    private static boolean sameResult(JLabel a, JLabel b) {
        Object aAllowed = a.getClientProperty(PERM_ALLOWED_KEY);
        Object bAllowed = b.getClientProperty(PERM_ALLOWED_KEY);
        return aAllowed != null && aAllowed.equals(bAllowed)
                && baseText(a).equals(baseText(b));
    }

    private static int count(JLabel lbl) {
        Object value = lbl.getClientProperty(PERM_COUNT_KEY);
        return value instanceof Integer n ? n : 1;
    }

    private static String baseText(JLabel lbl) {
        Object value = lbl.getClientProperty(PERM_TEXT_KEY);
        return value instanceof String s ? s : (lbl.getText() != null ? lbl.getText() : "");
    }

    /** Appends a permission-result bubble synchronously on the EDT without revalidating or scrolling. */
    void appendPermissionResultBubble(String displayStatusText, boolean allowed, int count) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color bg = theme.sunkenBackground();
        Color fg = theme.secondary2();

        int safeCount = Math.max(1, count);
        JLabel lbl = new JLabel(safeCount > 1 ? displayStatusText + " \u00D7" + safeCount : displayStatusText,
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
        lbl.putClientProperty(PERM_TEXT_KEY, displayStatusText);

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
            if (isSkippable(c)) {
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
        return new PermissionSnapshot(baseText(lbl), Boolean.TRUE.equals(allowed),
                count != null ? count : 1);
    }

    record PermissionSnapshot(String text, boolean allowed, int count) {
    }
}
