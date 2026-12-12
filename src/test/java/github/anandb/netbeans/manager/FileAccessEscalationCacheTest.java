package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Unit tests for {@link FileAccessEscalationCache} using an injected nano clock. */
class FileAccessEscalationCacheTest {

    private static final long ONE_SEC = TimeUnit.SECONDS.toNanos(1);

    @Test
    void pendingExpiresAfter30Seconds(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(1_000_000L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("a.txt").toString();

        cache.recordPending("s1", file, false);
        assertTrue(cache.hasPending("s1", file, false));

        clock.addAndGet(29 * ONE_SEC);
        assertTrue(cache.hasPending("s1", file, false), "pending must stay alive before 30s");

        clock.addAndGet(ONE_SEC);
        assertFalse(cache.hasPending("s1", file, false), "pending must expire at 30s");
        assertNull(cache.claimPending("s1", file, Boolean.FALSE));
    }

    @Test
    void claimDecouplesDeliberationTimeFromPendingTtl(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("slow.txt").toString();

        cache.recordPending("s1", file, false);
        clock.addAndGet(10 * ONE_SEC);
        FileAccessEscalationCache.PendingClaim claim = cache.claimPending("s1", file, Boolean.FALSE);
        assertNotNull(claim);
        assertFalse(cache.hasPending("s1", file, false), "claim removes pending immediately");

        // User deliberates for 60 seconds (>30s pending window) before approving.
        clock.addAndGet(60 * ONE_SEC);
        cache.recordApproval(claim);

        // Retry arrives 10 seconds after approval (within fresh 30s approval window).
        clock.addAndGet(10 * ONE_SEC);
        assertTrue(cache.consumeApproval("s1", file, false));
        assertFalse(cache.consumeApproval("s1", file, false), "approval is one-shot");
    }

    @Test
    void approvalExpiresAfter30Seconds(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(500L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("exp.txt").toString();

        cache.recordApproval("s1", file, true);
        clock.addAndGet(30 * ONE_SEC);

        assertFalse(cache.consumeApproval("s1", file, true), "approval must expire at 30s");
    }

    @Test
    void writeHintCompatibilityPreventsCrossDirectionEscalation(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("file.txt").toString();

        cache.recordPending("s1", file, false);
        assertNull(cache.claimPending("s1", file, Boolean.TRUE),
                "write hint must not claim a pending read");
        assertTrue(cache.hasPending("s1", file, false));

        // Explicit read approval must never satisfy a write.
        cache.recordApproval("s1", file, false);
        assertFalse(cache.consumeApproval("s1", file, true));
        assertTrue(cache.consumeApproval("s1", file, false));

        // Explicit write approval must never satisfy a read.
        cache.recordApproval("s1", file, true);
        assertFalse(cache.consumeApproval("s1", file, false));
        assertTrue(cache.consumeApproval("s1", file, true));
    }

    @Test
    void nullWriteHintClaimsPendingAndNarrowsScope(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("ambig.txt").toString();

        cache.recordPending("s1", file, false);
        FileAccessEscalationCache.PendingClaim claim = cache.claimPending("s1", file, null);
        assertNotNull(claim);
        assertFalse(claim.write());

        cache.recordApproval(claim);
        assertFalse(cache.consumeApproval("s1", file, true), "narrowed claim must not allow writes");
        assertTrue(cache.consumeApproval("s1", file, false));
    }

    @Test
    void readAndWriteApprovalsForSamePathDoNotOverwriteEachOther(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("both.txt").toString();

        cache.recordApproval("s1", file, true);
        cache.recordApproval("s1", file, false);

        assertEquals(2, cache.approvedSize());
        assertTrue(cache.consumeApproval("s1", file, true), "read approval must not clobber write approval");
        assertTrue(cache.consumeApproval("s1", file, false), "read approval must remain available");
        assertFalse(cache.consumeApproval("s1", file, true), "one-shot grant cannot be reused");
    }

    @Test
    void canonicalPathNormalizationMatchesEquivalentPaths(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        Path canonical = dir.resolve("sub/file.txt");
        Path unnormalized = dir.resolve("sub/../sub/file.txt");

        cache.recordPending("s1", canonical.toString(), false);
        FileAccessEscalationCache.PendingClaim claim = cache.claimPending("s1", unnormalized.toString(), Boolean.FALSE);
        assertNotNull(claim);

        cache.recordApproval(claim);
        assertTrue(cache.consumeApproval("s1", unnormalized.toString(), false));
    }

    @Test
    void sessionsAreIsolated(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("shared.txt").toString();

        cache.recordApproval("s1", file, false);
        assertFalse(cache.consumeApproval("s2", file, false));
        assertTrue(cache.consumeApproval("s1", file, false));
    }

    @Test
    void clearRemovesPendingAndCompatibleApproval(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get);
        String file = dir.resolve("reject.txt").toString();

        cache.recordPending("s1", file, false);
        cache.recordApproval("s1", file, false);
        cache.clear("s1", file, Boolean.FALSE);

        assertFalse(cache.hasPending("s1", file, false));
        assertFalse(cache.consumeApproval("s1", file, false));
    }

    @Test
    void evictsOldestEntriesWhenCapacityIsReached(@TempDir Path dir) {
        AtomicLong clock = new AtomicLong(0L);
        FileAccessEscalationCache cache = new FileAccessEscalationCache(clock::get, 3);

        for (int i = 0; i < 5; i++) {
            String f = dir.resolve("f" + i + ".txt").toString();
            cache.recordPending("s1", f, false);
            cache.recordApproval("s1", f, false);
            clock.addAndGet(ONE_SEC);
        }

        assertEquals(3, cache.pendingSize());
        assertEquals(3, cache.approvedSize());
        assertFalse(cache.hasPending("s1", dir.resolve("f0.txt").toString(), false));
        assertFalse(cache.hasPending("s1", dir.resolve("f1.txt").toString(), false));
        assertTrue(cache.hasPending("s1", dir.resolve("f4.txt").toString(), false));
        assertFalse(cache.consumeApproval("s1", dir.resolve("f0.txt").toString(), false));
        assertTrue(cache.consumeApproval("s1", dir.resolve("f4.txt").toString(), false));
    }
}
