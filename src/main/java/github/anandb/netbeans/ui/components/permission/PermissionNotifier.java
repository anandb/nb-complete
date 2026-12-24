package github.anandb.netbeans.ui.components.permission;

import java.awt.event.ActionListener;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.openide.awt.Notification;
import org.openide.awt.NotificationDisplayer;

import github.anandb.netbeans.pattern.HtmlStripPatterns;
import github.anandb.netbeans.pattern.WhitespacePattern;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Posts a NetBeans IDE notification when a permission or elicitation prompt is waiting for the
 * user while the assistant sidebar is closed/minimized or the IDE window is minimized.
 */
public final class PermissionNotifier {

    private static final int MAX_DETAIL_CHARS = 160;

    @FunctionalInterface
    interface NotificationSink {
        Notification show(String title, String details, ActionListener onClick);
    }

    private final BooleanSupplier hiddenOrMinimized;
    private final Runnable revealAssistant;
    private final NotificationSink sink;
    private Notification activeNotification;

    public PermissionNotifier(BooleanSupplier hiddenOrMinimized, Runnable revealAssistant) {
        this(hiddenOrMinimized, revealAssistant, PermissionNotifier::showViaDisplayer);
    }

    PermissionNotifier(BooleanSupplier hiddenOrMinimized, Runnable revealAssistant,
            NotificationSink sink) {
        this.hiddenOrMinimized = Objects.requireNonNull(hiddenOrMinimized, "hiddenOrMinimized");
        this.revealAssistant = Objects.requireNonNull(revealAssistant, "revealAssistant");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /** Returns a notifier that never shows notifications; used when no window host is attached. */
    public static PermissionNotifier noop() {
        return new PermissionNotifier(() -> false, () -> { }, (t, d, l) -> null);
    }

    /**
     * Shows a high-priority IDE notification for a pending permission request when the sidebar or
     * IDE window is closed or minimized.
     *
     * @param detail short description of the requested action
     * @return {@code true} if a notification was posted; {@code false} if the sidebar is visible
     */
    public boolean notifyPermission(String detail) {
        return notifyIfHidden(
                UIUtils.msg("TITLE_PermissionNotification"),
                sanitize(detail, UIUtils.msg("MSG_PermissionRequested")));
    }

    /**
     * Shows a high-priority IDE notification for a pending elicitation request when the sidebar or
     * IDE window is closed or minimized.
     *
     * @param detail short description of the requested input
     * @return {@code true} if a notification was posted; {@code false} if the sidebar is visible
     */
    public boolean notifyElicitation(String detail) {
        return notifyIfHidden(
                UIUtils.msg("TITLE_ElicitationNotification"),
                sanitize(detail, UIUtils.msg("MSG_ElicitationRequested")));
    }

    /** Clears the currently displayed notification, if any. */
    public void clear() {
        if (SwingUtilities.isEventDispatchThread()) {
            clearOnEdt();
        } else {
            SwingUtilities.invokeLater(this::clearOnEdt);
        }
    }

    private boolean notifyIfHidden(String title, String details) {
        if (!hiddenOrMinimized.getAsBoolean()) {
            return false;
        }
        clearOnEdt();
        ActionListener onClick = e -> {
            clearOnEdt();
            revealAssistant.run();
        };
        activeNotification = sink.show(title, details, onClick);
        return true;
    }

    private void clearOnEdt() {
        Notification current = activeNotification;
        activeNotification = null;
        if (current != null) {
            current.clear();
        }
    }

    static String sanitize(String text, String fallback) {
        if (text == null) {
            return fallback;
        }
        String plain = WhitespacePattern.collapseToSingleSpaces(HtmlStripPatterns.stripHtml(text));
        if (plain.isEmpty()) {
            return fallback;
        }
        if (plain.length() <= MAX_DETAIL_CHARS) {
            return plain;
        }
        return plain.substring(0, MAX_DETAIL_CHARS - 1).stripTrailing() + "…";
    }

    private static Notification showViaDisplayer(
            String title, String details, ActionListener onClick) {
        NotificationDisplayer displayer = NotificationDisplayer.getDefault();
        if (displayer == null) {
            return null;
        }
        return displayer.notify(
                title,
                NotificationDisplayer.Priority.HIGH.getIcon(),
                details,
                onClick,
                NotificationDisplayer.Priority.HIGH);
    }
}
