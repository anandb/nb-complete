package github.anandb.netbeans.ui.components.editor;

import java.awt.Component;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.support.PluginSettings;

/**
 * Shared startup scaffold for the popup-injection hooks: register exactly once,
 * gated on the plugin's "Enable View File History" option, then run a
 * {@link PopupProbe} on the EDT. Subclasses supply the window scope, popup
 * acceptance, and injection via the abstract methods; the per-class started
 * flag keeps each hook's registration independent.
 */
abstract class PopupMenuHook implements Runnable {

    /**
     * Strong holders for every started hook. The toolkit holds AWT listeners weakly
     * and {@code @OnStart} does not retain the instance after {@link #run()}, so
     * without this set the hook and its probe become GC-eligible and popup
     * injection silently stops. Module-lifetime singleton, same as the per-hook
     * static instance fields this replaces; entries are never removed.
     */
    static final Set<PopupMenuHook> LIVE = ConcurrentHashMap.newKeySet();

    /** Popup-trigger probe; reachable through {@link #LIVE} via this hook. */
    private PopupProbe probe;

    /** This hook class's registration flag (one static per subclass). */
    protected abstract AtomicBoolean startedFlag();

    /** Probe label used in diagnostics. */
    protected abstract String probeName();

    /** Whether a click is inside this hook's window. */
    protected abstract Predicate<Component> scope();

    /** Whether a popup qualifies for injection. */
    protected abstract Predicate<JPopupMenu> accepts();

    /** Injects this hook's item into an accepted, on-screen popup. */
    protected abstract Consumer<JPopupMenu> injectItem();

    @Override
    public final void run() {
        if (startedFlag().get()) {
            return; // @OnStart can fire again on module reload; register exactly once
        }
        // Gated on the plugin's "Enable View File History" option; takes effect at startup.
        if (!PluginSettings.isViewFileHistoryEnabled()) {
            return; // no AWT listener, no polling while disabled
        }
        if (!startedFlag().compareAndSet(false, true)) {
            return;
        }
        LIVE.add(this);
        // @OnStart runs off the EDT; the AWT listener and the timer must be created on the EDT
        SwingUtilities.invokeLater(this::register);
    }

    private void register() {
        // Repeats while the IDE is still assembling/showing the popup (its own path
        // runs through a request-processor + invokeLater); stops on first injection
        // or after the probe's tick cap, so a click costs at most about one second of scans.
        probe = new PopupProbe(probeName(), scope(), accepts(), injectItem());
        probe.start();
    }

    /**
     * Marks {@code popup} as injected (idempotency) and adds the separator that
     * precedes the item. Returns false when the popup was already marked.
     */
    protected static boolean markInjected(JPopupMenu popup, String clientProperty) {
        if (popup.getClientProperty(clientProperty) != null) {
            return false;
        }
        popup.putClientProperty(clientProperty, Boolean.TRUE);
        popup.addSeparator();
        return true;
    }

    /** Repacks and repaints an already-showing popup so the injected item is not cut off. */
    protected static void finishInject(JPopupMenu popup) {
        // the menu is already on screen; it must be repacked or the added item is cut off
        popup.pack();
        popup.repaint();
    }
}
