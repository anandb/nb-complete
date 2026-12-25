package github.anandb.netbeans.ui.components.permission;

import java.awt.event.ActionListener;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.openide.awt.Notification;
import org.openide.awt.NotificationDisplayer;

import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Posts a NetBeans IDE notification when a permission or elicitation prompt is waiting for the
 * user while the assistant sidebar is collapsed (closed or minimized).
 */
public final class PermissionNotifier {

    @FunctionalInterface
    interface NotificationSink {
        Notification show(String title, String details, ActionListener onClick);
    }

    private final BooleanSupplier sidebarCollapsed;
    private final Runnable revealAssistant;
    private final NotificationSink sink;
    private Notification activeNotification;

    public PermissionNotifier(BooleanSupplier sidebarCollapsed, Runnable revealAssistant) {
        this(sidebarCollapsed, revealAssistant, PermissionNotifier::showViaDisplayer);
    }

    PermissionNotifier(BooleanSupplier sidebarCollapsed, Runnable revealAssistant,
            NotificationSink sink) {
        this.sidebarCollapsed = Objects.requireNonNull(sidebarCollapsed, "sidebarCollapsed");
        this.revealAssistant = Objects.requireNonNull(revealAssistant, "revealAssistant");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /** Returns a notifier that never shows notifications; used when no window host is attached. */
    public static PermissionNotifier noop() {
        return new PermissionNotifier(() -> false, () -> { }, (t, d, l) -> null);
    }

    /**
     * Shows a high-priority IDE notification for a pending permission request when the sidebar is
     * collapsed.
     *
     * @return {@code true} if a notification was posted; {@code false} if the sidebar is visible
     */
    public boolean notifyPermission() {
        return notifyIfCollapsed(
                UIUtils.msg("TITLE_PermissionNotification"),
                UIUtils.msg("MSG_PermissionWaiting"));
    }

    /**
     * Shows a high-priority IDE notification for a pending elicitation request when the sidebar is
     * collapsed.
     *
     * @return {@code true} if a notification was posted; {@code false} if the sidebar is visible
     */
    public boolean notifyElicitation() {
        return notifyIfCollapsed(
                UIUtils.msg("TITLE_ElicitationNotification"),
                UIUtils.msg("MSG_ElicitationWaiting"));
    }

    /** Clears the currently displayed notification, if any. */
    public void clear() {
        if (SwingUtilities.isEventDispatchThread()) {
            clearOnEdt();
        } else {
            SwingUtilities.invokeLater(this::clearOnEdt);
        }
    }

    private boolean notifyIfCollapsed(String title, String details) {
        if (!sidebarCollapsed.getAsBoolean()) {
            return false;
        }
        clearOnEdt();
        ActionListener onClick = e -> {
            clearOnEdt();
            revealAssistant.run();
        };
        activeNotification = sink.show(title, details, onClick);
        return activeNotification != null;
    }

    private void clearOnEdt() {
        Notification current = activeNotification;
        activeNotification = null;
        if (current != null) {
            current.clear();
        }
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
