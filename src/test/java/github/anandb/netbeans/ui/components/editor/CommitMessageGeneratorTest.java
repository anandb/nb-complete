package github.anandb.netbeans.ui.components.editor;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.support.CommitMessageSupport.CommitDiffContext;

class CommitMessageGeneratorTest {

    private static final String SESSION_ID = "sess-commit-1";

    private JTextArea textArea;
    private SessionControl session;
    private SessionExportControl exportControl;
    private final List<SessionListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean busyFlag = new AtomicBoolean();
    private final AtomicBoolean auxiliaryReady = new AtomicBoolean(true);
    private final AtomicInteger stopCount = new AtomicInteger();
    private final AtomicReference<String> lastStatus = new AtomicReference<>("");

    @BeforeEach
    void setUp() throws Exception {
        listeners.clear();
        busyFlag.set(false);
        auxiliaryReady.set(true);
        stopCount.set(0);
        lastStatus.set("");
        SwingUtilities.invokeAndWait(() -> textArea = new JTextArea());
        session = mock(SessionControl.class);
        when(session.getCurrentSessionId()).thenReturn(SESSION_ID);
        when(session.getCurrentState()).thenReturn(SessionState.STREAMING);
        when(session.canSendMessage()).thenReturn(true);
        when(session.isTurnActive()).thenReturn(false);
        when(session.canStopMessage()).thenReturn(false);
        doAnswer(inv -> {
            listeners.add(inv.getArgument(0));
            return null;
        }).when(session).addSessionListener(any(SessionListener.class));
        doAnswer(inv -> {
            listeners.remove(inv.getArgument(0));
            return null;
        }).when(session).removeSessionListener(any(SessionListener.class));

        exportControl = mock(SessionExportControl.class);
        when(exportControl.isTranscriptCaptureActive(SESSION_ID)).thenReturn(false);
    }

    private static CommitDiffContext sampleDiff() {
        return new CommitDiffContext(" a.java | 2 +-", "diff --git a/a.java b/a.java\n-old\n+new\n",
                List.of("feat: initial"), false, null);
    }

    private static SessionUpdate chunkUpdate(String sessionId, MessageType type, Json contentObj) {
        SessionUpdate.UpdateData ud = new SessionUpdate.UpdateData.Builder()
                .type(type)
                .content(toJsonNode(contentObj))
                .build();
        return new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(sessionId, ud));
    }

    private static Json textBlock(String text) {
        return obj("type", "text").put("text", text);
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }

    private CommitMessageGenerator newGenerator(
            CommitMessageGenerator.AuxiliaryPromptSender sender, int settleMs) {
        return new CommitMessageGenerator(
                textArea,
                () -> CommitMessageGeneratorTest::sampleDiff,
                busyFlag::set,
                lastStatus::set,
                () -> true,
                () -> session,
                () -> exportControl,
                auxiliaryReady::get,
                sender,
                stopCount::incrementAndGet,
                settleMs);
    }

    @Test
    void capturesVisibleAssistantChunksAcrossTrailingSettleAndStripsFences() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sentLatch.countDown();
            return true;
        }, 80);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        assertEquals(1, listeners.size());
        SessionListener listener = listeners.get(0);

        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_thought_chunk,
                textBlock("secret reasoning")));
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.tool_call,
                textBlock("tool output")));
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.notice,
                textBlock("notice text")));
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                obj("type", "text").put("text", "hidden block")
                        .put("annotations", obj("tags", arr("hidden")))));
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                obj("type", "text").put("text", "internal note")
                        .put("annotations", obj("audience", arr("assistant")))));
        listener.onSessionUpdate(chunkUpdate("other-session", MessageType.agent_message_chunk,
                textBlock("wrong session")));

        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("```text\nfeat(ui): add ")));
        listener.onTurnStateChanged(TurnState.IDLE);
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("commit button\n```")));

        await().atMost(Duration.ofSeconds(3)).until(() -> !busyFlag.get());
        flushEdt();

        assertEquals("feat(ui): add commit button", textArea.getText());
        assertEquals("", lastStatus.get());
        assertTrue(listeners.isEmpty(), "SessionListener must be detached after completion");
    }

    @Test
    void capturesAcpV1MessageCompletionAndIgnoresUserAndThinkingMessages() {
        Message.ContentPart visible = new Message.ContentPart(
                "text", "fix(git): handle staged diff", null, null, null, null, null, null, null, null);
        Message.ContentPart hidden = new Message.ContentPart(
                "text", "hidden", null, null, null, null, null, null, null,
                new Message.Annotations(null, List.of("hidden")));
        Message.ContentPart assistantOnly = new Message.ContentPart(
                "text", "assistant-only", null, null, null, null, null, null, null,
                new Message.Annotations(List.of("assistant"), null));
        Message assistantMsg = new Message("m1", "assistant", null,
                new Message.Completion(null, List.of(visible, hidden, assistantOnly), null, "end_turn"), "sent");
        SessionUpdate assistantUpdate = new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(SESSION_ID,
                        new SessionUpdate.UpdateData.Builder().type(MessageType.message).message(assistantMsg).build()));

        assertEquals("fix(git): handle staged diff",
                CommitMessageGenerator.extractVisibleAssistantText(assistantUpdate));

        Message thinkingMsg = new Message("m2", "assistant", null,
                new Message.Completion("thinking text", null, null, null), "thinking");
        SessionUpdate thinkingUpdate = new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(SESSION_ID,
                        new SessionUpdate.UpdateData.Builder().type(MessageType.message).message(thinkingMsg).build()));
        assertEquals("", CommitMessageGenerator.extractVisibleAssistantText(thinkingUpdate));

        Message userMsg = new Message("m3", "user", new Message.Prompt("user prompt", null), null, "sent");
        SessionUpdate userUpdate = new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(SESSION_ID,
                        new SessionUpdate.UpdateData.Builder().type(MessageType.message).message(userMsg).build()));
        assertEquals("", CommitMessageGenerator.extractVisibleAssistantText(userUpdate));
    }

    @Test
    void decliningOverwriteConfirmationLeavesExistingTextIntactAndSendsNothing() throws Exception {
        AtomicBoolean sent = new AtomicBoolean();
        AtomicBoolean confirmCalled = new AtomicBoolean();
        SwingUtilities.invokeAndWait(() -> textArea.setText("Existing draft message"));

        CommitMessageGenerator gen = new CommitMessageGenerator(
                textArea,
                () -> CommitMessageGeneratorTest::sampleDiff,
                busyFlag::set,
                lastStatus::set,
                () -> {
                    confirmCalled.set(true);
                    return false;
                },
                () -> session,
                () -> exportControl,
                auxiliaryReady::get,
                (prompt, echo, onError) -> {
                    sent.set(true);
                    return true;
                },
                stopCount::incrementAndGet,
                0);

        SwingUtilities.invokeAndWait(gen::start);
        flushEdt();

        assertTrue(confirmCalled.get());
        assertFalse(sent.get());
        assertFalse(busyFlag.get());
        assertEquals("Existing draft message", textArea.getText());
    }

    @Test
    void preflightChecksAuxiliaryReadinessBeforeConfirmDialogAndDiffCollection() throws Exception {
        AtomicBoolean confirmCalled = new AtomicBoolean();
        AtomicBoolean diffCalled = new AtomicBoolean();
        auxiliaryReady.set(false);
        SwingUtilities.invokeAndWait(() -> textArea.setText("Existing text"));

        CommitMessageGenerator gen = new CommitMessageGenerator(
                textArea,
                () -> {
                    diffCalled.set(true);
                    return CommitMessageGeneratorTest::sampleDiff;
                },
                busyFlag::set,
                lastStatus::set,
                () -> {
                    confirmCalled.set(true);
                    return true;
                },
                () -> session,
                () -> exportControl,
                auxiliaryReady::get,
                (prompt, echo, onError) -> true,
                stopCount::incrementAndGet,
                0);

        SwingUtilities.invokeAndWait(gen::start);
        flushEdt();

        assertFalse(confirmCalled.get());
        assertFalse(diffCalled.get());
        assertFalse(lastStatus.get().isBlank());
    }

    @Test
    void emptySanitizedReplyLeavesExistingTextUntouchedWithNotice() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> textArea.setText("Keep me"));

        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sentLatch.countDown();
            return true;
        }, 0);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        SessionListener listener = listeners.get(0);
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("```\n  \n```")));
        listener.onTurnStateChanged(TurnState.IDLE);

        await().atMost(Duration.ofSeconds(3)).until(() -> !busyFlag.get());
        flushEdt();

        assertEquals("Keep me", textArea.getText());
        assertFalse(lastStatus.get().isBlank());
    }

    @Test
    void busyDisconnectedOrMissingSessionRefusesImmediatelyWithStatus() throws Exception {
        AtomicBoolean sent = new AtomicBoolean();
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sent.set(true);
            return true;
        }, 0);

        // No session
        when(session.getCurrentSessionId()).thenReturn(null);
        SwingUtilities.invokeAndWait(gen::start);
        assertFalse(sent.get());
        assertFalse(lastStatus.get().isBlank());

        // Disconnected / IDLE session with retained id
        when(session.getCurrentSessionId()).thenReturn(SESSION_ID);
        when(session.getCurrentState()).thenReturn(SessionState.IDLE);
        when(session.canSendMessage()).thenReturn(false);
        lastStatus.set("");
        SwingUtilities.invokeAndWait(gen::start);
        assertFalse(sent.get());
        assertFalse(lastStatus.get().isBlank());

        // Mid-turn active
        when(session.getCurrentState()).thenReturn(SessionState.STREAMING);
        when(session.canSendMessage()).thenReturn(true);
        when(session.isTurnActive()).thenReturn(true);
        lastStatus.set("");
        SwingUtilities.invokeAndWait(gen::start);
        assertFalse(sent.get());
        assertFalse(lastStatus.get().isBlank());

        // Export active
        when(session.isTurnActive()).thenReturn(false);
        when(exportControl.isTranscriptCaptureActive(SESSION_ID)).thenReturn(true);
        lastStatus.set("");
        SwingUtilities.invokeAndWait(gen::start);
        assertFalse(sent.get());
        assertFalse(lastStatus.get().isBlank());
    }

    @Test
    void cancelMidTurnDetachesListenerCallsTurnStopperAndIgnoresLateUpdates() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sentLatch.countDown();
            return true;
        }, 200);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        SessionListener listener = listeners.get(0);
        assertNotNull(listener);

        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("partial message")));
        SwingUtilities.invokeAndWait(gen::cancel);
        flushEdt();

        assertEquals(1, stopCount.get());
        assertTrue(listeners.isEmpty());
        assertFalse(busyFlag.get());
        assertEquals("", textArea.getText());
    }

    @Test
    void staleChunksFromCancelledRunCannotLeakIntoNextRun() throws Exception {
        CountDownLatch run1Sent = new CountDownLatch(1);
        CountDownLatch run2Sent = new CountDownLatch(1);
        AtomicInteger callNum = new AtomicInteger();
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            if (callNum.incrementAndGet() == 1) {
                run1Sent.countDown();
            } else {
                run2Sent.countDown();
            }
            return true;
        }, 0);

        // Start Run 1, capture its listener, then cancel Run 1.
        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(run1Sent.await(3, TimeUnit.SECONDS));
        SessionListener run1Listener = listeners.get(0);
        SwingUtilities.invokeAndWait(gen::cancel);

        // Start Run 2, deliver a stale chunk on Run 1's listener, then complete Run 2.
        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(run2Sent.await(3, TimeUnit.SECONDS));
        SessionListener run2Listener = listeners.get(0);

        run1Listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("STALE RUN 1 LEAK ")));
        run2Listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("feat(editor): clean run 2")));
        run2Listener.onTurnStateChanged(TurnState.IDLE);

        await().atMost(Duration.ofSeconds(3)).until(() -> !busyFlag.get());
        flushEdt();

        assertEquals("feat(editor): clean run 2", textArea.getText());
    }

    @Test
    void disposeMidTurnCallsTurnStopperAndSuppressesWritesToClosedDialog() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sentLatch.countDown();
            return true;
        }, 30);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        SessionListener listener = listeners.get(0);
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("should never be written")));
        listener.onTurnStateChanged(TurnState.IDLE);

        CountDownLatch afterSettle = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            gen.dispose();
            Timer probe = new Timer(80, e -> afterSettle.countDown());
            probe.setRepeats(false);
            probe.start();
        });
        assertTrue(afterSettle.await(3, TimeUnit.SECONDS));
        flushEdt();

        assertEquals(1, stopCount.get());
        assertTrue(listeners.isEmpty());
        assertEquals("", textArea.getText());
    }

    @Test
    void v1RpcFailureReportsErrorWithoutWritingPartialText() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        AtomicReference<Consumer<String>> errorCallback = new AtomicReference<>();
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            errorCallback.set(onError);
            sentLatch.countDown();
            return true;
        }, 0);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        SessionListener listener = listeners.get(0);
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("partial before rpc error")));

        // Simulates MessageSender.onPromptFailed: notifies onError then transitions TurnState.IDLE.
        SwingUtilities.invokeAndWait(() -> {
            errorCallback.get().accept("Rate limit exceeded");
            listener.onTurnStateChanged(TurnState.IDLE);
        });
        flushEdt();

        assertFalse(busyFlag.get());
        assertTrue(listeners.isEmpty());
        assertEquals("", textArea.getText());
        assertTrue(lastStatus.get().contains("Rate limit exceeded"));
        assertEquals(0, stopCount.get());
    }

    @Test
    void v2StateUpdateErrorFailsGenerationWithoutWritingPartialText() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sentLatch.countDown();
            return true;
        }, 0);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        SessionListener listener = listeners.get(0);
        listener.onSessionUpdate(chunkUpdate(SESSION_ID, MessageType.agent_message_chunk,
                textBlock("partial v2 output")));

        SessionUpdate stateError = new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(SESSION_ID, new SessionUpdate.UpdateData.Builder()
                        .type(MessageType.state_update)
                        .state("idle")
                        .stopReason("error")
                        .error(toJsonNode(val("Model backend error")))
                        .build()));
        listener.onSessionUpdate(stateError);
        listener.onTurnStateChanged(TurnState.IDLE);

        await().atMost(Duration.ofSeconds(3)).until(() -> !busyFlag.get());
        flushEdt();

        assertTrue(listeners.isEmpty());
        assertEquals("", textArea.getText());
        assertTrue(lastStatus.get().contains("Model backend error"));
        assertEquals(0, stopCount.get());
    }

    @Test
    void sessionErrorMidTurnDetachesListenerAndShowsErrorWithoutWritingText() throws Exception {
        CountDownLatch sentLatch = new CountDownLatch(1);
        CommitMessageGenerator gen = newGenerator((prompt, echo, onError) -> {
            sentLatch.countDown();
            return true;
        }, 50);

        SwingUtilities.invokeAndWait(gen::start);
        assertTrue(sentLatch.await(3, TimeUnit.SECONDS));
        SessionListener listener = listeners.get(0);
        listener.onSessionError("Agent disconnected");

        await().atMost(Duration.ofSeconds(3)).until(() -> !busyFlag.get());
        flushEdt();

        assertTrue(listeners.isEmpty());
        assertEquals("", textArea.getText());
        assertTrue(lastStatus.get().contains("Agent disconnected"));
        assertEquals(0, stopCount.get());
    }
}
