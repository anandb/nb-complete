package github.anandb.netbeans.ui.components.composer;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import org.openide.awt.ActionID;
import org.openide.awt.ActionRegistration;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;

@ActionID(category = "Assistant", id = "github.anandb.netbeans.ui.SendMessageAction")
@ActionRegistration(displayName = "#CTL_SendMessageAction")
public class SendMessageAction implements ActionListener {

    @Override
    public void actionPerformed(ActionEvent e) {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            tc.sendMessage();
        }
    }
}
