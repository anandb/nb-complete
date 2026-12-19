package github.anandb.netbeans.ui.platform;

import github.anandb.netbeans.model.ProcessedMessage;

/**
 * Narrow seam for notifying the mini assistant from UI classes that should not
 * depend on the concrete dialog.
 */
public interface AssistantUiBridge {

    void onProcessingChanged(boolean processing);

    void onStreamUpdate(ProcessedMessage message);

    /** The registered bridge, or {@code null} when no UI platform is available. */
    static AssistantUiBridge get() {
        return PlatformBridge.serviceSafe(AssistantUiBridge.class);
    }
}
