package github.anandb.netbeans.ui.components.session;




import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SlashCommandInterceptor;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionUpdate;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.composer.AttachmentManager;
import github.anandb.netbeans.ui.components.composer.MessageHistory;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.platform.ProcessService;

/**
 * The permission guard sits below the slash interception, so local commands keep working
 * while a permission prompt is open. A forwarded command is a real send and must be
 * blocked before it echoes or clears the input.
 */
class MessageSenderPermissionGuardTest {

    private static final String SESSION = "sess-1";

    private final StringBuilder input = new StringBuilder();
    private final AtomicBoolean blocked = new AtomicBoolean();
    private ChatThreadPanel chatPanel;
    private PlaceholderTextArea inputArea;
    private StatusController statusController;
    private AttachmentManager attachmentManager;
    private ProcessControl proc;
    private SlashCommandInterceptor interceptor;
    private MessageSender sender;

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
        chatPanel = mock(ChatThreadPanel.class);
        inputArea = mock(PlaceholderTextArea.class);
        statusController = mock(StatusController.class);
        when(inputArea.getText()).thenAnswer(inv -> input.toString());
        doAnswer(inv -> {
            input.setLength(0);
            input.append((String) inv.getArgument(0));
            return null;
        }).when(inputArea).setText(anyString());

        AttachmentManager attachments = new AttachmentManager();
        attachmentManager = attachments;

        sender = new MessageSender(inputArea, chatPanel, attachments, new MessageHistory(false),
                statusController, () -> { }, () -> { });

        SessionControl session = mock(SessionControl.class);
        when(session.canSendMessage()).thenReturn(true);
        when(session.getCurrentSessionId()).thenReturn(SESSION);

        proc = mock(ProcessControl.class);
        when(proc.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);
        when(proc.supportsEmbeddedContext()).thenReturn(false);
        when(proc.sendMessage(anyString(), anyString(), any(), any()))
                .thenReturn(new CompletableFuture<JsonNode>());
        interceptor = mock(SlashCommandInterceptor.class);
        when(interceptor.intercept(anyString(), any())).thenReturn(CompletableFuture.completedFuture(false));
        when(proc.getSlashCommandInterceptor()).thenReturn(interceptor);

        inject("sessionService", (SessionService) () -> session);
        inject("processService", (ProcessService) () -> proc);
        sender.setOnPermissionBlockedCallback(() -> blocked.set(true));
    }

    private void inject(String field, Object value) throws Exception {
        Field f = MessageSender.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(sender, value);
    }

    private void permissionPending(boolean pending) {
        sender.setPermissionPendingCheck(() -> pending);
    }

    @Test
    void slashPrefixedHarnessCommandWinsOverLocalInterceptor() {
        when(proc.getAvailableCommands()).thenReturn(
                List.of(new SessionUpdate.AvailableCommand("/model", "Harness model", null)));
        when(interceptor.intercept(anyString(), any())).thenReturn(CompletableFuture.completedFuture(true));
        input.append("/model");

        sender.sendMessage();

        verify(interceptor, never()).intercept(anyString(), any());
        verify(proc).sendMessage(eq(SESSION), eq("/model"), any(), any());
    }

    @Test
    void localSlashCommandStillRunsWhilePermissionIsPending() {
        permissionPending(true);
        when(interceptor.intercept(anyString(), any())).thenReturn(CompletableFuture.completedFuture(true));
        input.append("/models");

        sender.sendMessage();

        verify(interceptor).intercept(anyString(), any());
        verify(chatPanel, never()).addMessage(any());
        assertEquals("", input.toString(), "a handled command clears the input");
        assertFalse(blocked.get(), "local commands must not reach the permission guard");
    }

    @Test
    void forwardedSlashCommandIsBlockedBeforeItEchoesOrClears() {
        permissionPending(true);
        input.append("/compact");

        sender.sendMessage();

        verify(chatPanel, never()).addMessage(any());
        verify(proc, never()).sendMessage(anyString(), anyString(), any(), any());
        assertEquals("/compact", input.toString(), "the text must stay in the input");
        assertTrue(blocked.get(), "the pending request must be surfaced");
    }

    @Test
    void forwardedSlashCommandEchoesOnceTheSendIsAccepted() {
        permissionPending(false);
        input.append("/compact");

        sender.sendMessage();

        ArgumentCaptor<ProcessedMessage> captor = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(chatPanel).addMessage(captor.capture());
        ProcessedMessage echo = captor.getValue();
        assertEquals("Slash Command", echo.kind());
        assertEquals("compact", echo.text());
        assertEquals("", input.toString());
        assertFalse(blocked.get());
        verify(proc).sendMessage(anyString(), anyString(), any(), any());
    }

    @Test
    void plainMessageIsBlockedAndKeptInTheInput() {
        permissionPending(true);
        input.append("hello");

        sender.sendMessage();

        verify(chatPanel, never()).addMessage(any());
        verify(proc, never()).sendMessage(anyString(), anyString(), any(), any());
        assertEquals("hello", input.toString());
        assertTrue(blocked.get());
    }

    @Test
    void permissionArrivingDuringInterceptionIsStillSeenByTheGuard() {
        permissionPending(false);
        when(interceptor.intercept(anyString(), any())).thenAnswer(inv -> {
            permissionPending(true); // request arrives while the command popup is up
            return CompletableFuture.completedFuture(false);
        });
        input.append("/nothing-handled");

        sender.sendMessage();

        verify(proc, never()).sendMessage(anyString(), anyString(), any(), any());
        assertEquals("/nothing-handled", input.toString());
        assertTrue(blocked.get());
    }

    @Test
    void nothingIsProcessedWithoutASession() throws Exception {
        permissionPending(false);
        SessionControl noSession = mock(SessionControl.class);
        when(noSession.canSendMessage()).thenReturn(true);
        when(noSession.getCurrentSessionId()).thenReturn(null);
        inject("sessionService", (SessionService) () -> noSession);
        when(interceptor.intercept(anyString(), any())).thenReturn(CompletableFuture.completedFuture(true));
        input.append("/models");

        sender.sendMessage();

        verify(interceptor, never()).intercept(anyString(), any());
        verify(chatPanel, never()).addMessage(any());
        verify(proc, never()).sendMessage(anyString(), anyString(), any(), any());
        verify(statusController).setStatus("STATUS_NoSession");
        assertEquals("/models", input.toString(), "the text stays in the input");
        assertFalse(blocked.get());
    }

    @Test
    void forwardedSlashCommandIsNeverSteered() throws Exception {
        permissionPending(false);
        when(proc.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        when(proc.getActiveRunId(SESSION)).thenReturn("run-1");
        when(proc.steerMessage(anyString(), anyString(), any()))
                .thenReturn(new CompletableFuture<JsonNode>());
        SessionControl midTurn = mock(SessionControl.class);
        when(midTurn.canSendMessage()).thenReturn(false);
        when(midTurn.isTurnActive()).thenReturn(true);
        when(midTurn.canStopMessage()).thenReturn(true);
        when(midTurn.getCurrentSessionId()).thenReturn(SESSION);
        inject("sessionService", (SessionService) () -> midTurn);
        MessageQueueManager queue = mock(MessageQueueManager.class);
        sender.setQueueManager(queue);
        input.append("/compact");

        sender.sendMessage();

        verify(proc, never()).steerMessage(anyString(), anyString(), any());
        verify(queue).enqueue("/compact");
    }

    @Test
    void failedSteerRestoresTextAndAttachments() throws Exception {
        permissionPending(false);
        AttachedFile file = new AttachedFile("notes.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8), 5, "file:///tmp/notes.txt");
        attachmentManager.add(file);
        when(proc.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        when(proc.getActiveRunId(SESSION)).thenReturn("run-1");
        when(proc.steerMessage(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("steer failed")));
        SessionControl midTurn = mock(SessionControl.class);
        when(midTurn.canSendMessage()).thenReturn(false);
        when(midTurn.isTurnActive()).thenReturn(true);
        when(midTurn.canStopMessage()).thenReturn(true);
        when(midTurn.getCurrentSessionId()).thenReturn(SESSION);
        inject("sessionService", (SessionService) () -> midTurn);
        input.append("hello");

        sender.sendMessage();
        SwingUtilities.invokeAndWait(() -> { });

        assertEquals("hello", input.toString(), "the text goes back in the composer");
        assertEquals(List.of(file), attachmentManager.getAttachments(),
                "the attachment goes back with it");
        verify(chatPanel).removeMessageBubble(anyString());
    }

    @Test
    void failedSteerKeepsTheTurnAliveWhileItIsStillRunning() throws Exception {
        SessionControl busy = mock(SessionControl.class);
        when(busy.canSendMessage()).thenReturn(false);
        when(busy.isTurnActive()).thenReturn(true);
        when(busy.canStopMessage()).thenReturn(true);
        when(busy.getCurrentSessionId()).thenReturn(SESSION);
        inject("sessionService", (SessionService) () -> busy);
        sender.setTurnEndedCheck(() -> false);

        callOnPromptFailed(0, true, "hello");

        verify(statusController).updateButtonState(true);
        verify(statusController).armRunWatchdog();
        verify(chatPanel).removeMessageBubble("echo-1");
        verify(chatPanel, never()).stopStreaming();
    }

    @Test
    void failedSteerAfterTheTurnEndedTearsTheTurnDown() throws Exception {
        SessionControl idle = mock(SessionControl.class);
        when(idle.canSendMessage()).thenReturn(true);
        when(idle.isTurnActive()).thenReturn(false);
        when(idle.canStopMessage()).thenReturn(false);
        when(idle.getCurrentSessionId()).thenReturn(SESSION);
        inject("sessionService", (SessionService) () -> idle);
        sender.setTurnEndedCheck(() -> true); // the turn ended between routing and failure

        callOnPromptFailed(0, true, "hello");

        verify(statusController).updateButtonState(false);
        verify(chatPanel).stopStreaming();
        verify(statusController, never()).updateButtonState(true);
    }

    private void callOnPromptFailed(int gen, boolean steeringSend, String text) throws Exception {
        callOnPromptFailed(gen, steeringSend, text, List.of());
    }

    /** Invokes the failure handler with a payload carrying {@code attachedFiles}. */
    private void callOnPromptFailed(int gen, boolean steeringSend, String text,
            List<AttachedFile> attachedFiles) throws Exception {
        PromptPayload payload = new PromptPayload(List.of(), "echo-1", attachedFiles);
        Field f = MessageSender.class.getDeclaredField("promptCompletion");
        f.setAccessible(true);
        PromptCompletion completion = (PromptCompletion) f.get(sender);
        completion.onPromptFailed(gen, -1, steeringSend, text, new RuntimeException("boom"), payload);
    }

    @Test
    void midTurnMessageIsQueuedForAQueueingHarness() throws Exception {
        permissionPending(false);
        when(proc.getCapabilities()).thenReturn(HarnessCatalog.GOOSE);
        SessionControl midTurn = mock(SessionControl.class);
        when(midTurn.canSendMessage()).thenReturn(false);
        when(midTurn.isTurnActive()).thenReturn(true);
        when(midTurn.canStopMessage()).thenReturn(true);
        when(midTurn.getCurrentSessionId()).thenReturn(SESSION);
        inject("sessionService", (SessionService) () -> midTurn);
        MessageQueueManager queue = mock(MessageQueueManager.class);
        sender.setQueueManager(queue);
        input.append("hello");

        sender.sendMessage();

        verify(queue).enqueue("hello");
        verify(chatPanel, never()).addMessage(any());
        verify(proc, never()).sendMessage(anyString(), anyString(), any(), any());
        assertEquals("", input.toString(), "the text moved to the queue");
    }
}
