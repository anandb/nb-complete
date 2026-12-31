package github.anandb.netbeans.manager.strategy;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.jsonRpc;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.contract.UsageStatsStore.GroupBy;
import github.anandb.netbeans.model.UsageRecords.Attribution;
import github.anandb.netbeans.model.UsageRecords.GroupTotals;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.UsageRecords.MessageEvent;
import github.anandb.netbeans.model.UsageRecords.MessageKind;
import github.anandb.netbeans.model.UsageRecords.MessageUsageRow;
import github.anandb.netbeans.model.UsageRecords.PromptUsageRow;
import github.anandb.netbeans.model.UsageRecords.ToolCallExecution;
import github.anandb.netbeans.model.UsageRecords.ToolTotals;
import github.anandb.netbeans.model.UsageRecords.UsageSummary;
import github.anandb.netbeans.model.UsageRecords.UsageUpdateRow;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.SteerEchoes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openide.util.Lookup;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Headless tests for the MessageTypeRegistry capture hooks. A fake
 * {@code UsageStatsStore} is injected through the Lookup seam, so the tests
 * observe exactly the rows the registry hands over — no H2, no Swirlds, no
 * UI. {@code Lookup} is mocked statically like ProcessManager in
 * SessionManagerTest: the factory method is static on a final-ish class.
 */
class MessageTypeRegistryCaptureTest {

    /** Collects every row handed to the fake store. */
    static final class RecordingStore implements UsageStatsStore {
        final List<UsageUpdateRow> usage = new ArrayList<>();
        final List<PromptUsageRow> prompts = new ArrayList<>();
        final List<MessageEvent> messages = new ArrayList<>();
        final List<MessageUsageRow> messageUsage = new ArrayList<>();

        @Override
        public void recordUsageUpdate(UsageUpdateRow row) {
            usage.add(row);
        }

        @Override
        public void recordPromptUsage(PromptUsageRow row) {
            prompts.add(row);
        }

        @Override
        public void recordMessage(MessageEvent event) {
            messages.add(event);
        }

        @Override
        public void recordMessageUsage(MessageUsageRow row) {
            messageUsage.add(row);
        }

        @Override
        public void recordToolCall(ToolCallExecution row) {
            throw new UnsupportedOperationException("tool-call capture is not part of this test");
        }

        @Override
        public UsageSummary query(int days, String projectDir, long now) {
            throw new UnsupportedOperationException("query is not part of this test");
        }

        @Override
        public List<GroupTotals> queryGrouped(int days, String projectDir, long now, GroupBy groupBy) {
            throw new UnsupportedOperationException("grouped queries are not part of this test");
        }

        @Override
        public List<ToolTotals> queryToolTotals(int days, String projectDir, long now) {
            throw new UnsupportedOperationException("tool totals are not part of this test");
        }

        @Override
        public boolean resetAll() {
            throw new UnsupportedOperationException("reset is not part of this test");
        }

        @Override
        public void close() {
            // Nothing to release: this double writes to lists only.
        }
    }

    private static final JsonMapper MAPPER = MapperSupplier.get();

    private MockedStatic<Lookup> lookupMock;
    private Lookup lookupInstance;
    private RecordingStore store;

    @BeforeEach
    void setUp() {
        store = new RecordingStore();
        lookupInstance = mock(Lookup.class);
        lookupMock = mockStatic(Lookup.class);
        // The static factory itself: the instance returned must be a Lookup whose
        // lookup() calls we can stub per-class.
        lookupMock.when(Lookup::getDefault).thenReturn(lookupInstance);
        when(lookupInstance.lookup(UsageStatsStore.class)).thenReturn(store);
        SessionQuery sessionQuery = streamingSessionQuery();
        when(lookupInstance.lookup(SessionQuery.class)).thenReturn(sessionQuery);
    }

    @AfterEach
    void tearDown() {
        if (lookupMock != null) {
            lookupMock.close();
        }
    }

    private static SessionQuery streamingSessionQuery() {
        return sessionQuery(SessionState.STREAMING);
    }

    private static SessionQuery sessionQuery(SessionState state) {
        SessionQuery query = mock(SessionQuery.class);
        when(query.getCurrentSessionId()).thenReturn("ses_capture");
        when(query.getCurrentSessionDirectory()).thenReturn("/proj/a");
        when(query.getCurrentState()).thenReturn(state);
        when(query.loadSessionFromServer(any(), any())).thenReturn(CompletableFuture.completedFuture(List.of()));
        when(query.getCustomTitle(any(), any())).thenAnswer(inv -> inv.getArgument(1));
        when(query.getSessionTitle(any())).thenAnswer(inv -> inv.getArgument(0));
        when(query.getHarnessId()).thenReturn("pi");
        when(query.getSessionModelId(any())).thenReturn("m1");
        when(query.getSessionDirectory(any())).thenReturn("/proj/a");
        return query;
    }

    private static UIHandler noopHandler() {
        return mock(UIHandler.class);
    }

    private static MessageTypeRegistry registry() {
        return new MessageTypeRegistry();
    }

    /** Builds a standard compaction_update for the capture session. */
    private static SessionUpdate compactionUpdate() {
        var root = jsonRpc("session/update")
                .put("params", obj("sessionId", "ses_capture")
                        .put("update", obj()
                                .put("sessionUpdate", "compaction_update")
                                .put("compactionId", "c1")
                                .put("status", "completed")
                                .put("summary", arr(obj("type", "text").put("text", "retained")))));
        return MAPPER.convertValue(root, SessionUpdate.class);
    }

    /** Builds a goose custom message_usage update. */
    private static SessionUpdate messageUsage(String messageId, long input, long output, long total,
                                              long cacheRead, double cost, long elapsedMs) {
        JsonNode usage = toJsonNode(obj()
                .put("inputTokens", input)
                .put("outputTokens", output)
                .put("totalTokens", total)
                .put("cacheReadTokens", cacheRead)
                .put("cost", cost)
                .put("elapsedMs", elapsedMs)
                .put("timeToFirstTokenMs", 120)
                .put("isCompaction", false));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.message_usage).messageId(messageId).usage(usage).build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("ses_capture", data));
    }

    /** Builds a usage_update carrying the gauge and an optional USD cost. */
    private static SessionUpdate usageUpdate(long used, long size, Double amount) {
        JsonNode cost = amount != null
                ? toJsonNode(obj("amount", amount).put("currency", "USD"))
                : null;
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.usage_update).used(used).size(size).cost(cost).build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("ses_capture", data));
    }

    /** Builds an agent_message_chunk with the given streaming message id. */
    private static SessionUpdate assistantChunk(String sessionId, String messageId) {
        JsonNode content = toJsonNode(obj("type", "text").put("text", "t"));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.agent_message_chunk).messageId(messageId).content(content).build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params(sessionId, data));
    }

    /** Same builder, using the default streaming session of the usage tests. */
    private static SessionUpdate assistantChunk(String messageId) {
        return assistantChunk("ses_capture", messageId);
    }

    /** An agent chunk carrying the goose {@code _meta} the harness attaches to messages. */
    private static SessionUpdate assistantChunkWithMeta(String messageId, JsonNode meta) {
        JsonNode content = toJsonNode(obj("type", "text").put("text", "t"));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.agent_message_chunk).messageId(messageId).content(content).meta(meta).build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("ses_capture", data));
    }

    @Test
    void costlessUsageUpdateStillRecordsARow() {
        registry().handle(usageUpdate(55674, 1048576, null), noopHandler());

        assertEquals(1, store.usage.size(), "costless update still writes one row");
        assertEquals(0.0, store.usage.get(0).costAmount(), 1e-9);
        assertEquals(55674L, store.usage.get(0).used());
        assertEquals("USD", store.usage.get(0).costCurrency());
    }

    @Test
    void compactionReportingIsNotCapturedAsTranscriptContent() {
        registry().handle(compactionUpdate(), noopHandler());

        assertTrue(store.messages.isEmpty(),
                "compaction is reporting state and must not be captured as transcript content");
        assertTrue(store.messageUsage.isEmpty());
    }

    @Test
    void transcriptReplayDoesNotRecordUsageStats() {
        SessionExportControl export = mock(SessionExportControl.class);
        when(export.isTranscriptCaptureActive()).thenReturn(true);
        when(lookupInstance.lookup(SessionExportControl.class)).thenReturn(export);

        registry().handle(assistantChunk("replay-a1"), noopHandler());

        assertTrue(store.messages.isEmpty(), "historical export replay must not count as a live message");
    }

    @Test
    void messageUsageNotificationRecordsTokensTimingAndCompaction() {
        registry().handle(messageUsage("usage-1", 10, 20, 30, 5, 0.002, 900), noopHandler());

        assertEquals(1, store.messageUsage.size());
        MessageUsageRow row = store.messageUsage.get(0);
        assertEquals("usage-1", row.messageId());
        assertEquals(10, row.inputTokens());
        assertEquals(20, row.outputTokens());
        assertEquals(30, row.totalTokens());
        assertEquals(5, row.cacheReadTokens());
        assertEquals(0.002, row.cost());
        assertEquals(900, row.elapsedMs());
        assertEquals(120, row.timeToFirstTokenMs());
        assertFalse(row.compaction());
        assertEquals("m1", row.attribution().modelId());
    }

    @Test
    void harnessReportedModelOverridesTheSessionModel() {
        JsonNode meta = toJsonNode(obj("goose", obj("inference", obj()
                .put("provider", "openrouter")
                .put("requestedModel", "openrouter:auto")
                .put("resolvedModel", "openrouter/anthropic/claude-sonnet-4"))));
        SessionUpdate update = assistantChunkWithMeta("m-meta", meta);

        registry().handle(update, noopHandler());

        assertEquals("openrouter/anthropic/claude-sonnet-4",
                store.messages.get(0).attribution().modelId(),
                "the model the harness says answered wins over the dropdown value");
    }

    @Test
    void repeatedMessageUsageForTheSameMessageIsRecordedOnce() {
        SessionUpdate update = messageUsage("dup-1", 10, 20, 30, 5, 0.002, 900);
        MessageTypeRegistry registry = registry();
        registry.handle(update, noopHandler());
        registry.handle(update, noopHandler());

        assertEquals(1, store.messageUsage.size());
    }

    @Test
    void replayedMessageUsageIsNotCapturedWhileLoading() {
        SessionQuery loadingQuery = streamingSessionQueryWithState(SessionState.LOADING);
        when(lookupInstance.lookup(SessionQuery.class)).thenReturn(loadingQuery);

        registry().handle(messageUsage("loading-1", 10, 20, 30, 5, 0.002, 900), noopHandler());

        assertTrue(store.messageUsage.isEmpty());
    }

    @Test
    void usageUpdateCostIsCarriedVerbatimForDeltaComputation() {
        registry().handle(usageUpdate(101015, 1000000, 0.0738938), noopHandler());

        assertEquals(1, store.usage.size());
        assertEquals(0.0738938, store.usage.get(0).costAmount(), 1e-9);
        assertEquals("USD", store.usage.get(0).costCurrency());
        assertEquals("ses_capture", store.usage.get(0).attribution().sessionId());
        assertEquals("pi", store.usage.get(0).attribution().harnessId());
        assertEquals("/proj/a", store.usage.get(0).attribution().project());
    }

    @Test
    void replayedHistoryIsNotCaptured() {
        SessionQuery loadingQuery = streamingSessionQueryWithState(SessionState.LOADING);
        when(lookupInstance.lookup(SessionQuery.class)).thenReturn(loadingQuery);

        registry().handle(usageUpdate(1, 10, 0.5), noopHandler());
        registry().handle(assistantChunk("m-1"), noopHandler());

        assertTrue(store.usage.isEmpty(), "replayed usage must not be recorded");
        assertTrue(store.messages.isEmpty(), "replayed messages must not be counted");
    }

    @Test
    void repeatedMessageIdCountsOnce() {
        for (int i = 0; i < 5; i++) {
            registry().handle(assistantChunk("msg-1"), noopHandler());
        }
        assertEquals(1, store.messages.size(), "streaming chunks sharing an id count once");
        assertEquals(MessageKind.ASSISTANT, store.messages.get(0).kind());
    }

    @Test
    void distinctMessageIdsCountSeparately() {
        for (int i = 0; i < 3; i++) {
            registry().handle(assistantChunk("ses_distinct", "msg-" + i), noopHandler());
        }
        assertEquals(3, store.messages.size());
    }

    /**
     * The steer-echo skip must sit *after* capture: the text was typed by the user, so it
     * still belongs in the stats even though the panel already drew it locally. Swapping the
     * two statements in MessageTypeRegistry's user_message_chunk case would keep the display
     * assertion below green and silently drop the message from the usage data.
     */
    @Test
    void aSteeredEchoIsStillCapturedEvenThoughItIsNotDisplayed() {
        SteerEchoes.clear();
        SteerEchoes.expect("ses_capture", "steer_echo_capture_1");
        UIHandler handler = noopHandler();

        registry().handle(userChunk("steer_echo_capture_1", "hello"), handler);

        verify(handler, never()).displayMessage(any());
        assertEquals(1, store.messages.size(), "the steered message must still be counted");
        assertEquals(MessageKind.USER, store.messages.get(0).kind());
        assertEquals("ses_capture", store.messages.get(0).attribution().sessionId());
        SteerEchoes.clear();
    }

    /** Builds the user_message_chunk goose replays for a steer, carrying the steer's id. */
    private static SessionUpdate userChunk(String messageId, String text) {
        JsonNode content = toJsonNode(obj("type", "text").put("text", text));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.user_message_chunk).messageId(messageId).content(content).build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("ses_capture", data));
    }

    @Test
    void harnessSystemPromptThoughtIsFiltered() {
        ProcessControl proc = mock(ProcessControl.class);
        when(proc.getCapabilities()).thenReturn(HarnessCatalog.OPENHANDS);
        when(lookupInstance.lookup(ProcessControl.class)).thenReturn(proc);
        UIHandler handler = noopHandler();

        registry().handle(thoughtChunk("System Prompt:\nYou are OpenHands..."), handler);
        verify(handler, never()).displayMessage(any());

        when(proc.getCapabilities()).thenReturn(HarnessCatalog.OPENCODE);
        registry().handle(thoughtChunk("System Prompt:\nnot from OpenHands"), handler);
        verify(handler).displayMessage(any());
    }

    @Test
    void standaloneSystemReminderEchoNeverEntersTheChat() {
        UIHandler handler = noopHandler();

        registry().handle(userChunk("u1",
                "<system-reminder>\nEval runtime state is stale\n</system-reminder>"), handler);

        verify(handler, never()).displayMessage(any());
        verify(handler, never()).showStatus(any());
    }

    @Test
    void standaloneSystemNoticeBlockIsNotDropped() {
        // Notices are first-class ACP updates; an inline notice block is not stripped
        // with reminders and no longer goes to the status line.
        UIHandler handler = noopHandler();

        registry().handle(userChunk("u1",
                "<system-notice id=\"mcp-instructions\">\nserver changed\n</system-notice>"), handler);

        ProcessedMessage pm = captureDisplayed(handler);
        assertTrue(pm.text().contains("<system-notice id=\"mcp-instructions\">"));
        verify(handler, never()).showStatus(any());
    }

    @Test
    void everyNoticeBlockStaysInTheText() {
        UIHandler handler = noopHandler();

        registry().handle(userChunk("u1",
                "<system-notice>\nfirst\n</system-notice><system-notice>\nsecond\n</system-notice>"),
                handler);

        ProcessedMessage pm = captureDisplayed(handler);
        assertTrue(pm.text().contains("first"));
        assertTrue(pm.text().contains("second"));
        verify(handler, never()).showStatus(any());
    }

    @Test
    void userTextAroundASystemBlockKeepsOnlyTheTypedText() {
        UIHandler handler = noopHandler();

        registry().handle(userChunk("u1", "this message <system-reminder>be nice</system-reminder>"),
                handler);

        ProcessedMessage pm = captureDisplayed(handler);
        assertEquals(MessageType.user_message_chunk, pm.messageType());
        assertTrue(pm.text().contains("this message"));
        assertFalse(pm.text().contains("system-reminder"));
    }

    @Test
    void aNoticeInMixedTextStaysInTheBubble() {
        UIHandler handler = noopHandler();

        registry().handle(userChunk("u1",
                "look at this <system-notice>queue drained</system-notice>"), handler);

        ProcessedMessage pm = captureDisplayed(handler);
        assertTrue(pm.text().contains("look at this"));
        assertTrue(pm.text().contains("queue drained"));
        verify(handler, never()).showStatus(any());
    }

    @Test
    void messageUsageWithoutUsageObjectRecordsNothing() {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.message_usage).messageId("no-usage").build();
        SessionUpdate update = new SessionUpdate("2.0", "session/update",
                new SessionUpdate.Params("ses_capture", data));

        registry().handle(update, noopHandler());

        assertTrue(store.messageUsage.isEmpty());
    }

    @Test
    void messageUsageWithoutMessageIdIsRecordedEveryTime() {
        registry().handle(messageUsage(null, 1, 2, 3, 0, 0.0, 5), noopHandler());
        registry().handle(messageUsage(null, 1, 2, 3, 0, 0.0, 5), noopHandler());

        assertEquals(2, store.messageUsage.size(), "id-less (compaction) usage is real spend, never deduped");
        assertEquals(null, store.messageUsage.get(0).messageId());
    }

    @Test
    void blankMessageIdChunksCountEveryTime() {
        registry().handle(assistantChunk(null), noopHandler());
        registry().handle(assistantChunk(null), noopHandler());

        assertEquals(2, store.messages.size(), "a blank message id cannot be deduped");
    }

    @Test
    void usageUpdateWithCurrencyOnlyCostRecordsZeroAmount() {
        JsonNode cost = toJsonNode(obj("currency", "EUR"));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.usage_update).used(10L).size(100L).cost(cost).build();
        SessionUpdate update = new SessionUpdate("2.0", "session/update",
                new SessionUpdate.Params("ses_capture", data));

        registry().handle(update, noopHandler());

        assertEquals(1, store.usage.size());
        assertEquals(0.0, store.usage.get(0).costAmount(), 1e-9);
        assertEquals("EUR", store.usage.get(0).costCurrency());
    }

    @Test
    void blankSessionIdCapturesNothing() {
        registry().handle(assistantChunk("", "x-blank"), noopHandler());

        assertTrue(store.messages.isEmpty());
    }

    @Test
    void attributionWithoutSessionQueryIsAllNull() {
        when(lookupInstance.lookup(SessionQuery.class)).thenReturn(null);

        registry().handle(assistantChunk("m-nullq"), noopHandler());

        assertEquals(1, store.messages.size());
        Attribution attribution = store.messages.get(0).attribution();
        assertEquals("ses_capture", attribution.sessionId());
        assertEquals(null, attribution.harnessId());
        assertEquals(null, attribution.modelId());
        assertEquals(null, attribution.project());
    }

    @Test
    void requestedModelIsUsedWhenResolvedIsAbsent() {
        JsonNode meta = toJsonNode(obj("goose", obj("inference", obj()
                .put("requestedModel", "openrouter:auto"))));

        registry().handle(assistantChunkWithMeta("m-req", meta), noopHandler());

        assertEquals("openrouter:auto", store.messages.get(0).attribution().modelId());
    }

    @Test
    void shouldCaptureTable() {
        assertFalse(MessageTypeRegistry.shouldCapture(SessionState.LOADING));
        assertTrue(MessageTypeRegistry.shouldCapture(SessionState.STREAMING));
        assertTrue(MessageTypeRegistry.shouldCapture(null));
    }

    private static ProcessedMessage captureDisplayed(UIHandler handler) {
        ArgumentCaptor<ProcessedMessage> captor = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(handler).displayMessage(captor.capture());
        return captor.getValue();
    }

    /** Builds an agent_thought_chunk with the given text. */
    private static SessionUpdate thoughtChunk(String text) {
        JsonNode content = toJsonNode(obj("type", "text").put("text", text));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.agent_thought_chunk).content(content).build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("ses_capture", data));
    }

    private static SessionQuery streamingSessionQueryWithState(SessionState state) {
        return sessionQuery(state);
    }
}
