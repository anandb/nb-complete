package github.anandb.netbeans.ui.common;

import java.awt.Container;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.util.Set;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Main-toolbar button for an optional feature: it hides (not greys) while the feature's
 * preference is off and follows later changes through a preference listener held only while the
 * button is displayed.
 *
 * <p>Subclasses set their icon and text, call {@link #refreshState()} once at the end of their
 * constructor (their own fields are not set before then), and report the preference through
 * {@link #isFeatureEnabled()}.</p>
 */
public abstract class FeatureToolbarButton extends JButton {

    private static final long serialVersionUID = 1L;

    private final Set<String> preferenceKeys;
    private final transient PreferenceChangeListener prefListener = this::preferenceChanged;

    /**
     * @param action          run when the button is pressed
     * @param preferenceKeys  preferences whose changes refresh the button
     */
    protected FeatureToolbarButton(Action action, String... preferenceKeys) {
        this.preferenceKeys = Set.of(preferenceKeys);
        UIUtils.styleToolbarButton(this);
        UIUtils.useLafToolbarSize(this);
        addActionListener(action);
    }

    /** Whether the feature is switched on right now; read on every refresh. */
    protected abstract boolean isFeatureEnabled();

    /** Called after every refresh, once visibility and enabled state are applied. */
    protected void featureStateChanged(boolean wasEnabled, boolean enabled) {
    }

    @Override
    public Point getToolTipLocation(MouseEvent event) {
        return UIUtils.tooltipAboveButton(event, this);
    }

    @Override
    public void addNotify() {
        super.addNotify();
        refreshState();
        PlatformBridge.prefStoreSafe().addChangeListener(prefListener);
    }

    @Override
    public void removeNotify() {
        PlatformBridge.prefStoreSafe().removeChangeListener(prefListener);
        super.removeNotify();
    }

    /** One preference event, whatever thread delivered it. */
    public final void preferenceChanged(PreferenceChangeEvent evt) {
        if (preferenceKeys.contains(evt.getKey())) {
            // Defer so PluginSettings has refreshed its cached value first; preference events
            // arrive on the JDK preference dispatcher, not on the EDT.
            SwingUtilities.invokeLater(this::refreshState);
        }
    }

    /** Applies the feature's state to this button; call on the EDT. */
    protected final void refreshState() {
        boolean enabled = isFeatureEnabled();
        boolean wasEnabled = isEnabled();
        boolean visibilityChanged = isVisible() != enabled;
        setVisible(enabled);
        setEnabled(enabled);
        featureStateChanged(wasEnabled, enabled);
        if (visibilityChanged) {
            Container parent = getParent();
            if (parent != null) {
                parent.revalidate();
                parent.repaint();
            }
        }
    }
}
