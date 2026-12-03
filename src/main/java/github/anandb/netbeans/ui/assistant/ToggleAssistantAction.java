package github.anandb.netbeans.ui.assistant;

import java.awt.Component;
import java.awt.event.ActionEvent;

import javax.swing.AbstractAction;
import javax.swing.JButton;

import org.openide.awt.ActionID;
import org.openide.util.NbBundle;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Opens or closes the assistant sidebar. The window menu and the BeanBot toolbar both use this
 * action; the toolbar presenter draws the chat icon at the configured toolbar icon size.
 */
@ActionID(category = "Window", id = "github.anandb.netbeans.ui.ToggleAssistantAction")
public class ToggleAssistantAction extends AbstractAction implements Presenter.Toolbar {

    /** The chat bubble with the send cursor, rendered at the toolbar icon size, not the 16 px window icon. */
    private static final String ICON_FILE = "send-to-assistant.svg";
    /** Menus draw 16 px icons whatever the source size. */
    private static final int MENU_ICON_SIZE = 16;

    public ToggleAssistantAction() {
        putValue(NAME, NbBundle.getMessage(UIBundle.class, "CTL_ToggleAssistantAction"));
        putValue(SHORT_DESCRIPTION, NbBundle.getMessage(UIBundle.class, "CTL_ToggleAssistantAction_Tip"));
        putValue(SMALL_ICON, ThemeManager.getIcon(ICON_FILE, MENU_ICON_SIZE));
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        AssistantTopComponent assistant = AssistantTopComponent.findInstance();
        if (assistant != null) {
            assistant.toggleVisibility();
        }
    }

    @Override
    public Component getToolbarPresenter() {
        JButton button = UIUtils.createToolbarButton(ICON_FILE,
                NbBundle.getMessage(UIBundle.class, "CTL_ToggleAssistantAction_Tip"), this);
        UIUtils.useLafToolbarSize(button);
        return button;
    }
}
