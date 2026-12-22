package github.anandb.netbeans.ui.components.chat;


import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.MessageIdGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies bounded FIFO buffering, streaming chunk coalescing, pinned overflow
 * retention, token counting, and harness-specific merge rules in
 * {@link SessionLoadBuffer}.
 */
class SessionLoadBufferTest {

    @Test
    void evictsOldestTurnsAndLeadingActivityPastMaxMessages() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 2, false, false, id -> false, id -> { });

        buffer.offer(tool("t0", "Read a.java", "body0"));
        buffer.offer(user("u1", "first question"));
        buffer.offer(tool("t1", "Read b.java", "body1"));
        buffer.offer(assistant("a1", "first answer"));
        buffer.offer(thought("thinking hard"));
        buffer.offer(tool("t2", "Edit c.java", "body2"));
        buffer.offer(user("u2", "second question"));
        buffer.offer(assistant("a2", "second answer"));
        buffer.offer(tool("t3", "Run test", "ok"));

        SessionLoadBuffer.DrainResult result = buffer.drain();
        List<ProcessedMessage> kept = result.messages();
        assertTrue(result.firstUserEvicted(), "first user message was evicted");
        assertEquals(3, kept.size(), "last 2 conversation messages plus trailing tool must stay");
        assertEquals("second question", kept.get(0).text());
        assertEquals("second answer", kept.get(1).text());
        assertEquals("ok", kept.get(2).text());
        assertTrue(kept.stream().noneMatch(ProcessedMessage::streaming),
                "drained replay messages must be finalized (non-streaming)");
    }

    @Test
    void multiChunkMessagesCoalesceAndConsumeOnlyOneCapSlot() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 2, false, false, id -> false, id -> { });

        buffer.offer(user("u1", "old question"));
        buffer.offer(assistant("a1", "old reply"));
        buffer.offer(user("u2", "Hello "));
        buffer.offer(user("u2", "world!"));
        for (int i = 0; i < 10; i++) {
            buffer.offer(assistant("a2", "chunk" + i + " "));
        }

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(2, kept.size(), "coalesced user and 10-chunk assistant must count as 2 messages");
        assertEquals("Hello world!", kept.get(0).text());
        assertEquals("chunk0 chunk1 chunk2 chunk3 chunk4 chunk5 chunk6 chunk7 chunk8 chunk9 ",
                kept.get(1).text());
        assertFalse(kept.get(0).streaming());
        assertFalse(kept.get(1).streaming());
    }

    @Test
    void pinnedEvictedMessagesSurviveIncludingGeneratedAssistantIds() {
        String generatedId = MessageIdGenerator.generate("s1", "pinned generated reply");
        Set<String> pinned = Set.of("u1", generatedId);
        Set<String> seen = new HashSet<>();
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 2, false, false, pinned::contains, seen::add);

        buffer.offer(user("u1", "pinned prompt"));
        buffer.offer(assistant(null, "pinned "));
        buffer.offer(assistant(null, "generated reply"));
        buffer.offer(user("u2", "middle prompt"));
        buffer.offer(assistant("a2", "middle reply"));
        buffer.offer(user("u3", "latest prompt"));
        buffer.offer(assistant("a3", "latest reply"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(4, kept.size(), "2 pinned overflow entries + 2 window entries must stay");
        assertEquals("pinned prompt", kept.get(0).text());
        assertEquals("pinned generated reply", kept.get(1).text());
        assertEquals("latest prompt", kept.get(2).text());
        assertEquals("latest reply", kept.get(3).text());
        assertTrue(seen.contains("u1"));
        assertTrue(seen.contains(generatedId), "evicted generated assistant id must be recorded as seen");
    }

    @Test
    void compactionUpdatesReplaceInPlaceAndDoNotConsumeCap() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 2, false, false, id -> false, id -> { });

        buffer.offer(user("u1", "q1"));
        buffer.offer(compaction("compaction:c1", "Compacting context", "draft summary", "in_progress"));
        buffer.offer(compaction("compaction:c1", "Context compacted", "Retained: plan.", "completed"));
        buffer.offer(assistant("a1", "r1"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(3, kept.size());
        assertEquals(MessageType.compaction_update, kept.get(1).messageType());
        assertEquals("Context compacted", kept.get(1).toolTitle());
        assertEquals("Retained: plan.", kept.get(1).text());
        assertFalse(kept.get(1).streaming());
    }

    @Test
    void interleavedAssistantChunksMergeIntoOwnerAndDropDotPlaceholders() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 5, false, false, id -> false, id -> { });

        buffer.offer(user("u1", "check file"));
        buffer.offer(assistant("a1", "Checking"));
        buffer.offer(tool("t1", "Read foo.java", "contents"));
        buffer.offer(assistant("a1", " done."));
        buffer.offer(assistant("a2", "."));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(3, kept.size(), "interleaved continuation merges and standalone dot is dropped");
        assertEquals("check file", kept.get(0).text());
        assertEquals("Checking done.", kept.get(1).text());
        assertEquals("contents", kept.get(2).text());
    }

    @Test
    void separateBubblesPerReplayChunkKeepsAgentChunksApart() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 5, false, true, id -> false, id -> { });

        buffer.offer(assistant("a1", "part one"));
        buffer.offer(assistant("a1", "part two"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(2, kept.size());
        assertEquals("part one", kept.get(0).text());
        assertEquals("part two", kept.get(1).text());
    }

    @Test
    void ignoresMessageIdForStreamingMergesChangingIds() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 5, true, false, id -> false, id -> { });

        buffer.offer(assistant("pi-1", "Hello "));
        buffer.offer(assistant("pi-2", "world"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(1, kept.size());
        assertEquals("Hello world", kept.get(0).text());
    }

    @Test
    void countsTokensIncrementallyAcrossSplitWordsAndEvictedTurns() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 1, false, false, id -> false, id -> { });

        buffer.offer(user("u1", "one two"));
        buffer.offer(assistant("a1", "Hel"));
        buffer.offer(assistant("a1", "lo world"));
        assertEquals(4, buffer.totalTokens(), "split word 'Hello' must count once");

        buffer.offer(user("u2", "three four five"));
        assertEquals(7, buffer.totalTokens(), "total token counter keeps climbing even after eviction");
        assertEquals(1, buffer.drain().messages().size());
    }

    @Test
    void unboundedCapKeepsAllCoalescedMessagesAndDropsBlanksAndNoiseOnlyUsers() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 0, false, false, id -> false, id -> { });

        buffer.offer(user("u0", "<metadata><file_path>a</file_path></metadata>"));
        buffer.offer(assistant(null, "\n\n"));
        buffer.offer(user("u1", "real prompt"));
        buffer.offer(thought("   "));
        buffer.offer(assistant("a1", "real answer"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(2, kept.size(), "noise-only user and blank assistant/thought must be dropped");
        assertEquals("real prompt", kept.get(0).text());
        assertEquals("real answer", kept.get(1).text());
    }

    @Test
    void retainsAllActivityRowsWhenTotalExceedsMaxMessagesWithinFiveXCeiling() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 4, false, false, id -> false, id -> { });

        buffer.offer(user("u1", "q1"));
        for (int i = 0; i < 4; i++) {
            buffer.offer(tool("t1-" + i, "Read file" + i, "out" + i));
        }
        buffer.offer(assistant("a1", "r1"));
        buffer.offer(user("u2", "q2"));
        buffer.offer(thought("reasoning step"));
        for (int i = 0; i < 4; i++) {
            buffer.offer(tool("t2-" + i, "Edit file" + i, "edit" + i));
        }
        buffer.offer(assistant("a2", "r2"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(13, kept.size(),
                "4 conversation messages + 9 tool/thought rows (13 > 4, <= 20) must all be rendered");
    }

    @Test
    void enforcesFiveTimesMaxMessagesHardCeilingOnToolHeavyTurns() {
        int maxMessages = 4;
        int hardCeiling = maxMessages * SessionLoadBuffer.MAX_ENTRIES_MULTIPLIER;
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", maxMessages, false, false, id -> false, id -> { });

        buffer.offer(user("u1", "massive turn"));
        for (int i = 1; i <= 30; i++) {
            buffer.offer(tool("t" + i, "Tool " + i, "output " + i));
        }
        buffer.offer(assistant("a1", "final summary"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(hardCeiling, kept.size(),
                "total queued entries must never exceed 5 * maxMessages");
        assertEquals("final summary", kept.get(kept.size() - 1).text(),
                "newest entries must survive ceiling eviction");
    }

    private static ProcessedMessage user(String id, String text) {
        return new ProcessedMessage.Builder()
                .messageType(MessageType.user_message_chunk)
                .text(text)
                .rawText(text)
                .messageId(id)
                .streaming(true)
                .build();
    }

    private static ProcessedMessage assistant(String id, String text) {
        return new ProcessedMessage.Builder()
                .messageType(MessageType.agent_message_chunk)
                .text(text)
                .rawText(text)
                .messageId(id)
                .streaming(true)
                .build();
    }

    private static ProcessedMessage thought(String text) {
        return new ProcessedMessage.Builder()
                .messageType(MessageType.agent_thought_chunk)
                .text(text)
                .rawText(text)
                .toolTitle("Thinking")
                .streaming(true)
                .build();
    }

    private static ProcessedMessage tool(String id, String title, String text) {
        return new ProcessedMessage.Builder()
                .messageType(MessageType.tool_call_update)
                .text(text)
                .rawText(text)
                .messageId(id)
                .toolTitle(title)
                .status("completed")
                .streaming(true)
                .build();
    }

    @Test
    void dropsReloadedUserBubblesContainingOnlyWrappedPreamble() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 10, false, false, id -> false, id -> { });

        buffer.offer(user("u-preamble", "  \n" + PreambleBlockPattern.wrap("critical rules\nuser preamble") + "\n  "));
        buffer.offer(assistant("a0", "Understood."));
        buffer.offer(user("u-mixed", PreambleBlockPattern.wrap("rules") + "\nreal question"));
        buffer.offer(assistant("a1", "answer"));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(3, kept.size(), "preamble-only user bubble must be dropped on reload");
        assertEquals("Understood.", kept.get(0).text());
        assertEquals("u-mixed", kept.get(1).messageId());
        assertEquals("\nreal question", kept.get(1).text());
        assertEquals("answer", kept.get(2).text());
    }

    @Test
    void dropsStreamedUserChunksAfterCoalescingWrappedPreamble() {
        SessionLoadBuffer buffer = new SessionLoadBuffer("s1", 10, false, false, id -> false, id -> { });

        buffer.offer(user("u-stream", PreambleBlockPattern.BEGIN_MARKER + "\ncritical rules"));
        buffer.offer(user("u-stream", "\nuser preamble\n"));
        buffer.offer(user("u-stream", PreambleBlockPattern.END_MARKER + "   "));
        buffer.offer(assistant("a1", "Ready."));

        List<ProcessedMessage> kept = buffer.drain().messages();
        assertEquals(1, kept.size(), "streamed preamble chunks must coalesce before stripping and dropping");
        assertEquals("Ready.", kept.get(0).text());
    }

    private static ProcessedMessage compaction(String id, String title, String text, String status) {
        return new ProcessedMessage.Builder()
                .messageType(MessageType.compaction_update)
                .text(text)
                .rawText(text)
                .messageId(id)
                .toolTitle(title)
                .status(status)
                .streaming(true)
                .build();
    }
}
