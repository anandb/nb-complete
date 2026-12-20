package github.anandb.netbeans.ui.components.composer;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import org.openide.awt.ActionID;
import org.openide.awt.ActionRegistration;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;

@ActionID(category = "Assistant", id = ShowHistoryAction.ACTION_ID)
@ActionRegistration(displayName = "#CTL_ShowHistoryAction")
public class ShowHistoryAction implements ActionListener {

    public static final String ACTION_ID = "github.anandb.netbeans.ui.ShowHistoryAction";

    @Override
    public void actionPerformed(ActionEvent e) {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            tc.showInputHistory();
        }
    }
}
