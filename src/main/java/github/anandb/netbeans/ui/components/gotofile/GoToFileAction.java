package github.anandb.netbeans.ui.components.gotofile;

import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.awt.event.ActionEvent;
import javax.swing.AbstractAction;
import javax.swing.Icon;

import org.openide.awt.ActionID;
import org.openide.util.NbBundle;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.FeatureToolbarButton;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Opens the "Jump to file" dialog. Registered in layer.xml with the Ctrl+Alt+J
 * shortcut (remappable via NetBeans Tools &gt; Options &gt; Keymap).
 *
 * <p>Unlike NetBeans' built-in Go To File (Ctrl+O), this dialog:
 * <ul>
 *   <li>Always uses case-insensitive search</li>
 *   <li>Always searches all open projects</li>
 *   <li>Respects .gitignore via {@code FileCacheManager}</li>
 * </ul>
 */
@ActionID(category = "Navigate", id = "github.anandb.netbeans.ui.GoToFileAction")
public class GoToFileAction extends AbstractAction implements Presenter.Toolbar {

    /** The jump mark, rendered at the toolbar icon size, not the 16 px menu icon. */
    private static final String ICON_FILE = "jump-to-file.svg";

    /** Menus draw 16 px icons whatever the source size. */
    private static final int MENU_ICON_SIZE = 16;

    public GoToFileAction() {
        putValue(NAME, NbBundle.getMessage(UIBundle.class, "CTL_GoToFileAction"));
        putValue(SHORT_DESCRIPTION, NbBundle.getMessage(UIBundle.class, "CTL_GoToFileAction_Tip"));
        putValue(SMALL_ICON, ThemeManager.getIcon(ICON_FILE, MENU_ICON_SIZE));
    }

    @Override
    public boolean isEnabled() {
        // The option gates the feature; a disabled menu row explains itself, while the
        // toolbar button hides altogether when disabled.
        return PluginSettings.isQuickJumpEnabled();
    }

    void fireEnabledChange(boolean oldValue, boolean newValue) {
        firePropertyChange("enabled", oldValue, newValue);
    }

    /** Toolbar button, hidden (not greyed) while Quick Jump is switched off. */
    @Override
    public Component getToolbarPresenter() {
        return new ToolbarButton(this);
    }

    /** Main-toolbar button; package-visible so tests can drive preference refreshes headlessly. */
    static final class ToolbarButton extends FeatureToolbarButton {
        private static final long serialVersionUID = 1L;
        private final GoToFileAction action;

        ToolbarButton(GoToFileAction action) {
            super(action, PreferenceKeys.ACTIONS_QUICK_JUMP);
            this.action = action;
            Icon enabledIcon = ThemeManager.getIcon(ICON_FILE, PluginSettings.getToolbarIconSize());
            setIcon(enabledIcon);
            String tip = NbBundle.getMessage(UIBundle.class, "CTL_GoToFileAction_Tip");
            setToolTipText(tip);
            getAccessibleContext().setAccessibleName(action.getValue(NAME).toString());
            getAccessibleContext().setAccessibleDescription(tip);
            refreshState();
        }

        @Override
        protected boolean isFeatureEnabled() {
            return PluginSettings.isQuickJumpEnabled();
        }

        @Override
        protected void featureStateChanged(boolean wasEnabled, boolean enabled) {
            if (wasEnabled != enabled) {
                action.fireEnabledChange(wasEnabled, enabled);
            }
        }
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (!PluginSettings.isQuickJumpEnabled()) return;
        Window owner = findOwnerWindow();
        GoToFileDialog dialog = new GoToFileDialog(owner);
        dialog.setVisible(true);
    }

    /** Finds the focused window, or falls back to the first visible window. */
    private static Window findOwnerWindow() {
        Window focused = KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .getFocusedWindow();
        if (focused != null) {
            return focused;
        }
        for (Window w : Window.getWindows()) {
            if (w.isVisible()) {
                return w;
            }
        }
        return null;
    }
}
