package github.anandb.netbeans.manager;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import github.anandb.netbeans.support.WhisperRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Whisper is a notification with no reply, so the boolean is the only synchronous delivery
 * signal. A closed client would otherwise accept the text, drop it, and let {@code MessageSender}
 * clear the composer and draw an echo nobody received.
 */
class ProcessManagerWhisperTest {

    private ProcessManager processManager;
    private AcpProtocolClient client;

    @BeforeEach
    void setUp() throws Exception {
        try {
            processManager = new ProcessManager();
        } catch (Exception e) {
            processManager = null; // headless preferences/lifecycle unavailable
            return;
        }
        client = mock(AcpProtocolClient.class);
        rpcClient().set(client);
    }

    @AfterEach
    void tearDown() {
        if (processManager != null) {
            processManager.shutdown();
        }
    }

    @Test
    void anOpenConnectionQueuesTheWhisper() {
        if (processManager == null) return;
        when(client.isClosed()).thenReturn(false);

        assertTrue(processManager.whisperMessage("sess-1", "use the helper"));

        ArgumentCaptor<Object> params = ArgumentCaptor.forClass(Object.class);
        verify(client).sendNotification(eq(WhisperRequest.METHOD), params.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> sent = (Map<String, Object>) params.getValue();
        assertEquals("sess-1", sent.get("sessionId"));
        assertEquals("use the helper", sent.get("text"));
    }

    @Test
    void aClosedConnectionReportsFailureWithoutWriting() {
        if (processManager == null) return;
        when(client.isClosed()).thenReturn(true);

        assertFalse(processManager.whisperMessage("sess-1", "hello"));

        verify(client, never()).sendNotification(anyString(), any());
    }

    @Test
    void noConnectionReportsFailure() throws Exception {
        if (processManager == null) return;
        rpcClient().set(null);

        assertFalse(processManager.whisperMessage("sess-1", "hello"));
    }

    @SuppressWarnings("unchecked")
    private AtomicReference<AcpProtocolClient> rpcClient() throws Exception {
        Field field = ProcessManager.class.getDeclaredField("rpcClient");
        field.setAccessible(true);
        return (AtomicReference<AcpProtocolClient>) field.get(processManager);
    }
}
