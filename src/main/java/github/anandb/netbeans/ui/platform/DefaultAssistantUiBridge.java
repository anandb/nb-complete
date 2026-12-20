package github.anandb.netbeans.ui.platform;

import java.awt.HeadlessException;

import org.openide.util.lookup.ServiceProvider;

import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.ui.components.miniassistant.MiniAssistantDialog;

/** Delegates the narrow UI notifications to the existing mini-dialog singleton. */
@ServiceProvider(service = AssistantUiBridge.class)
public final class DefaultAssistantUiBridge implements AssistantUiBridge {

    @Override
    public void onProcessingChanged(boolean processing) {
        MiniAssistantDialog dialog = miniDialog();
        if (dialog != null) {
            dialog.onProcessingChanged(processing);
        }
    }

    @Override
    public void onStreamUpdate(ProcessedMessage message) {
        MiniAssistantDialog dialog = miniDialog();
        if (dialog != null) {
            dialog.onStreamUpdate(message);
        }
    }

    /** Headless tests have no window owner for the dialog; skip the notification there. */
    private static MiniAssistantDialog miniDialog() {
        try {
            return MiniAssistantDialog.getInstance();
        } catch (HeadlessException ex) {
            return null;
        }
    }
}
