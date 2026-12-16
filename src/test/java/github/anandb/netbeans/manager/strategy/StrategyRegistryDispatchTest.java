package github.anandb.netbeans.manager.strategy;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.nullValue;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.SteerEchoes;

/**
 * {@link StrategyRegistry} dispatch, exercised through its injectable {@link UIHandler}.
 * An empty Lookup is enough: every capture path (usage/message stats) is null-guarded.
 * Static guards (plan detection, capture window) live in {@link StrategyRegistryTest}.
 */
class StrategyRegistryDispatchTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private UIHandler handler;
    private StrategyRegistry registry;

    @BeforeEach
    void setUp() {
        handler = mock(UIHandler.class);
        registry = new StrategyRegistry();
        StrategyRegistry.invalidateSession("s1");
        SteerEchoes.clear();
    }

    // ---- dispatch guards ----------------------------------------------------

    @Test
    void updateWithoutTypeIsIgnored() {
        registry.handle(update("s1", data(null)), handler);

        verify(handler, never()).displayMessage(any());
        verify(handler, never()).updatePlan(any());
    }

    @Test
    void sessionInfoUpdateRendersNothing() {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
        registry.handle(update("s1", data), handler);

        verify(handler, never()).displayMessage(any());
        verify(handler, never()).updatePlan(any());
    }

    @Test
    void queuedSteerMetaMarksTheMessageAsQueued() {
        JsonNode meta = toJsonNode(obj("goose", obj("queuedSteer",
                obj("messageId", "steer_1").put("runId", "run-9"))));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        verify(handler).onSteerQueued("s1", "steer_1", true);
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void opencodeRetryMetaShowsTheRetryStatus() {
        JsonNode meta = toJsonNode(obj("opencode/retry", obj()
                .put("attempt", 2)
                .put("nextRetryAt", "2026-12-04T06:00:00Z")
                .put("error", obj("type", "provider.rate-limit").put("message", "slow down"))));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        verify(handler).showRetryStatus(2, "2026-12-04T06:00:00Z", "slow down");
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void aClearedRetryMetaRestoresTheRunningStatus() {
        JsonNode meta = toJsonNode(obj("opencode/retry", nullValue()));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        verify(handler).showRetryStatus(0, null, null);
    }

    @Test
    void opencodeCompactionMetaShowsProgress() {
        JsonNode meta = toJsonNode(obj("opencode/compaction",
                obj("status", "started").put("reason", "auto")));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.compaction_update, pm.messageType());
        assertEquals("Compacting context", pm.toolTitle());
        assertEquals("in_progress", pm.status());
        assertTrue(pm.messageId().startsWith("compaction:opencode:"), pm.messageId());
    }

    @Test
    void aFailedCompactionCarriesItsReason() {
        JsonNode meta = toJsonNode(obj("opencode/compaction", obj("status", "failed")
                .put("error", obj("message", "summary model unavailable"))));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.compaction_update, pm.messageType());
        assertEquals("Compaction failed", pm.toolTitle());
        assertEquals("summary model unavailable", pm.text());
    }

    @Test
    void aRetryWithoutAnAttemptIsIgnoredInsteadOfClearing() {
        JsonNode meta = toJsonNode(obj("opencode/retry",
                obj("nextRetryAt", "2026-12-04T06:00:00Z")));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        verify(handler, never()).showRetryStatus(anyInt(), any(), any());
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void aCompletedCompactionIsForwarded() {
        JsonNode meta = toJsonNode(obj("opencode/compaction", obj("status", "completed")));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);

        registry.handle(update("s1", data), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.compaction_update, pm.messageType());
        assertEquals("Context compacted", pm.toolTitle());
        assertEquals("completed", pm.status());
    }

    @Test
    void steerEchoClearsTheQueuedMarker() {
        SteerEchoes.expect("s1", "steer_1");

        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "hello", "steer_1")), handler);

        verify(handler).onSteerQueued("s1", "steer_1", false);
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void echoedSteerIsNotRenderedTwice() {
        SteerEchoes.expect("s1", "steer_1");

        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "hello", "steer_1")), handler);

        verify(handler, never()).displayMessage(any());
    }

    @Test
    void aSteerEchoWithoutAMessageIdIsMatchedByText() {
        SteerEchoes.expectText("s1", "hello");

        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "hello", null)), handler);

        verify(handler, never()).displayMessage(any());
        // The expectation is spent: the same text renders normally next time.
        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "hello", null)), handler);
        assertEquals("hello", captureDisplayed().text());
    }

    @Test
    void userMessageWithoutSteerExpectationIsRendered() {
        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "hello", "steer_2")), handler);

        ProcessedMessage msg = captureDisplayed();
        assertEquals("hello", msg.text());
    }

    @Test
    void chunkAnnotatedForTheAssistantIsSkipped() {
        JsonNode content = toJsonNode(obj("text", "internal reasoning")
                .put("annotations", obj("audience", arr("assistant"))));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.agent_message_chunk, null, null, "m1", content, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);

        registry.handle(update("s1", data), handler);

        verify(handler, never()).displayMessage(any());
    }

    // ---- text chunks --------------------------------------------------------

    @Test
    void agentChunkIsDisplayedAsStreamingMessage() {
        registry.handle(update("s1", chunk(MessageType.agent_message_chunk, "hello", "m1")), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.agent_message_chunk, pm.messageType());
        assertEquals("hello", pm.text());
        assertEquals("m1", pm.messageId());
        assertTrue(pm.streaming());
    }

    @Test
    void agentImageChunkBecomesInlineMarkdownDataUrl() {
        registry.handle(update("s1", imageChunk("image/png", "AAECAw==", "m1")), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.agent_message_chunk, pm.messageType());
        assertEquals("![image](data:image/png;base64,AAECAw==)", pm.text());
    }

    @Test
    void malformedAgentImageChunkDegradesToPlaceholder() {
        registry.handle(update("s1", imageChunk("image/png", "not base64!", "m1")), handler);

        assertEquals("[Image: image/png]", captureDisplayed().text());
    }

    @Test
    void userChunkIsDisplayed() {
        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "hi there", "u1")), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.user_message_chunk, pm.messageType());
        assertEquals("hi there", pm.text());
    }

    @Test
    void blankUserChunkIsSkipped() {
        registry.handle(update("s1", chunk(MessageType.user_message_chunk, "   ", "u1")), handler);

        verify(handler, never()).displayMessage(any());
    }

    // ---- usage and config ---------------------------------------------------

    @Test
    void usageUpdateForwardsTokens() {        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.usage_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, 120L, 1_000L, null, null, null, null);

        registry.handle(update("s1", data), handler);

        verify(handler).updateUsage(120L, 1_000L);
    }

    @Test
    void statusMessageIsShownAsLiveStatus() {
        JsonNode status = toJsonNode(obj("type", "progress").put("message", "Compacting conversation"));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.status_message, null, null, null, null, null, null, null,
                null, status, null, null, null, null, null, null, null, null, null, null, null);

        registry.handle(update("s1", data), handler);

        verify(handler).showStatus("Compacting conversation");
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void systemNoticeIsForwardedAsAPersistentNotice() {
        SessionUpdate notice = SessionUpdate.syntheticSystemNotice(
                "warning", "Retrying in 5 minutes.");

        registry.handle(update("s1", notice.update()), handler);

        verify(handler).onSystemNotice("warning", "Retrying in 5 minutes.");
        verify(handler, never()).displayMessage(any());
        verify(handler, never()).showStatus(any());
    }

    @Test
    void systemNoticeWithoutTextRendersNothing() {
        SessionUpdate notice = SessionUpdate.syntheticSystemNotice("warning", " ");

        registry.handle(update("s1", notice.update()), handler);

        verify(handler, never()).onSystemNotice(any(), any());
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void dcpTextInsideASystemNoticeDoesNotReclassifyIt() {
        // reClassify's tool heuristics run on update text; a synthetic notice whose
        // message happens to mention DCP must stay a notice, not become a tool bubble.
        SessionUpdate notice = SessionUpdate.syntheticSystemNotice(
                "warning", "DCP Sweep finished while the turn waits.");

        registry.handle(update("s1", notice.update()), handler);

        verify(handler).onSystemNotice("warning", "DCP Sweep finished while the turn waits.");
        verify(handler, never()).displayMessage(any());
        verify(handler, never()).showStatus(any());
    }

    @Test
    void statusMessageWithoutTextRendersNothing() {
        JsonNode status = toJsonNode(obj("type", "notice"));
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.status_message, null, null, null, null, null, null, null,
                null, status, null, null, null, null, null, null, null, null, null, null, null);

        registry.handle(update("s1", data), handler);

        verify(handler, never()).showStatus(any());
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void configOptionUpdateForwardsOptions() {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.config_option_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, List.of(), null, null, null, null, null, null);

        registry.handle(update("s1", data), handler);

        verify(handler).updateConfig(List.of());
        verify(handler, never()).displayMessage(any());
    }

    // ---- plan ---------------------------------------------------------------

    @Test
    void planEntriesAreSortedByPriority() throws Exception {
        JsonNode entries = MAPPER.readTree("""
                [{"content":"low item","status":"pending","priority":"low"},
                 {"content":"high item","status":"pending","priority":"high"},
                 {"content":"medium item","status":"pending","priority":"medium"}]""");
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.plan, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, entries, null, null, null);

        registry.handle(update("s1", data), handler);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PlanEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(handler).updatePlan(captor.capture());
        List<PlanEntry> plan = captor.getValue();
        assertEquals(3, plan.size());
        assertEquals("high item", plan.get(0).content());
        assertEquals("medium item", plan.get(1).content());
        assertEquals("low item", plan.get(2).content());
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void keyedPlanUpdateItemsAreSortedAndForwarded() throws Exception {
        JsonNode plan = MAPPER.readTree("""
                {"type":"items","planId":"p1","entries":[
                  {"content":"low","status":"pending","priority":"low"},
                  {"content":"high","status":"in-progress","priority":"high"}]}""");
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan_update)
                .plan(plan)
                .build();

        registry.handle(update("s1", data), handler);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PlanEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(handler).updatePlanItems(eq("p1"), captor.capture());
        assertEquals(List.of("high", "low"),
                captor.getValue().stream().map(PlanEntry::content).toList());
        verify(handler, never()).updatePlan(any());
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void keyedPlanUpdateMarkdownForwardsContentAndPath() throws Exception {
        JsonNode plan = MAPPER.readTree("""
                {"type":"markdown","planId":"doc","content":"# Design\\n- step","path":"/tmp/plan.md"}""");
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan_update)
                .plan(plan)
                .build();

        registry.handle(update("s1", data), handler);

        verify(handler).updatePlanMarkdown("doc", "# Design\n- step", "/tmp/plan.md");
        verify(handler, never()).updatePlan(any());
    }

    @Test
    void planRemovedForwardsPlanId() {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan_removed)
                .planId("p1")
                .build();

        registry.handle(update("s1", data), handler);

        verify(handler).removePlan("p1");
        verify(handler, never()).updatePlan(any());
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void emptyPlanIsIgnored() {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
                MessageType.plan, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, toJsonNode(arr()), null, null, null);

        registry.handle(update("s1", data), handler);

        verify(handler, never()).updatePlan(any());
    }

    // ---- tool calls ---------------------------------------------------------

    @Test
    void toolCallWithoutIdsIsSkipped() {
        registry.handle(update("s1", toolCall(null, null, "ls", "in_progress")), handler);

        verify(handler, never()).displayMessage(any());
    }

    @Test
    void toolCallIsDisplayedWithItsTitle() {
        registry.handle(update("s1", toolCall("m1", "s1", "ls -la", "in_progress")), handler);

        ProcessedMessage pm = captureDisplayed();
        assertTrue(pm.text().contains("ls -la"), pm.text());
        assertTrue(pm.toolTitle() != null && !pm.toolTitle().isBlank(), "tool title expected");
        assertTrue(pm.streaming());
    }

    @Test
    void completedToolCallIsNotDisplayedTwice() {
        registry.handle(update("s1", toolCall("m1", "s1", "ls", "in_progress")), handler);
        registry.handle(update("s1", toolCall("m1", "s1", "ls", "completed")), handler);

        verify(handler, times(1)).displayMessage(any());
    }

    @Test
    void toolTitleCarriesTheHarnessIntentLabel() {
        JsonNode meta = toJsonNode(obj("intent", "List workspace files"));
        registry.handle(update("s1", toolCall("m1", "s1", "ls -la", "in_progress", meta)), handler);

        ProcessedMessage pm = captureDisplayed();
        assertTrue(pm.toolTitle().contains("List workspace files"), pm.toolTitle());
        assertTrue(pm.toolTitle().contains("ls -la"), pm.toolTitle());
    }

    @Test
    void toolTitleDoesNotRepeatAnIntentThatIsAlreadyTheTitle() {
        JsonNode meta = toJsonNode(obj("intent", "ls -la"));
        registry.handle(update("s1", toolCall("m1", "s1", "ls -la", "in_progress", meta)), handler);

        ProcessedMessage pm = captureDisplayed();
        assertFalse(pm.toolTitle().contains(" · "), pm.toolTitle());
    }

    // ---- helpers ------------------------------------------------------------

    @Test
    void aCancelledOpencodeCompactionClosesTheRun() {
        registry.handle(update("s1", opencodeCompaction("started")), handler);
        registry.handle(update("s1", opencodeCompaction("cancelled")), handler);
        registry.handle(update("s1", opencodeCompaction("completed")), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("compaction:opencode:2", pm.messageId(),
                "a cancelled run must be closed so the next run keeps its own entry");
    }

    private static SessionUpdate.UpdateData opencodeCompaction(String status) {
        JsonNode meta = toJsonNode(obj("opencode/compaction", obj("status", status)));
        return new SessionUpdate.UpdateData(
                MessageType.session_info_update, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, meta);
    }

    private ProcessedMessage captureDisplayed() {
        ArgumentCaptor<ProcessedMessage> captor = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(handler, atLeastOnce()).displayMessage(captor.capture());
        return captor.getValue();
    }

    private static SessionUpdate update(String sessionId, SessionUpdate.UpdateData data) {
        return new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(sessionId, data));
    }

    /** An {@link SessionUpdate.UpdateData} with every field unset except the type. */
    private static SessionUpdate.UpdateData data(MessageType type) {
        return new SessionUpdate.UpdateData(type, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static SessionUpdate.UpdateData chunk(MessageType type, String text, String messageId) {
        JsonNode content = toJsonNode(obj("text", text));
        return new SessionUpdate.UpdateData(type, null, null, messageId, content, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static SessionUpdate.UpdateData imageChunk(String mimeType, String data, String messageId) {
        JsonNode content = toJsonNode(obj("type", "image").put("mimeType", mimeType).put("data", data));
        return new SessionUpdate.UpdateData(MessageType.agent_message_chunk, null, null, messageId,
                content, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }

    /** Wraps a tool-call status string as the JsonNode the wire record carries. */
    private static JsonNode text(String value) {
        return value == null ? null : toJsonNode(val(value));
    }

    private static SessionUpdate.UpdateData toolCall(String messageId, String toolCallId,
                                                     String command, String status) {
        return toolCall(messageId, toolCallId, command, status, null);
    }

    /** A tool call whose {@code _meta} carries the harness extras (omp's intent label). */
    private static SessionUpdate.UpdateData toolCall(String messageId, String toolCallId,
                                                     String command, String status, JsonNode meta) {
        JsonNode rawInput = toJsonNode(obj("command", command));
        JsonNode content = toJsonNode(arr(obj("type", "text").put("text", "output of " + command)));
        return new SessionUpdate.UpdateData.Builder()
                .type(MessageType.tool_call)
                .title(command)
                .rawInput(rawInput)
                .messageId(messageId)
                .content(content)
                .status(text(status))
                .kind("execute")
                .toolCallId(toolCallId)
                .meta(meta)
                .build();
    }
}
