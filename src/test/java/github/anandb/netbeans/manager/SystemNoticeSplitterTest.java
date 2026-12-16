package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import github.anandb.netbeans.json.MapperSupplier;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SystemNoticeSplitter}, covering combined user/assistant chunks,
 * multi-chunk streaming splits, role/turn flushes, safety caps, and non-text pass-through.
 */
class SystemNoticeSplitterTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private static JsonNode chunk(String sessionId, String updateType, String messageId, String text) {
        ObjectNode update = MAPPER.createObjectNode();
        update.put("sessionUpdate", updateType);
        if (messageId != null) {
            update.put("messageId", messageId);
        }
        update.set("content", toJsonNode(obj("type", "text").put("text", text)));
        ObjectNode root = MAPPER.createObjectNode();
        if (sessionId != null) {
            root.put("sessionId", sessionId);
        }
        root.set("update", update);
        return root;
    }

    private static String typeOf(JsonNode params) {
        JsonNode update = params.get("update");
        if (update != null && update.has("sessionUpdate")) {
            return update.get("sessionUpdate").asText();
        }
        return params.path("sessionUpdate").asText("");
    }

    private static String chunkTextOf(JsonNode params) {
        return params.at("/update/content/text").asText();
    }

    @Test
    void plainTextWithoutAngleBracketReturnsExactSameNode() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();
        JsonNode input = chunk("s1", "agent_message_chunk", "m1", "Hello, world!");

        List<JsonNode> out = splitter.process(input);

        assertEquals(1, out.size());
        assertSame(input, out.get(0));
    }

    @Test
    void nonNoticeAngleBracketsPassThroughImmediately() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        List<JsonNode> out1 = splitter.process(chunk("s1", "agent_message_chunk", "m1", "List<String> and a < b"));
        List<JsonNode> out2 = splitter.process(chunk("s1", "user_message_chunk", "u1",
                "<system-reminder>keep me for reminder stripper</system-reminder>"));
        List<JsonNode> out3 = splitter.process(chunk("s1", "agent_message_chunk", "m2",
                "<system-notice-extra>not a notice</system-notice-extra>"));

        assertEquals(1, out1.size());
        assertEquals("List<String> and a < b", chunkTextOf(out1.get(0)));
        assertEquals(1, out2.size());
        assertEquals("<system-reminder>keep me for reminder stripper</system-reminder>", chunkTextOf(out2.get(0)));
        assertEquals(1, out3.size());
        assertEquals("<system-notice-extra>not a notice</system-notice-extra>", chunkTextOf(out3.get(0)));
    }

    @Test
    void splitsCombinedUserMessageAndSystemNotice() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();
        JsonNode input = chunk("s1", "user_message_chunk", "u1",
                "its common enough<system-notice>\nBackground job grep-1 has completed.\n"
                        + "Resume your work using the result below.\n</system-notice>");

        List<JsonNode> out = splitter.process(input);

        assertEquals(2, out.size());
        assertEquals("user_message_chunk", typeOf(out.get(0)));
        assertEquals("u1", out.get(0).at("/update/messageId").asText());
        assertEquals("its common enough", chunkTextOf(out.get(0)));

        assertEquals("notice", typeOf(out.get(1)));
        assertEquals("s1", out.get(1).get("sessionId").asText());
        assertEquals("info", out.get(1).at("/update/severity").asText());
        assertEquals("Background job grep-1 has completed.\nResume your work using the result below.",
                out.get(1).at("/update/description").asText());
    }

    @Test
    void splitsAssistantTextBeforeMiddleAndAfterMultipleNotices() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();
        JsonNode input = chunk("s1", "agent_message_chunk", "a1",
                "before<system-notice>first</system-notice>middle"
                        + "<system-notice severity=\"warning\" title=\"Heads up\">second</system-notice>after");

        List<JsonNode> out = splitter.process(input);

        assertEquals(5, out.size());
        assertEquals("agent_message_chunk", typeOf(out.get(0)));
        assertEquals("before", chunkTextOf(out.get(0)));

        assertEquals("notice", typeOf(out.get(1)));
        assertEquals("info", out.get(1).at("/update/severity").asText());
        assertEquals("first", out.get(1).at("/update/description").asText());

        assertEquals("agent_message_chunk", typeOf(out.get(2)));
        assertEquals("middle", chunkTextOf(out.get(2)));

        assertEquals("notice", typeOf(out.get(3)));
        assertEquals("warning", out.get(3).at("/update/severity").asText());
        assertEquals("Heads up", out.get(3).at("/update/title").asText());
        assertEquals("second", out.get(3).at("/update/description").asText());

        assertEquals("agent_message_chunk", typeOf(out.get(4)));
        assertEquals("after", chunkTextOf(out.get(4)));
    }

    @Test
    void standaloneSystemNoticeEmitsOnlyNoticeWithoutBlankSurround() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();
        JsonNode input = chunk("s1", "user_message_chunk", "u1",
                "  \n<system-notice id=\"mcp\">server changed</system-notice>\n  ");

        List<JsonNode> out = splitter.process(input);

        assertEquals(1, out.size());
        assertEquals("notice", typeOf(out.get(0)));
        assertEquals("server changed", out.get(0).at("/update/description").asText());
    }

    @Test
    void reassemblesOpeningTagBodyAndClosingTagAcrossStreamingChunks() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        List<JsonNode> c1 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "hello <sys"));
        assertEquals(1, c1.size());
        assertEquals("hello ", chunkTextOf(c1.get(0)));

        List<JsonNode> c2 = splitter.process(chunk("s1", "agent_message_chunk", "a1",
                "tem-notice level='error'>line 1"));
        assertTrue(c2.isEmpty());

        // Interleaved usage_update must not abort the in-flight notice buffer.
        JsonNode usage = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "usage_update").put("used", 10).put("size", 100)));
        List<JsonNode> cu = splitter.process(usage);
        assertEquals(1, cu.size());
        assertSame(usage, cu.get(0));

        List<JsonNode> c3 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "\nline 2</sys"));
        assertTrue(c3.isEmpty());

        List<JsonNode> c4 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "tem-notice >"));
        assertEquals(1, c4.size());
        assertEquals("notice", typeOf(c4.get(0)));
        assertEquals("error", c4.get(0).at("/update/severity").asText());
        assertEquals("line 1\nline 2", c4.get(0).at("/update/description").asText());

        // Trailing whitespace right after notice is skipped; subsequent real text emits normally.
        List<JsonNode> c5 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "\n\n"));
        assertTrue(c5.isEmpty());

        List<JsonNode> c6 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "next paragraph"));
        assertEquals(1, c6.size());
        assertEquals("agent_message_chunk", typeOf(c6.get(0)));
        assertEquals("next paragraph", chunkTextOf(c6.get(0)));
    }

    @Test
    void falseAlarmTagPrefixFlushesWhenNextChunkDiverges() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        List<JsonNode> c1 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "use <sys"));
        assertEquals(1, c1.size());
        assertEquals("use ", chunkTextOf(c1.get(0)));

        List<JsonNode> c2 = splitter.process(chunk("s1", "agent_message_chunk", "a1", "tem.out"));
        assertEquals(1, c2.size());
        assertEquals("<system.out", chunkTextOf(c2.get(0)));
    }

    @Test
    void flushesPendingBufferOnRoleChangeMessageIdChangeToolCallTurnEndAndSessionFlush() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        // Role switch flushes partial prefix before new role chunk.
        splitter.process(chunk("s1", "user_message_chunk", "u1", "a<sys"));
        List<JsonNode> switched = splitter.process(chunk("s1", "agent_message_chunk", "a1", "ok"));
        assertEquals(2, switched.size());
        assertEquals("user_message_chunk", typeOf(switched.get(0)));
        assertEquals("<sys", chunkTextOf(switched.get(0)));
        assertEquals("agent_message_chunk", typeOf(switched.get(1)));

        // MessageId change flushes unclosed notice as original chunk text.
        splitter.process(chunk("s1", "agent_message_chunk", "a1", "<system-notice>unclosed"));
        List<JsonNode> idChanged = splitter.process(chunk("s1", "agent_message_chunk", "a2", "fresh"));
        assertEquals(2, idChanged.size());
        assertEquals("a1", idChanged.get(0).at("/update/messageId").asText());
        assertEquals("<system-notice>unclosed", chunkTextOf(idChanged.get(0)));
        assertEquals("a2", idChanged.get(1).at("/update/messageId").asText());

        // Tool call flushes pending buffer first.
        splitter.process(chunk("s1", "agent_message_chunk", "a2", "<system"));
        JsonNode toolCall = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "tool_call").put("toolCallId", "tc-1")));
        List<JsonNode> toolOut = splitter.process(toolCall);
        assertEquals(2, toolOut.size());
        assertEquals("<system", chunkTextOf(toolOut.get(0)));
        assertEquals("tool_call", typeOf(toolOut.get(1)));

        // Explicit flushSession flushes remaining session buffer without touching other sessions.
        splitter.process(chunk("s1", "agent_message_chunk", "a3", "<sys"));
        splitter.process(chunk("s2", "agent_message_chunk", "b1", "<sys"));
        List<JsonNode> s1Flushed = splitter.flushSession("s1");
        assertEquals(1, s1Flushed.size());
        assertEquals("<sys", chunkTextOf(s1Flushed.get(0)));
        List<JsonNode> allFlushed = splitter.flushAll();
        assertEquals(1, allFlushed.size());
        assertEquals("s2", allFlushed.get(0).get("sessionId").asText());
    }

    @Test
    void unclosedNoticeBeforeRealNoticeFlushesFirstAndEmitsSecond() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();
        JsonNode input = chunk("s1", "agent_message_chunk", "a1",
                "See <system-notice> in prose <system-notice>real body</system-notice>");

        List<JsonNode> out = splitter.process(input);

        assertEquals(3, out.size());
        assertEquals("agent_message_chunk", typeOf(out.get(0)));
        assertEquals("See ", chunkTextOf(out.get(0)));
        assertEquals("agent_message_chunk", typeOf(out.get(1)));
        assertEquals("<system-notice> in prose ", chunkTextOf(out.get(1)));
        assertEquals("notice", typeOf(out.get(2)));
        assertEquals("real body", out.get(2).at("/update/description").asText());
    }

    @Test
    void runawayOpenTagAndRunawayNoticeFlushSafely() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        // Runaway unclosed opening tag (> 2048 chars without '>')
        List<JsonNode> openOut = splitter.process(chunk("s1", "agent_message_chunk", "a1",
                "<system-notice " + "x".repeat(2100)));
        assertEquals(1, openOut.size());
        assertTrue(chunkTextOf(openOut.get(0)).startsWith("<system-notice "));

        // Runaway unclosed notice body (> 262144 chars without '</system-notice>')
        List<JsonNode> bodyOut = splitter.process(chunk("s1", "agent_message_chunk", "a1",
                "<system-notice>" + "y".repeat(262_200)));
        assertEquals(1, bodyOut.size());
        assertTrue(chunkTextOf(bodyOut.get(0)).startsWith("<system-notice>"));
    }

    @Test
    void clearAndNullParamsAreSafe() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();
        assertTrue(splitter.process(null).isEmpty());
        assertTrue(splitter.process(MAPPER.nullNode()).isEmpty());
        JsonNode scalar = MAPPER.getNodeFactory().textNode("raw");
        assertSame(scalar, splitter.process(scalar).get(0));
        assertTrue(splitter.flushSession(null).isEmpty());
        assertTrue(splitter.flushAll().isEmpty());

        splitter.process(chunk("s1", "agent_message_chunk", "a1", "<sys"));
        splitter.clear();
        assertTrue(splitter.flushAll().isEmpty());
    }

    @Test
    void doesNotSplitToolOutputThoughtsOrHiddenAnnotations() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        JsonNode tool = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "tool_call_update")
                        .put("toolCallId", "tc-1")
                        .put("content", obj("type", "text").put("text", "<system-notice>file</system-notice>"))));
        JsonNode thought = chunk("s1", "agent_thought_chunk", "t1", "<system-notice>thinking</system-notice>");
        JsonNode hidden = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "user_message_chunk")
                        .put("content", obj("type", "text")
                                .put("text", "<system-notice>hidden</system-notice>")
                                .put("annotations", obj("tags", arr("hidden"))))));

        assertSame(tool, splitter.process(tool).get(0));
        assertSame(thought, splitter.process(thought).get(0));
        assertSame(hidden, splitter.process(hidden).get(0));
    }

    @Test
    void splitsArrayContentAndTextualContentAndMessageUpdates() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        // Textual content shape
        JsonNode textual = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "user_message_chunk")
                        .put("content", "hi<system-notice>note</system-notice>")));
        List<JsonNode> textOut = splitter.process(textual);
        assertEquals(2, textOut.size());
        assertEquals("hi", textOut.get(0).at("/update/content").asText());
        assertEquals("notice", typeOf(textOut.get(1)));
        assertEquals("note", textOut.get(1).at("/update/description").asText());

        // Array content shape with image + text
        JsonNode arrayChunk = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "agent_message_chunk")
                        .put("content", arr(
                                obj("type", "image").put("mimeType", "image/png").put("data", "AA=="),
                                obj("type", "text").put("text", "look<system-notice>alert</system-notice>")))));
        List<JsonNode> arrOut = splitter.process(arrayChunk);
        assertEquals(3, arrOut.size());
        assertEquals("image", arrOut.get(0).at("/update/content/0/type").asText());
        assertEquals("look", arrOut.get(1).at("/update/content/0/text").asText());
        assertEquals("notice", typeOf(arrOut.get(2)));
        assertEquals("alert", arrOut.get(2).at("/update/description").asText());

        // Non-streaming message update
        JsonNode msgUpdate = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "message")
                        .put("message", obj("id", "m1").put("type", "user")
                                .put("prompt", obj("text", "asked<system-notice>done</system-notice>")))));
        List<JsonNode> msgOut = splitter.process(msgUpdate);
        assertEquals(2, msgOut.size());
        assertEquals("message", typeOf(msgOut.get(0)));
        assertEquals("asked", msgOut.get(0).at("/update/message/prompt/text").asText());
        assertEquals("notice", typeOf(msgOut.get(1)));
        assertEquals("done", msgOut.get(1).at("/update/description").asText());
    }

    @Test
    void messageUpdatesWithPartsThinkingAndToolCallsAreHandled() {
        SystemNoticeSplitter splitter = new SystemNoticeSplitter();

        // Thinking message is not split.
        JsonNode thinking = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "message")
                        .put("message", obj("id", "m1").put("type", "assistant").put("state", "thinking")
                                .put("completion", obj("text", "<system-notice>raw</system-notice>")))));
        assertSame(thinking, splitter.process(thinking).get(0));

        // Assistant message without notice passes through unchanged.
        JsonNode plainMsg = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "message")
                        .put("message", obj("id", "m2").put("type", "assistant")
                                .put("completion", obj("text", "normal reply")))));
        assertSame(plainMsg, splitter.process(plainMsg).get(0));

        // Assistant message with text, parts (text + image), and toolCalls.
        JsonNode richMsg = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "message")
                        .put("message", obj("id", "m3").put("type", "assistant")
                                .put("completion", obj("text", "intro<system-notice>n1</system-notice>outro")
                                        .put("parts", arr(
                                                obj("type", "text").put("text", "p1<system-notice>n2</system-notice>p2"),
                                                obj("type", "image").put("mimeType", "image/png").put("data", "AA==")))
                                        .put("toolCalls", arr(obj("id", "tc1").put("name", "read")))))));
        List<JsonNode> richOut = splitter.process(richMsg);
        assertEquals(8, richOut.size());
        assertEquals("intro", richOut.get(0).at("/update/message/completion/text").asText());
        assertEquals("notice", typeOf(richOut.get(1)));
        assertEquals("n1", richOut.get(1).at("/update/description").asText());
        assertEquals("outro", richOut.get(2).at("/update/message/completion/text").asText());
        assertEquals("p1", richOut.get(3).at("/update/message/completion/parts/0/text").asText());
        assertEquals("notice", typeOf(richOut.get(4)));
        assertEquals("n2", richOut.get(4).at("/update/description").asText());
        assertEquals("p2", richOut.get(5).at("/update/message/completion/parts/0/text").asText());
        assertEquals("image", richOut.get(6).at("/update/message/completion/parts/0/type").asText());
        assertEquals("read", richOut.get(7).at("/update/message/completion/toolCalls/0/name").asText());

        // Array content without angle brackets returns exact node; textual turn-end flushes open buffer.
        JsonNode plainArray = toJsonNode(obj("sessionId", "s1")
                .put("update", obj("sessionUpdate", "agent_message_chunk")
                        .put("content", arr(obj("type", "text").put("text", "plain")))));
        assertSame(plainArray, splitter.process(plainArray).get(0));

        splitter.process(chunk(null, "agent_message_chunk", null, "<sys"));
        JsonNode endTurn = toJsonNode(obj("sessionUpdate", "end_turn"));
        List<JsonNode> endOut = splitter.process(endTurn);
        assertEquals(2, endOut.size());
        assertEquals("<sys", endOut.get(0).at("/update/content/text").asText());
        assertSame(endTurn, endOut.get(1));
    }
}
