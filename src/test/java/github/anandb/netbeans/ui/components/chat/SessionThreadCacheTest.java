package github.anandb.netbeans.ui.components.chat;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.support.TimingConstants;
import github.anandb.netbeans.ui.components.welcome.McpCardView;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;

class SessionThreadCacheTest {

    @Test
    void putAndTakeCompressesAndRestoresSnapshotWithinTtl() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        SessionThreadCache cache = new SessionThreadCache(
                clock::get, TimingConstants.SESSION_PANEL_CACHE_TTL_MS, 5,
                SessionThreadCache.MAX_TOTAL_BYTES, SessionThreadCache.MAX_ENTRY_BYTES, Runnable::run);
        String repeatedBody = "Assistant markdown explanation with repeated code patterns.\n".repeat(40);
        SessionThreadCache.ThreadSnapshot snapshot = new SessionThreadCache.ThreadSnapshot(
                List.of(
                        SessionThreadCache.CachedEntry.startupCard(new StartupInfoBubble.Snapshot(
                                StartupInfoBubble.Phase.READY, "pi v1.0",
                                McpCardView.note("MCP ready"),
                                new StartupInfoBubble.Selection("Build", "gpt-5", "high"), true)),
                        SessionThreadCache.CachedEntry.message(
                                MessageType.user_message_chunk, "Explain this", "u-1", false, null, null),
                        SessionThreadCache.CachedEntry.message(
                                MessageType.agent_message_chunk, repeatedBody, "a-1", true, null, null),
                        SessionThreadCache.CachedEntry.message(
                                MessageType.notice, "Rate limited", null, false, null, Level.WARNING),
                        SessionThreadCache.CachedEntry.permission("Allowed once ×2", true, 2)));

        assertTrue(cache.put("s1", snapshot, 7L));
        int compressedBytes = cache.compressedBytesForTest("s1");
        assertTrue(compressedBytes > 0 && compressedBytes < repeatedBody.length() / 4,
                "snapshot must be GZIP-compressed (compressed=" + compressedBytes
                        + ", rawText=" + repeatedBody.length() + ")");

        // Just under 4 minutes is still valid.
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(TimingConstants.SESSION_PANEL_CACHE_TTL_MS - 1L));
        assertTrue(cache.hasValid("s1", 7L));

        SessionThreadCache.ThreadSnapshot restored = cache.take("s1", 7L);
        assertNotNull(restored);
        assertEquals(5, restored.entries().size());
        assertEquals("Explain this", restored.entries().get(1).text());
        assertEquals(repeatedBody, restored.entries().get(2).text());
        assertTrue(restored.entries().get(2).generatedMessageId());
        assertEquals("WARNING", restored.entries().get(3).severity());
        assertEquals(2, restored.entries().get(4).permissionCount());
        assertEquals(StartupInfoBubble.Phase.READY, restored.entries().get(0).startupCard().phase());
        assertFalse(cache.hasValid("s1", 7L));
        assertTrue(cache.isEmpty());
    }

    @Test
    void entryExpiresAtFourMinuteBoundary() {
        AtomicLong clock = new AtomicLong(5_000_000L);
        SessionThreadCache cache = new SessionThreadCache(
                clock::get, TimingConstants.SESSION_PANEL_CACHE_TTL_MS, 5,
                SessionThreadCache.MAX_TOTAL_BYTES, SessionThreadCache.MAX_ENTRY_BYTES, Runnable::run);
        assertTrue(cache.put("s1", singleMessageSnapshot("hello"), 1L));

        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(TimingConstants.SESSION_PANEL_CACHE_TTL_MS));
        assertFalse(cache.hasValid("s1", 1L));
        assertNull(cache.take("s1", 1L));
        assertEquals(0, cache.size());
    }

    @Test
    void serverGenerationMismatchInvalidatesEntry() {
        AtomicLong clock = new AtomicLong(10L);
        SessionThreadCache cache = new SessionThreadCache(clock::get, 60_000L, 5);
        assertTrue(cache.put("s1", singleMessageSnapshot("hello"), 1L));

        assertFalse(cache.hasValid("s1", 2L));
        assertNull(cache.take("s1", 1L));
        assertTrue(cache.isEmpty());
    }

    @Test
    void lruEvictionDropsLeastRecentlyAccessedSession() {
        AtomicLong clock = new AtomicLong(10L);
        SessionThreadCache cache = new SessionThreadCache(clock::get, 60_000L, 2);

        cache.put("s1", singleMessageSnapshot("1"), 1L);
        cache.put("s2", singleMessageSnapshot("2"), 1L);
        // Touch s1 so s2 becomes least recently used.
        assertTrue(cache.hasValid("s1", 1L));
        cache.put("s3", singleMessageSnapshot("3"), 1L);

        assertTrue(cache.hasValid("s1", 1L));
        assertFalse(cache.hasValid("s2", 1L));
        assertTrue(cache.hasValid("s3", 1L));
    }

    @Test
    void ignoresBlankSessionOrEmptySnapshotAndSupportsEvictAndClear() {
        AtomicLong clock = new AtomicLong(10L);
        SessionThreadCache cache = new SessionThreadCache(clock::get, 60_000L, 5);

        assertFalse(cache.put(null, singleMessageSnapshot("x"), 1L));
        assertFalse(cache.put("  ", singleMessageSnapshot("x"), 1L));
        assertFalse(cache.put("s1", new SessionThreadCache.ThreadSnapshot(List.of()), 1L));
        assertTrue(cache.isEmpty());

        cache.put("s1", singleMessageSnapshot("1"), 1L);
        cache.put("s2", singleMessageSnapshot("2"), 1L);
        cache.evict("s1");
        assertFalse(cache.hasValid("s1", 1L));
        assertTrue(cache.hasValid("s2", 1L));

        cache.clear();
        assertTrue(cache.isEmpty());
        assertEquals(0L, cache.totalCompressedBytes());
    }

    @Test
    void evictsLruEntriesWhenTotalCompressedByteBudgetExceeded() {
        AtomicLong clock = new AtomicLong(10L);
        String body1 = distinctPayload(1, 200);
        String body2 = distinctPayload(2, 200);
        String body3 = distinctPayload(3, 200);

        SessionThreadCache probe = new SessionThreadCache(clock::get, 60_000L, 10,
                SessionThreadCache.MAX_TOTAL_BYTES, SessionThreadCache.MAX_ENTRY_BYTES, Runnable::run);
        probe.put("p1", singleMessageSnapshot(body1), 1L);
        int oneSize = probe.compressedBytesForTest("p1");
        long budget = (oneSize * 2L) + (oneSize / 2L);

        SessionThreadCache cache = new SessionThreadCache(clock::get, 60_000L, 10, budget, oneSize * 2, Runnable::run);
        assertTrue(cache.put("s1", singleMessageSnapshot(body1), 1L));
        assertTrue(cache.put("s2", singleMessageSnapshot(body2), 1L));
        assertTrue(cache.hasValid("s1", 1L));
        assertTrue(cache.put("s3", singleMessageSnapshot(body3), 1L));

        assertTrue(cache.totalCompressedBytes() <= budget,
                "total compressed bytes must stay within budget");
        assertTrue(cache.hasValid("s1", 1L), "recently accessed s1 must remain");
        assertFalse(cache.hasValid("s2", 1L), "least-recently-used s2 must be evicted to fit budget");
        assertTrue(cache.hasValid("s3", 1L), "newly inserted s3 must remain");
    }

    @Test
    void skipsOversizedSnapshotAndEvictsStaleEntryForSameSession() {
        AtomicLong clock = new AtomicLong(10L);
        SessionThreadCache cache = new SessionThreadCache(clock::get, 60_000L, 10, 500L, 200, Runnable::run);

        assertTrue(cache.put("s1", singleMessageSnapshot("small"), 1L));
        assertTrue(cache.hasValid("s1", 1L));

        String large = distinctPayload(99, 600);
        assertFalse(cache.put("s1", singleMessageSnapshot(large), 1L),
                "oversized snapshot exceeding per-entry cap must be skipped");
        assertFalse(cache.hasValid("s1", 1L),
                "stale entry for same session must be evicted when replacement is oversized");
        assertEquals(0L, cache.totalCompressedBytes());
    }

    @Test
    void putCompressesOffCallingThreadAndTakeBeforeCompletionReturnsPendingSnapshot() throws Exception {
        AtomicLong clock = new AtomicLong(10L);
        Queue<Runnable> queued = new ArrayDeque<>();
        SessionThreadCache cache = new SessionThreadCache(
                clock::get, 60_000L, 5,
                SessionThreadCache.MAX_TOTAL_BYTES, SessionThreadCache.MAX_ENTRY_BYTES, queued::add);

        SessionThreadCache.ThreadSnapshot snap1 = singleMessageSnapshot("fast switch");
        SessionThreadCache.ThreadSnapshot snap2 = singleMessageSnapshot("compressed later");

        assertTrue(cache.put("s1", snap1, 1L));
        assertTrue(cache.put("s2", snap2, 1L));
        assertEquals(2, queued.size(), "compression must be deferred to worker executor");
        assertEquals(-1, cache.compressedBytesForTest("s1"), "s1 must not be compressed synchronously");

        // Taking s1 before worker runs returns the pending snapshot directly.
        SessionThreadCache.TakenEntry takenPending = cache.takeRaw("s1", 1L);
        assertNotNull(takenPending);
        assertNotNull(takenPending.pendingSnapshot());
        assertNull(takenPending.compressedPayload());
        assertEquals("fast switch", takenPending.pendingSnapshot().entries().get(0).text());

        // Drain worker tasks: s1's stale task is ignored; s2 is compressed and drops pending reference.
        while (!queued.isEmpty()) {
            queued.poll().run();
        }
        assertFalse(cache.hasValid("s1", 1L));
        assertTrue(cache.compressedBytesForTest("s2") > 0);

        SessionThreadCache.TakenEntry takenCompressed = cache.takeRaw("s2", 1L);
        assertNotNull(takenCompressed);
        assertNull(takenCompressed.pendingSnapshot());
        assertNotNull(takenCompressed.compressedPayload());

        CompletableFuture<SessionThreadCache.ThreadSnapshot> decodeFuture =
                cache.decodeAsync(takenCompressed.compressedPayload());
        assertFalse(decodeFuture.isDone(), "decode must run on the worker executor");
        while (!queued.isEmpty()) {
            queued.poll().run();
        }
        SessionThreadCache.ThreadSnapshot decoded = decodeFuture.get(2, TimeUnit.SECONDS);
        assertNotNull(decoded);
        assertEquals("compressed later", decoded.entries().get(0).text());
    }

    @Test
    void boundsPendingUncompressedSnapshotsAtInsertTime() {
        AtomicLong clock = new AtomicLong(10L);
        Queue<Runnable> queued = new ArrayDeque<>();
        SessionThreadCache cache = new SessionThreadCache(
                clock::get, 60_000L, 10, 500L, 200, queued::add);

        // Single oversized pending snapshot is rejected before queueing compression.
        assertFalse(cache.put("huge", singleMessageSnapshot("x".repeat(2000)), 1L));
        assertTrue(queued.isEmpty());
        assertEquals(0L, cache.totalPendingBytes());

        // Rapid burst beyond MAX_PENDING_ENTRIES evicts oldest pending entry immediately.
        assertTrue(cache.put("s1", singleMessageSnapshot("a".repeat(100)), 1L));
        assertTrue(cache.put("s2", singleMessageSnapshot("b".repeat(100)), 1L));
        assertTrue(cache.put("s3", singleMessageSnapshot("c".repeat(100)), 1L));
        assertFalse(cache.hasValid("s1", 1L), "oldest pending entry must be evicted when pending cap exceeded");
        assertTrue(cache.hasValid("s2", 1L));
        assertTrue(cache.hasValid("s3", 1L));
        assertTrue(cache.totalPendingBytes() <= 500L);

        while (!queued.isEmpty()) {
            queued.poll().run();
        }
        assertEquals(0L, cache.totalPendingBytes(), "pending bytes must drop to zero once compression commits");
    }

    private static String distinctPayload(int seed, int tokens) {
        StringBuilder sb = new StringBuilder(tokens * 12);
        long state = seed * 6364136223846793005L + 1442695040888963407L;
        for (int i = 0; i < tokens; i++) {
            state = state * 6364136223846793005L + 1442695040888963407L;
            sb.append(Long.toHexString(state));
        }
        return sb.toString();
    }

    private static SessionThreadCache.ThreadSnapshot singleMessageSnapshot(String text) {
        return new SessionThreadCache.ThreadSnapshot(
                List.of(SessionThreadCache.CachedEntry.message(
                        MessageType.user_message_chunk, text, "id-1", false, null, null)));
    }
}
