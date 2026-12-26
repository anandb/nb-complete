package github.anandb.netbeans.ui.components.editor;

import java.awt.Component;
import java.awt.Container;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;

import javax.swing.JTree;
import javax.swing.SwingUtilities;

import org.openide.windows.TopComponent;

/**
 * Shared runtime-hook scaffold for attaching to a tree inside an IDE window that
 * offers no extension point: register once at startup, scan already-opened windows
 * (never force-instantiate one), and hand each match to {@link #hookOpened}.
 * Subclasses supply the window id and what hooking that window means.
 */
abstract class TopComponentTreeHook implements Runnable, PropertyChangeListener {

    private boolean registered;

    /** Preferred ID of the window this hook attaches to. */
    protected abstract String targetId();

    /** Hooks the already-open target window. Runs on the EDT. */
    protected abstract void hookOpened(TopComponent tc);

    @Override
    public final void run() {
        if (!registered) {
            registered = true;
            TopComponent.getRegistry().addPropertyChangeListener(this);
            // @OnStart runs on a non-EDT startup thread; defer the component
            // tree access to the EDT.
            SwingUtilities.invokeLater(this::hookIfOpen);
        }
    }

    @Override
    public final void propertyChange(PropertyChangeEvent evt) {
        // PROP_OPENED fires with a Set<TopComponent> as newValue when the set
        // of opened components changes — not a single component — so scan the
        // opened set (cheap, no instantiation) to find and hook the window.
        if (TopComponent.Registry.PROP_OPENED.equals(evt.getPropertyName())) {
            hookIfOpen();
        }
    }

    private void hookIfOpen() {
        // Do NOT call WindowManager.findTopComponent here: it synchronously
        // instantiates the target TopComponent when it isn't already created,
        // loading its icons inline — which blocks the EDT on MediaTracker
        // (and can stall on network image fetches). Only hook windows that are
        // already open so nothing is force-instantiated on the EDT.
        for (TopComponent tc : TopComponent.getRegistry().getOpened()) {
            if (isTarget(tc, targetId())) {
                hookOpened(tc);
            }
        }
    }

    /** True if the component is the window with the given preferred ID (matched via its description). */
    static boolean isTarget(TopComponent tc, String preferredId) {
        TopComponent.Description desc = tc.getClass().getAnnotation(TopComponent.Description.class);
        return desc != null && preferredId.equals(desc.preferredID());
    }

    /** First tree found under {@code comp} (itself included), or null. */
    static JTree findTree(Component comp) {
        if (comp instanceof JTree) {
            return (JTree) comp;
        }
        if (comp instanceof Container) {
            for (Component child : ((Container) comp).getComponents()) {
                JTree found = findTree(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
