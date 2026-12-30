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
 * user and may be missed: the assistant sidebar is collapsed (closed or minimized), is not the
 * active component, or no IDE window is focused. Notifications never steal focus from the
 * editor or another application; the user clicks through to reveal the assistant.
 */
public final class PermissionNotifier {

    @FunctionalInterface
    interface NotificationSink {
        Notification show(String title, String details, ActionListener onClick);
    }

    private final BooleanSupplier attentionNeeded;
    private final Runnable revealAssistant;
    private final NotificationSink sink;
    private Notification activeNotification;

    public PermissionNotifier(BooleanSupplier attentionNeeded, Runnable revealAssistant) {
        this(attentionNeeded, revealAssistant, PermissionNotifier::showViaDisplayer);
    }

    PermissionNotifier(BooleanSupplier attentionNeeded, Runnable revealAssistant,
            NotificationSink sink) {
        this.attentionNeeded = Objects.requireNonNull(attentionNeeded, "attentionNeeded");
        this.revealAssistant = Objects.requireNonNull(revealAssistant, "revealAssistant");
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    /** Returns a notifier that never shows notifications; used when no window host is attached. */
    public static PermissionNotifier noop() {
        return new PermissionNotifier(() -> false, () -> { }, (t, d, l) -> null);
    }

    /**
     * Shows a high-priority IDE notification for a pending permission request when the prompt
     * may be missed (see class doc).
     *
     * @return {@code true} if a notification was posted; {@code false} if the prompt is
     *     already in front of the user
     */
    public boolean notifyPermission() {
        return notifyIfNeeded(
                UIUtils.msg("TITLE_PermissionNotification"),
                UIUtils.msg("MSG_PermissionWaiting"));
    }

    /**
     * Shows a high-priority IDE notification for a pending elicitation request when the prompt
     * may be missed (see class doc).
     *
     * @return {@code true} if a notification was posted; {@code false} if the prompt is
     *     already in front of the user
     */
    public boolean notifyElicitation() {
        return notifyIfNeeded(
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

    private boolean notifyIfNeeded(String title, String details) {
        if (!attentionNeeded.getAsBoolean()) {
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
