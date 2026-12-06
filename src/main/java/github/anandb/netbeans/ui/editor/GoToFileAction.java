package github.anandb.netbeans.ui.editor;

import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.awt.event.ActionEvent;
import javax.swing.AbstractAction;
import javax.swing.JButton;

import org.openide.awt.ActionID;
import org.openide.util.NbBundle;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Opens the "Jump to file" dialog. Registered in layer.xml with Ctrl+N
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
    public Component getToolbarPresenter() {
        JButton button = UIUtils.createToolbarButton(ICON_FILE,
                NbBundle.getMessage(UIBundle.class, "CTL_GoToFileAction_Tip"), this);
        UIUtils.useLafToolbarSize(button);
        return button;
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
