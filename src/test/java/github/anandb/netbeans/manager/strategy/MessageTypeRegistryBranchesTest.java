package github.anandb.netbeans.manager.strategy;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.logging.Level;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openide.util.Lookup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.contract.UpdateDispatcher;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.SteerEchoes;

/**
 * Branch coverage for {@link MessageTypeRegistry} paths not exercised by the
 * dispatch/capture/compaction/notice suites: {@code message} rendering, plan guards,
 * extraction tables, annotation filtering, Lookup failure, and tool-call terminal states.
 */
class MessageTypeRegistryBranchesTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private UIHandler handler;
    private MessageTypeRegistry registry;

    @BeforeEach
    void setUp() {
        handler = mock(UIHandler.class);
        registry = new MessageTypeRegistry();
        MessageTypeRegistry.invalidateSession("s1");
        SteerEchoes.clear();
    }

    // ---- renderMessage -------------------------------------------------------

    @Test
    void messageUserPromptWithPartsRendersAsUserChunk() {
        Message msg = new Message("m1", "user",
                new Message.Prompt("hello", List.of(
                        textPart("world"),
                        new Message.ContentPart("image", null, null, "pic.png", null, null, null, null, null, null))),
                null, null);

        registry.handle(update("s1", dataWithMessage(msg)), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.user_message_chunk, pm.messageType());
        assertEquals("hello\nworld\n[Image: pic.png]", pm.text());
        assertEquals("m1", pm.messageId());
        assertFalse(pm.streaming());
    }

    @Test
    void messageAssistantCompletionWithPartsRendersAsAgentChunk() {
        Message.ContentPart image = new Message.ContentPart("image", null, null, null,
                "image/png", "AA==", null, null, null, null);
        Message msg = new Message("m2", null, null,
                new Message.Completion("answer", List.of(textPart("part"), image), null, null), null);

        registry.handle(update("s1", dataWithMessage(msg)), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.agent_message_chunk, pm.messageType());
        assertEquals("answer\n\npart\n\n![image](data:image/png;base64,AA==)", pm.text());
    }

    @Test
    void messageNullAndBlankTextAreIgnored() {
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.message).build()), handler);
        Message blank = new Message("m3", "user", new Message.Prompt(null, null), null, null);
        registry.handle(update("s1", dataWithMessage(blank)), handler);

        verify(handler, never()).displayMessage(any());
    }

    // ---- plan guards ---------------------------------------------------------

    @Test
    void planWithoutEntriesArrayIsIgnored() {
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan).build()), handler);
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan).entries(toJsonNode(obj("content", "x"))).build()), handler);
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan).entries(toJsonNode(arr(val("not-a-plan-entry")))).build()), handler);

        verify(handler, never()).updatePlan(any());
    }

    @Test
    void planUpdateGuardsAndMarkdownDefaults() {
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan_update).build()), handler);
        registry.handle(update("s1", planUpdate(toJsonNode(obj("type", "items")))), handler);
        registry.handle(update("s1", planUpdate(toJsonNode(obj("type", "items").put("planId", "p1")))), handler);
        registry.handle(update("s1", planUpdate(toJsonNode(obj("type", "bogus").put("planId", "p1")))), handler);

        verify(handler, never()).updatePlanItems(any(), any());
        verify(handler, never()).updatePlanMarkdown(any(), any(), any());

        JsonNode markdown = toJsonNode(obj("type", "markdown").put("planId", "doc")
                .put("content", 42).put("path", 42));
        registry.handle(update("s1", planUpdate(markdown)), handler);
        verify(handler).updatePlanMarkdown("doc", "", null);
    }

    @Test
    void planRemovedWithoutIdIsIgnored() {
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan_removed).planId("").build()), handler);
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan_removed).build()), handler);

        verify(handler, never()).removePlan(any());
    }

    @Test
    void planPriorityWeightsCoverNullAndUnknown() throws Exception {
        JsonNode entries = MAPPER.readTree("""
                [{"content":"null-prio","status":"pending"},
                 {"content":"unknown-prio","status":"pending","priority":"urgent"},
                 {"content":"low","status":"pending","priority":"low"},
                 {"content":"high","status":"pending","priority":"high"}]""");
        registry.handle(update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.plan).entries(entries).build()), handler);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PlanEntry>> captor = ArgumentCaptor.forClass(List.class);
        verify(handler).updatePlan(captor.capture());
        assertEquals(List.of("high", "null-prio", "unknown-prio", "low"),
                captor.getValue().stream().map(PlanEntry::content).toList());
    }

    // ---- plan tool call detection ---------------------------------------------

    @Test
    void isPlanToolCallTable() {
        String valid = "[{\"content\":\"x\",\"status\":\"pending\",\"priority\":\"high\"}]";
        assertFalse(MessageTypeRegistry.isPlanToolCall(planToolUpdate("in_progress", rawOutput(valid))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(planToolUpdate("completed", null)));
        assertFalse(MessageTypeRegistry.isPlanToolCall(
                planToolUpdate("completed", toJsonNode(obj("other", "x")))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(
                planToolUpdate("completed", toJsonNode(obj("output", obj("a", 1))))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(planToolUpdate("completed", rawOutput("hello"))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(planToolUpdate("completed", rawOutput("[main abc123] msg"))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(planToolUpdate("completed", rawOutput("[ {bad"))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(planToolUpdate("completed", rawOutput("[]"))));
        assertFalse(MessageTypeRegistry.isPlanToolCall(
                planToolUpdate("completed", rawOutput("[{\"content\":\"x\"}]"))));
        assertTrue(MessageTypeRegistry.isPlanToolCall(planToolUpdate("completed", rawOutput(valid))));
    }

    // ---- extraction tables -----------------------------------------------------

    @Test
    void extractMarkdownTable() {
        assertEquals("", MessageTypeRegistry.extractMarkdown(null));
        assertEquals("hi", MessageTypeRegistry.extractMarkdown(toJsonNode(val("hi"))));
        JsonNode array = toJsonNode(arr(
                obj("type", "text").put("text", "words"),
                obj("type", "audio").put("data", "AAAA"),
                obj("type", "image").put("mimeType", "image/png").put("data", "AA=="),
                obj("type", "resource").put("uri", "file:///x.png")));
        assertEquals("words\n![image](data:image/png;base64,AA==)", MessageTypeRegistry.extractMarkdown(array));
        assertEquals("plain", MessageTypeRegistry.extractMarkdown(toJsonNode(obj("text", "plain"))));
        assertEquals("[Image]", MessageTypeRegistry.extractMarkdown(
                toJsonNode(obj("type", "image").put("mimeType", "text/html").put("data", "AA=="))));
        assertEquals("[Image: image/png]", MessageTypeRegistry.extractMarkdown(
                toJsonNode(obj("type", "image").put("mimeType", "image/png").put("data", ""))));
        assertEquals("[Image: image/png]", MessageTypeRegistry.extractMarkdown(
                toJsonNode(obj("type", "image").put("mimeType", "image/png").put("data", "not base64!!"))));
        String oversized = "A".repeat(14 * 1024 * 1024 + 1);
        JsonNode oversizedImage = MAPPER.createObjectNode()
                .put("type", "image").put("mimeType", "image/png").put("data", oversized);
        assertEquals("[Image: image/png]", MessageTypeRegistry.extractMarkdown(oversizedImage));
    }

    @Test
    void extractTextTable() {
        assertEquals("", MessageTypeRegistry.extractText(null));
        assertEquals("hi", MessageTypeRegistry.extractText(toJsonNode(val("hi"))));
        assertEquals("123", MessageTypeRegistry.extractText(toJsonNode(obj("text", 123))));
        JsonNode array = toJsonNode(arr(
                obj("type", "text").put("text", "a"),
                obj("type", "image").put("data", "AA=="),
                obj("type", "text")));
        assertEquals("a", MessageTypeRegistry.extractText(array));
        assertEquals("", MessageTypeRegistry.extractText(toJsonNode(obj("type", "image"))));
    }

    // ---- annotation filter -----------------------------------------------------

    @Test
    void annotationFilterSkipsAssistantAudienceAndHiddenTagsOnly() {
        registry.handle(update("s1", annotatedChunk(toJsonNode(obj("audience", arr(val("user"), val("assistant")))))), handler);
        registry.handle(update("s1", annotatedChunk(toJsonNode(obj("tags", arr(val("hidden")))))), handler);
        verify(handler, never()).displayMessage(any());

        registry.handle(update("s1", annotatedChunk(toJsonNode(obj("audience", arr(val("user")))))), handler);
        verify(handler, times(1)).displayMessage(any());
    }

    @Test
    void hasAnnotationFilterTable() {
        assertTrue(registry.hasAnnotationFilter(update("s1", data(MessageType.agent_message_chunk))));
        assertTrue(registry.hasAnnotationFilter(update("s1", data(MessageType.agent_thought_chunk))));
        assertTrue(registry.hasAnnotationFilter(update("s1", data(MessageType.user_message_chunk))));
        assertFalse(registry.hasAnnotationFilter(update("s1", data(MessageType.tool_call))));
    }

    // ---- Lookup ----------------------------------------------------------------

    @Test
    void getInstanceReturnsLookupRegistryAndThrowsOtherwise() {
        Lookup lookup = mock(Lookup.class);
        try (MockedStatic<Lookup> mocked = mockStatic(Lookup.class)) {
            mocked.when(Lookup::getDefault).thenReturn(lookup);
            when(lookup.lookup(UpdateDispatcher.class)).thenReturn(registry);
            assertEquals(registry, MessageTypeRegistry.getInstance());

            when(lookup.lookup(UpdateDispatcher.class)).thenReturn(mock(UpdateDispatcher.class));
            IllegalStateException ex = assertThrows(IllegalStateException.class, MessageTypeRegistry::getInstance);
            assertTrue(ex.getMessage().contains("not found in Lookup"), ex.getMessage());

            when(lookup.lookup(UpdateDispatcher.class)).thenReturn(null);
            assertThrows(IllegalStateException.class, MessageTypeRegistry::getInstance);
        }
    }

    // ---- session_info meta guards ----------------------------------------------

    @Test
    void queuedSteerWithBlankIdOrMalformedMetaIsIgnored() {
        registry.handle(update("s1", metaData(toJsonNode(obj("goose",
                obj("queuedSteer", obj("messageId", "")))))), handler);
        registry.handle(update("s1", metaData(toJsonNode(val("x")))), handler);
        registry.handle(update("s1", metaData(toJsonNode(obj("goose", "x")))), handler);

        verify(handler, never()).onSteerQueued(any(), any(), eq(true));
    }

    @Test
    void malformedRetryMetaIsIgnored() {
        registry.handle(update("s1", metaData(toJsonNode(obj("opencode/retry", obj("attempt", 0))))), handler);
        registry.handle(update("s1", metaData(toJsonNode(obj("opencode/retry", "oops")))), handler);

        verify(handler, never()).showRetryStatus(anyInt(), any(), any());
    }

    // ---- tool call terminal states ----------------------------------------------

    @Test
    void completedToolCallIsIgnoredOnSecondUpdate() {
        SessionUpdate.UpdateData call = toolCall("tc-done-1", "ls -la", "completed", null, null);
        registry.handle(update("s1", call), handler);
        registry.handle(update("s1", call), handler);

        verify(handler, times(1)).displayMessage(any());
    }

    @Test
    void failedEditToolCallsAreNotDisplayed() {
        registry.handle(update("s1", toolCall("tc-fail-1", "edit", "completed",
                "Error: Could not find oldString in the file.", null)), handler);
        registry.handle(update("s1", toolCall("tc-fail-2", "edit", "completed",
                "No changes to apply: oldString and newString are identical", null)), handler);

        verify(handler, never()).displayMessage(any());
    }

    @Test
    void toolTitleIntentBranches() {
        JsonNode intent = toJsonNode(obj("intent", "quiet intent"));
        registry.handle(update("s1", toolCall("tc-intent-1", "run the thing", "completed", null, intent)), handler);
        assertTrue(captureDisplayed().toolTitle().contains(" · quiet intent"), captureDisplayed().toolTitle());

        registry.handle(update("s1", toolCall("tc-intent-2", "quiet intent first", "completed", null, intent)), handler);
        assertFalse(captureDisplayed().toolTitle().contains(" · "), captureDisplayed().toolTitle());

        JsonNode numericIntent = toJsonNode(obj("intent", 42));
        registry.handle(update("s1", toolCall("tc-intent-3", "plain", "completed", null, numericIntent)), handler);
        assertFalse(captureDisplayed().toolTitle().contains("42"), captureDisplayed().toolTitle());
    }

    // ---- notice escaping --------------------------------------------------------

    @Test
    void noticeEscapesBlockMarkersAndWarnSeverity() {
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.notice)
                .title("# Head *x*")
                .description("1. first\n- second")
                .severity("warn")
                .build();

        registry.handle(update("s1", data), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(Level.WARNING, pm.severity());
        assertTrue(pm.text().contains("\\# Head \\*x\\*"), pm.text());
        assertTrue(pm.text().contains("1\\. first"), pm.text());
        assertTrue(pm.text().contains("\\- second"), pm.text());
    }

    // ---- helpers ------------------------------------------------------------------

    private ProcessedMessage captureDisplayed() {
        ArgumentCaptor<ProcessedMessage> captor = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(handler, atLeastOnce()).displayMessage(captor.capture());
        List<ProcessedMessage> all = captor.getAllValues();
        return all.get(all.size() - 1);
    }

    private static SessionUpdate update(String sessionId, SessionUpdate.UpdateData data) {
        return new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(sessionId, data));
    }

    private static SessionUpdate.UpdateData data(MessageType type) {
        return new SessionUpdate.UpdateData.Builder().type(type).build();
    }

    private static SessionUpdate.UpdateData dataWithMessage(Message message) {
        return new SessionUpdate.UpdateData.Builder().type(MessageType.message).message(message).build();
    }

    private static SessionUpdate.UpdateData planUpdate(JsonNode plan) {
        return new SessionUpdate.UpdateData.Builder().type(MessageType.plan_update).plan(plan).build();
    }

    private static SessionUpdate.UpdateData metaData(JsonNode meta) {
        return new SessionUpdate.UpdateData.Builder()
                .type(MessageType.session_info_update)
                .meta(meta)
                .build();
    }

    private static Message.ContentPart textPart(String text) {
        return new Message.ContentPart("text", text, null, null, null, null, null, null, null, null);
    }

    private static JsonNode rawOutput(String output) {
        return toJsonNode(obj("output", output));
    }

    private static SessionUpdate planToolUpdate(String status, JsonNode rawOutputNode) {
        return update("s1", new SessionUpdate.UpdateData.Builder()
                .type(MessageType.tool_call)
                .status(toJsonNode(val(status)))
                .rawOutput(rawOutputNode)
                .build());
    }

    private static SessionUpdate.UpdateData annotatedChunk(JsonNode annotations) {
        JsonNode content = toJsonNode(obj("type", "text").put("text", "hi").put("annotations", annotations));
        return new SessionUpdate.UpdateData.Builder()
                .type(MessageType.agent_message_chunk)
                .messageId("ann-1")
                .content(content)
                .build();
    }

    private static SessionUpdate.UpdateData toolCall(String messageId, String title, String status,
                                                     String textOverride, JsonNode meta) {
        JsonNode content = toJsonNode(arr(obj("type", "text")
                .put("text", textOverride != null ? textOverride : "output")));
        return new SessionUpdate.UpdateData.Builder()
                .type(MessageType.tool_call)
                .title(title)
                .messageId(messageId)
                .content(content)
                .status(toJsonNode(val(status)))
                .kind("execute")
                .toolCallId(messageId)
                .meta(meta)
                .build();
    }
}
