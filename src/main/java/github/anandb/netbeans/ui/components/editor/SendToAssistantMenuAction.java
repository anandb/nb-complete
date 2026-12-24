package github.anandb.netbeans.ui.components.editor;

import java.awt.event.ActionEvent;

import javax.swing.AbstractAction;
import javax.swing.SwingUtilities;

import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionRegistration;

import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Top-level {@code Tools -> Send to Assistant} menu action: opens the same
 * project-file reference picker dialog used by the composer paperclip button.
 */
@ActionID(category = "Tools", id = "github.anandb.netbeans.ui.SendToAssistantMenuAction")
@ActionRegistration(displayName = "#CTL_SendToAssistantAction", lazy = false)
@ActionReference(path = "Menu/Tools", position = 150)
public final class SendToAssistantMenuAction extends AbstractAction {

    private static final long serialVersionUID = 1L;

    public SendToAssistantMenuAction() {
        putValue(NAME, UIUtils.msg("CTL_SendToAssistantAction"));
        putValue(SMALL_ICON, ThemeManager.getIcon("send-to-assistant.svg", 16));
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (SwingUtilities.isEventDispatchThread()) {
            AssistantTarget.selectProjectFiles();
        } else {
            SwingUtilities.invokeLater(AssistantTarget::selectProjectFiles);
        }
    }
}
