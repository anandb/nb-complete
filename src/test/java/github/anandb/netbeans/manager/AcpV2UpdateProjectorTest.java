package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionUpdate;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AcpV2UpdateProjectorTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private List<SessionUpdate> updates;
    private AcpV2UpdateProjector projector;

    @BeforeEach
    void setUp() {
        updates = new ArrayList<>();
        projector = new AcpV2UpdateProjector(updates::add);
    }

    private void send(String sessionId, JsonNode update) {
        var params = MAPPER.createObjectNode();
        params.put("sessionId", sessionId);
        params.set("update", update);
        projector.handle(params);
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void localUserEchoIsSuppressedWhetherAckArrivesBeforeOrAfterMessage() {
        projector.expectLocalUserEcho("s1");
        send("s1", json("{\"sessionUpdate\":\"user_message\",\"messageId\":\"m1\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}"));
        assertTrue(updates.isEmpty(), "early user_message is the local echo");
        projector.recordPromptAck("s1", json("{\"messageId\":\"m1\"}"));
        assertTrue(updates.isEmpty());

        projector.expectLocalUserEcho("s1");
        projector.recordPromptAck("s1", json("{\"messageId\":\"m2\"}"));
        send("s1", json("{\"sessionUpdate\":\"user_message\",\"messageId\":\"m2\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"again\"}]}"));
        assertTrue(updates.isEmpty(), "late user_message carrying the ack id is suppressed");

        send("s1", json("{\"sessionUpdate\":\"user_message\",\"messageId\":\"replay1\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"old\"}]}"));
        assertEquals(1, updates.size());
        assertEquals(MessageType.user_message_chunk, updates.get(0).update().type());
        assertEquals("replay1", updates.get(0).update().messageId());
    }

    @Test
    void promptFailureDropsExpectationWithoutConsumingNextReplayMessage() {
        projector.expectLocalUserEcho("s1");
        projector.cancelLocalEchoExpectation("s1");
        send("s1", json("{\"sessionUpdate\":\"user_message\",\"messageId\":\"r1\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"history\"}]}"));
        assertEquals(1, updates.size());
    }

    @Test
    void stateUpdateMapsStateStopReasonAndError() {
        send("s1", json("{\"sessionUpdate\":\"state_update\",\"state\":\"idle\","
                + "\"stopReason\":\"error\",\"error\":{\"code\":-32603,\"message\":\"boom\"}}"));
        assertEquals(1, updates.size());
        SessionUpdate.UpdateData data = updates.get(0).update();
        assertEquals(MessageType.state_update, data.type());
        assertEquals("idle", data.state());
        assertEquals("error", data.stopReason());
        assertEquals("boom", data.error().get("message").asText());
    }

    @Test
    void wholeMessagesAndThoughtsMapToExistingChunkShapes() {
        send("s1", json("{\"sessionUpdate\":\"agent_message\",\"messageId\":\"a1\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}"));
        send("s1", json("{\"sessionUpdate\":\"agent_thought\",\"messageId\":\"t1\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"thinking\"}]}"));
        send("s1", json("{\"sessionUpdate\":\"agent_message_chunk\",\"messageId\":\"a1\","
                + "\"content\":{\"type\":\"text\",\"text\":\" more\"}}"));
        assertEquals(3, updates.size());
        assertEquals(MessageType.agent_message_chunk, updates.get(0).update().type());
        assertEquals(MessageType.agent_thought_chunk, updates.get(1).update().type());
        assertEquals("a1", updates.get(2).update().messageId());
    }

    @Test
    void toolCallPatchesAndContentChunksAccumulate() {
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"title\":\"Run tests\",\"kind\":\"execute\",\"status\":\"in_progress\","
                + "\"content\":[{\"type\":\"terminal\",\"terminalId\":\"term1\"}]}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_content_chunk\",\"toolCallId\":\"c1\","
                + "\"content\":{\"type\":\"content\",\"content\":{\"type\":\"text\","
                + "\"text\":\"42 passed\"}}}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"status\":\"completed\"}"));
        assertEquals(3, updates.size());
        SessionUpdate last = updates.get(2);
        assertEquals(MessageType.tool_call_update, last.update().type());
        assertEquals("Run tests", last.update().title());
        assertEquals("completed", last.status());
        assertTrue(last.update().content().toString().contains("42 passed"));
    }

    @Test
    void nullPatchFieldClearsStoredValue() {
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"title\":\"Run\",\"status\":\"in_progress\"}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"title\":null}"));
        assertEquals(2, updates.size());
        assertEquals(null, updates.get(1).update().title());
        assertEquals("in_progress", updates.get(1).status());
    }

    @Test
    void toolCallNameSurvivesPatchesAndClearsOnNull() {
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"name\":\"grep\",\"title\":\"Searching\",\"status\":\"in_progress\"}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"status\":\"completed\"}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"name\":null}"));
        assertEquals(3, updates.size());
        assertEquals("grep", updates.get(0).update().name());
        assertEquals("grep", updates.get(1).update().name());
        assertEquals(null, updates.get(2).update().name());
    }

    @Test
    void terminalSnapshotChunksAndReplacementProjectIntoToolContent() {
        String snapshot = Base64.getEncoder().encodeToString(
                "hello\n".getBytes(StandardCharsets.UTF_8));
        send("s1", json("{\"sessionUpdate\":\"terminal_update\",\"terminalId\":\"term1\","
                + "\"command\":\"ls\",\"cwd\":\"/work\",\"output\":{\"data\":\"" + snapshot + "\"}}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\","
                + "\"title\":\"ls\",\"kind\":\"execute\",\"status\":\"in_progress\","
                + "\"content\":[{\"type\":\"terminal\",\"terminalId\":\"term1\"}]}"));
        assertTrue(updates.get(0).update().content().toString().contains("$ ls"));
        assertTrue(updates.get(0).update().content().toString().contains("hello"));

        String ansi = Base64.getEncoder().encodeToString(
                "\u001B[31mred\u001B[0m\n".getBytes(StandardCharsets.UTF_8));
        send("s1", json("{\"sessionUpdate\":\"terminal_output_chunk\",\"terminalId\":\"term1\","
                + "\"data\":\"" + ansi + "\"}"));
        assertEquals(2, updates.size());
        String projected = updates.get(1).update().content().toString();
        assertTrue(projected.contains("red"));
        assertFalse(projected.contains("\\u001B"));

        String replaced = Base64.getEncoder().encodeToString("new".getBytes(StandardCharsets.UTF_8));
        send("s1", json("{\"sessionUpdate\":\"terminal_update\",\"terminalId\":\"term1\","
                + "\"output\":{\"data\":\"" + replaced + "\"},\"exitStatus\":{\"exitCode\":0}}"));
        String finalText = updates.get(2).update().content().toString();
        assertTrue(finalText.contains("new"));
        assertTrue(finalText.contains("exit code: 0"));
        assertFalse(finalText.contains("hello"));
    }

    @Test
    void terminalChunksJoinSplitUtf8CodePoint() {
        byte[] euro = "€".getBytes(StandardCharsets.UTF_8);
        String first = Base64.getEncoder().encodeToString(new byte[]{euro[0], euro[1]});
        String rest = Base64.getEncoder().encodeToString(new byte[]{euro[2]});
        send("s1", json("{\"sessionUpdate\":\"terminal_update\",\"terminalId\":\"t\","
                + "\"command\":\"echo\",\"output\":{\"data\":\"\"}}"));
        send("s1", json("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c\","
                + "\"title\":\"echo\",\"content\":[{\"type\":\"terminal\",\"terminalId\":\"t\"}]}"));
        send("s1", json("{\"sessionUpdate\":\"terminal_output_chunk\",\"terminalId\":\"t\","
                + "\"data\":\"" + first + "\"}"));
        send("s1", json("{\"sessionUpdate\":\"terminal_output_chunk\",\"terminalId\":\"t\","
                + "\"data\":\"" + rest + "\"}"));
        String text = updates.get(updates.size() - 1).update().content().toString();
        assertTrue(text.contains("€"), "split bytes recombine into the code point");
    }

    @Test
    void usageUpdatePatchesOmittedFieldsAndClearsNull() {
        send("s1", json("{\"sessionUpdate\":\"usage_update\",\"used\":10,\"size\":100}"));
        send("s1", json("{\"sessionUpdate\":\"usage_update\",\"size\":200}"));
        send("s1", json("{\"sessionUpdate\":\"usage_update\",\"size\":null}"));
        assertEquals(3, updates.size());
        assertEquals(10L, updates.get(0).update().used());
        assertEquals(100L, updates.get(0).update().size());
        assertEquals(10L, updates.get(1).update().used());
        assertEquals(200L, updates.get(1).update().size());
        assertEquals(0L, updates.get(2).update().size());
    }

    @Test
    void configOptionUpdateAcceptsConfigIdAndKeepsModelCategory() {
        send("s1", json("{\"sessionUpdate\":\"config_option_update\",\"configOptions\":[{"
                + "\"type\":\"select\",\"configId\":\"model\",\"name\":\"Model\","
                + "\"category\":\"model\",\"currentValue\":\"p:m\","
                + "\"options\":[{\"value\":\"p:m\",\"name\":\"M\"}]}]}"));
        assertEquals(1, updates.size());
        SessionUpdate.UpdateData data = updates.get(0).update();
        assertNotNull(data.configOptions());
        assertEquals("model", data.configOptions().get(0).id());
        assertEquals("model", data.configOptions().get(0).category());
        assertEquals("p:m", data.configOptions().get(0).currentValue());
    }

    @Test
    void prefillProgressProjectsToStatusMessage() {
        send("s1", json("{\"sessionUpdate\":\"_prefill_progress\",\"processed\":12,\"total\":40}"));
        send("s1", json("{\"sessionUpdate\":\"_prefill_progress\",\"processed\":40,\"total\":40,\"done\":true}"));

        assertEquals(2, updates.size());
        assertEquals(MessageType.status_message, updates.get(0).update().type());
        assertEquals("Prefilling prompt 12/40",
                updates.get(0).statusMessage().path("message").asText());
        assertEquals(MessageType.status_message, updates.get(1).update().type());
        assertEquals("Prefill complete",
                updates.get(1).statusMessage().path("message").asText());
    }

    @Test
    void planUpdateAndPlanRemovedAreProjected() {
        send("s1", json("{\"sessionUpdate\":\"plan_update\",\"plan\":{"
                + "\"type\":\"items\",\"planId\":\"p1\",\"entries\":["
                + "{\"content\":\"Analyze\",\"priority\":\"high\",\"status\":\"pending\"}]}}"));
        send("s1", json("{\"sessionUpdate\":\"plan_update\",\"plan\":{"
                + "\"type\":\"markdown\",\"planId\":\"doc\",\"content\":\"# Plan\",\"path\":\"/tmp/PLAN.md\"}}"));
        send("s1", json("{\"sessionUpdate\":\"plan_removed\",\"planId\":\"p1\"}"));

        assertEquals(3, updates.size());
        assertEquals(MessageType.plan_update, updates.get(0).update().type());
        assertEquals("items", updates.get(0).update().plan().path("type").asText());
        assertEquals("p1", updates.get(0).update().plan().path("planId").asText());
        assertEquals(MessageType.plan_update, updates.get(1).update().type());
        assertEquals("markdown", updates.get(1).update().plan().path("type").asText());
        assertEquals("/tmp/PLAN.md", updates.get(1).update().plan().path("path").asText());
        assertEquals(MessageType.plan_removed, updates.get(2).update().type());
        assertEquals("p1", updates.get(2).update().planId());
    }

    @Test
    void noticeIsProjectedWithSeverityTitleAndDescription() {
        send("s1", json("{\"sessionUpdate\":\"notice\",\"severity\":\"warning\","
                + "\"title\":\"MCP server unavailable\",\"description\":\"Continuing without it.\"}"));

        assertEquals(1, updates.size());
        SessionUpdate.UpdateData data = updates.get(0).update();
        assertEquals(MessageType.notice, data.type());
        assertEquals("warning", data.severity());
        assertEquals("MCP server unavailable", data.title());
        assertEquals("Continuing without it.", data.description());
    }

    @Test
    void compactionUpdateAppliesPatchSemanticsAndAccumulatesChunks() {
        // Initial update sets custom status and _meta.
        send("s1", json("{\"sessionUpdate\":\"compaction_update\",\"compactionId\":\"c1\","
                + "\"status\":\"summarizing\",\"_meta\":{\"a\":1,\"b\":2}}"));
        // Chunks append to summary while retaining prior status.
        send("s1", json("{\"sessionUpdate\":\"compaction_summary_chunk\",\"compactionId\":\"c1\","
                + "\"content\":{\"type\":\"text\",\"text\":\"Part 1. \"}}"));
        send("s1", json("{\"sessionUpdate\":\"compaction_summary_chunk\",\"compactionId\":\"c1\","
                + "\"content\":{\"type\":\"text\",\"text\":\"Part 2.\"}}"));
        // Partial patch omits status and summary, sets error, patches _meta (add c, remove a).
        send("s1", json("{\"sessionUpdate\":\"compaction_update\",\"compactionId\":\"c1\","
                + "\"error\":{\"message\":\"retrying\"},\"_meta\":{\"a\":null,\"c\":3}}"));
        // Null summary clears summary while retaining status and error.
        send("s1", json("{\"sessionUpdate\":\"compaction_update\",\"compactionId\":\"c1\","
                + "\"summary\":null}"));
        // Replay reset with empty array, then chunk, then terminal status clearing error.
        send("s1", json("{\"sessionUpdate\":\"compaction_update\",\"compactionId\":\"c1\","
                + "\"summary\":[]}"));
        send("s1", json("{\"sessionUpdate\":\"compaction_summary_chunk\",\"compactionId\":\"c1\","
                + "\"content\":{\"type\":\"text\",\"text\":\"Final summary\"}}"));
        send("s1", json("{\"sessionUpdate\":\"compaction_update\",\"compactionId\":\"c1\","
                + "\"status\":\"completed\",\"error\":null}"));

        assertEquals(8, updates.size());

        SessionUpdate.UpdateData patchedMeta = updates.get(3).update();
        assertEquals("summarizing", patchedMeta.statusText());
        assertEquals(2, patchedMeta.summary().size());
        assertEquals("retrying", patchedMeta.error().path("message").asText());
        assertFalse(patchedMeta.meta().has("a"));
        assertEquals(2, patchedMeta.meta().path("b").asInt());
        assertEquals(3, patchedMeta.meta().path("c").asInt());

        SessionUpdate.UpdateData cleared = updates.get(4).update();
        assertEquals("summarizing", cleared.statusText());
        assertEquals("retrying", cleared.error().path("message").asText());
        assertTrue(cleared.summary().isNull(), "explicit null summary must propagate to clear buffer");

        SessionUpdate.UpdateData completed = updates.get(7).update();
        assertEquals("completed", completed.statusText());
        assertNull(completed.error());
        assertEquals(1, completed.summary().size());
        assertEquals("Final summary", completed.summary().get(0).path("text").asText());
    }

    @Test
    void compactionSummaryStopsGrowingAtBlockCap() {
        for (int i = 0; i < 1005; i++) {
            send("s1", json("{\"sessionUpdate\":\"compaction_summary_chunk\",\"compactionId\":\"big\","
                    + "\"content\":{\"type\":\"text\",\"text\":\"x\"}}"));
        }
        assertEquals(1000, updates.size(), "chunks past the cap must not emit");
        assertEquals(1000, updates.get(updates.size() - 1).update().summary().size());
    }

    @Test
    void terminalCompactionStatusEvictsRetainedSummary() {
        send("s1", json("{\"sessionUpdate\":\"compaction_summary_chunk\",\"compactionId\":\"c1\","
                + "\"content\":{\"type\":\"text\",\"text\":\"first\"}}"));
        send("s1", json("{\"sessionUpdate\":\"compaction_update\",\"compactionId\":\"c1\","
                + "\"status\":\"completed\"}"));
        send("s1", json("{\"sessionUpdate\":\"compaction_summary_chunk\",\"compactionId\":\"c1\","
                + "\"content\":{\"type\":\"text\",\"text\":\"second-run\"}}"));

        SessionUpdate.UpdateData restarted = updates.get(updates.size() - 1).update();
        assertEquals(1, restarted.summary().size(),
                "a chunk after terminal status must start a fresh summary, not append to the evicted one");
        assertEquals("second-run", restarted.summary().get(0).path("text").asText());
        assertEquals("in_progress", restarted.statusText());
    }

    @Test
    void unknownVendorUpdateIsIgnored() {
        send("s1", json("{\"sessionUpdate\":\"_crow/kernel_reset\",\"foo\":1}"));
        send("s1", json("{\"sessionUpdate\":\"future_update\",\"foo\":1}"));
        assertTrue(updates.isEmpty());
    }
}
