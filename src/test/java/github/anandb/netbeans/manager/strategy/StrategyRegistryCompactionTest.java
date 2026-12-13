package github.anandb.netbeans.manager.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.MapperSupplier;

/**
 * Standard ACP compaction reporting: one tool-style entry per compaction id, updated
 * in place, never captured as transcript content.
 */
class StrategyRegistryCompactionTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private UIHandler handler;
    private StrategyRegistry registry;

    @BeforeEach
    void setUp() {
        handler = mock(UIHandler.class);
        registry = new StrategyRegistry();
        StrategyRegistry.invalidateSession("s1");
    }

    @Test
    void inProgressEntryIsAToolStyleMessage() {
        registry.handle(compaction("s1", "c1", "in_progress", null, null), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.compaction_update, pm.messageType());
        assertEquals("compaction:c1", pm.messageId());
        assertEquals("Compacting context", pm.toolTitle());
        assertEquals("in_progress", pm.status());
        assertEquals("", pm.text());
        assertTrue(pm.streaming());
    }

    @Test
    void missingStatusMeansInProgress() {
        registry.handle(compaction("s1", "c1", null, null, null), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("Compacting context", pm.toolTitle());
        assertEquals("in_progress", pm.status());
    }

    @Test
    void chunksAccumulateAndTheCompletedSummaryReplacesThem() {
        registry.handle(chunkText("s1", "c1", "Retained: "), handler);
        registry.handle(chunkText("s1", "c1", "the plan."), handler);
        assertEquals("Retained: the plan.", captureDisplayed().text());

        registry.handle(compaction("s1", "c1", "completed", summary("Retained: the plan."), null),
                handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("Context compacted", pm.toolTitle());
        assertEquals("completed", pm.status());
        assertEquals("Retained: the plan.", pm.text(), "a summary array replaces the accumulation");
    }

    @Test
    void aNullSummaryClearsTheAccumulatedChunks() {
        registry.handle(chunkText("s1", "c1", "draft summary"), handler);

        registry.handle(compaction("s1", "c1", "in_progress", MAPPER.getNodeFactory().nullNode(),
                null), handler);

        assertEquals("", captureDisplayed().text());
    }

    @Test
    void aFailedEntryCarriesTheError() {
        registry.handle(compaction("s1", "c1", "failed", summary("partial"), "summary model unavailable"),
                handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("Compaction failed", pm.toolTitle());
        assertEquals("failed", pm.status());
        assertEquals("summary model unavailable", pm.text());
    }

    @Test
    void aCancelledEntryUsesItsOwnLabel() {
        registry.handle(compaction("s1", "c1", "cancelled", null, null), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("Compaction cancelled", pm.toolTitle());
        assertEquals("cancelled", pm.status());
    }

    @Test
    void aChunkBeforeAnyUpdateCreatesTheEntry() {
        registry.handle(chunkText("s1", "c1", "streamed summary"), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("compaction:c1", pm.messageId());
        assertEquals("Compacting context", pm.toolTitle());
        assertEquals("streamed summary", pm.text());
    }

    @Test
    void everyUpdateKeepsTheSameMessageId() {
        registry.handle(compaction("s1", "c1", "in_progress", null, null), handler);
        registry.handle(chunkText("s1", "c1", "body"), handler);
        registry.handle(compaction("s1", "c1", "completed", summary("body"), null), handler);

        assertEquals("compaction:c1", captureDisplayed().messageId());
    }

    @Test
    void distinctCompactionsUseDistinctIds() {
        registry.handle(compaction("s1", "c1", "completed", summary("one"), null), handler);
        String first = captureDisplayed().messageId();
        registry.handle(compaction("s1", "c2", "completed", summary("two"), null), handler);
        String second = captureDisplayed().messageId();

        assertEquals("compaction:c1", first);
        assertEquals("compaction:c2", second);
    }

    @Test
    void anUpdateWithoutCompactionIdIsIgnored() {
        registry.handle(compaction("s1", null, "in_progress", null, null), handler);

        verify(handler, never()).displayMessage(any());
    }

    @Test
    void aChunkAfterTheTerminalUpdateIsIgnored() {
        registry.handle(compaction("s1", "c1", "completed", summary("final summary"), null), handler);
        registry.handle(chunkText("s1", "c1", "late chunk"), handler);

        verify(handler, times(1)).displayMessage(any());
    }

    @Test
    void anUpdateWithoutSessionIdIsIgnored() {
        registry.handle(compaction(null, "c1", "in_progress", null, null), handler);

        verify(handler, never()).displayMessage(any());
    }

    @Test
    void anObjectShapedErrorStillShowsItsMessage() {
        ObjectNode update = MAPPER.createObjectNode();
        update.put("sessionUpdate", "compaction_update");
        update.put("compactionId", "c1");
        update.put("status", "failed");
        update.putObject("error").put("message", "summary model unavailable");

        registry.handle(wrap("s1", update), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals("Compaction failed", pm.toolTitle());
        assertEquals("summary model unavailable", pm.text(),
                "an object-shaped error must still surface its message");
    }

    @Test
    void aChunkMentioningDcpCleanupStaysACompactionEntry() {
        registry.handle(chunkText("s1", "c1", "DCP Sweep of the retained context"), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.compaction_update, pm.messageType(),
                "the DCP text heuristic must not reclassify compaction updates");
        assertEquals("DCP Sweep of the retained context", pm.text());
    }

    // ---- helpers ------------------------------------------------------------

    private ProcessedMessage captureDisplayed() {
        ArgumentCaptor<ProcessedMessage> captor = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(handler, atLeastOnce()).displayMessage(captor.capture());
        return captor.getValue();
    }

    private static JsonNode summary(String text) {
        return MAPPER.createArrayNode()
                .add(MAPPER.createObjectNode().put("type", "text").put("text", text));
    }

    private static SessionUpdate compaction(String sessionId, String compactionId, String status,
                                            JsonNode summary, String error) {
        ObjectNode update = MAPPER.createObjectNode();
        update.put("sessionUpdate", "compaction_update");
        if (compactionId != null) {
            update.put("compactionId", compactionId);
        }
        if (status != null) {
            update.put("status", status);
        }
        if (summary != null) {
            update.set("summary", summary);
        }
        if (error != null) {
            update.put("error", error);
        }
        return wrap(sessionId, update);
    }

    private static SessionUpdate chunkText(String sessionId, String compactionId, String text) {
        ObjectNode update = MAPPER.createObjectNode();
        update.put("sessionUpdate", "compaction_summary_chunk");
        update.put("compactionId", compactionId);
        update.set("content", MAPPER.createObjectNode().put("type", "text").put("text", text));
        return wrap(sessionId, update);
    }

    private static SessionUpdate wrap(String sessionId, ObjectNode update) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("method", "session/update");
        root.putObject("params").put("sessionId", sessionId).set("update", update);
        return MAPPER.convertValue(root, SessionUpdate.class);
    }
}
