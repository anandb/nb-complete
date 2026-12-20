package github.anandb.netbeans.ui.platform;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.awt.HeadlessException;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import github.anandb.netbeans.ui.components.miniassistant.MiniAssistantDialog;

class DefaultAssistantUiBridgeTest {

    @Test
    void delegatesProcessingAndStreamNotificationsToMiniDialog() {
        try (MockedStatic<MiniAssistantDialog> statics = mockStatic(MiniAssistantDialog.class)) {
            MiniAssistantDialog dialog = mock(MiniAssistantDialog.class);
            statics.when(MiniAssistantDialog::getInstance).thenReturn(dialog);
            DefaultAssistantUiBridge bridge = new DefaultAssistantUiBridge();

            bridge.onProcessingChanged(true);
            bridge.onStreamUpdate(null);

            verify(dialog).onProcessingChanged(true);
            verify(dialog).onStreamUpdate(null);
        }
    }

    @Test
    void skipsNotificationWhenNoWindowManagerIsAvailable() {
        try (MockedStatic<MiniAssistantDialog> statics = mockStatic(MiniAssistantDialog.class)) {
            statics.when(MiniAssistantDialog::getInstance).thenThrow(new HeadlessException());
            DefaultAssistantUiBridge bridge = new DefaultAssistantUiBridge();

            assertDoesNotThrow(() -> {
                bridge.onProcessingChanged(true);
                bridge.onStreamUpdate(null);
            });
        }
    }
}
