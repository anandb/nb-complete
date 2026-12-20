package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.components.collapsible.CollapsibleToolPane;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.openide.util.RequestProcessor;

import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TimingConstants;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;

/**
 * Bounded LRU cache of GZIP-compressed message snapshots for recently viewed sessions.
 * Retains no Swing components or decoded image rasters in memory. JSON serialization,
 * GZIP compression, and decompression run off the EDT on a dedicated worker thread.
 *
 * <p>Entries expire after a fixed TTL (default 4 minutes) and are scoped to the ACP server
 * generation so a server restart, reconnect, or harness switch never restores stale history.</p>
 */
final class SessionThreadCache {

    private static final Logger LOG = Logger.from(SessionThreadCache.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private static final RequestProcessor WORKER = new RequestProcessor("beanbot-thread-cache", 1);

    /** Maximum number of compressed session snapshots retained simultaneously. */
    static final int MAX_ENTRIES = 10;

    /** Maximum total compressed bytes retained across all cached session snapshots. */
    static final long MAX_TOTAL_BYTES = 16L * 1024 * 1024;

    /** Maximum compressed bytes permitted for any single cached session snapshot. */
    static final int MAX_ENTRY_BYTES = 4 * 1024 * 1024;

    /** Maximum number of uncompressed snapshots allowed in flight awaiting compression. */
    static final int MAX_PENDING_ENTRIES = 2;

    enum EntryKind {
        MESSAGE,
        PERMISSION,
        STARTUP_CARD,
        COMBINED_ACTIVITY
    }

    record CachedEntry(
            EntryKind kind,
            String messageType,
            String text,
            String messageId,
            boolean generatedMessageId,
            String toolTitle,
            String severity,
            boolean permissionAllowed,
            int permissionCount,
            StartupInfoBubble.Snapshot startupCard,
            List<CollapsibleToolPane.ToolSegment> segments,
            boolean expanded) {

        static CachedEntry message(MessageType type, String text, String messageId,
                                   boolean generatedMessageId, String toolTitle, Level severity) {
            return new CachedEntry(
                    EntryKind.MESSAGE,
                    type != null ? type.name() : MessageType.agent_message_chunk.name(),
                    text,
                    messageId,
                    generatedMessageId,
                    toolTitle,
                    severity != null ? severity.getName() : null,
                    false,
                    0,
                    null,
                    null,
                    false);
        }

        static CachedEntry permission(String text, boolean allowed, int count) {
            return new CachedEntry(
                    EntryKind.PERMISSION,
                    null,
                    text,
                    null,
                    false,
                    null,
                    null,
                    allowed,
                    Math.max(1, count),
                    null,
                    null,
                    false);
        }

        static CachedEntry startupCard(StartupInfoBubble.Snapshot snapshot) {
            return new CachedEntry(
                    EntryKind.STARTUP_CARD,
                    null,
                    null,
                    null,
                    false,
                    null,
                    null,
                    false,
                    0,
                    snapshot,
                    null,
                    false);
        }

        static CachedEntry combinedActivity(List<CollapsibleToolPane.ToolSegment> segments) {
            return combinedActivity(segments, false);
        }

        static CachedEntry combinedActivity(List<CollapsibleToolPane.ToolSegment> segments, boolean expanded) {
            return new CachedEntry(
                    EntryKind.COMBINED_ACTIVITY,
                    null,
                    null,
                    null,
                    false,
                    null,
                    null,
                    false,
                    0,
                    null,
                    segments == null ? List.of() : List.copyOf(segments),
                    expanded);
        }
    }

    record ThreadSnapshot(
            List<CachedEntry> entries) {
        ThreadSnapshot {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    record TakenEntry(ThreadSnapshot pendingSnapshot, byte[] compressedPayload) {
    }

    private static final class StoredEntry {
        private final long token;
        private final long cachedAtNanos;
        private final long serverGeneration;
        private ThreadSnapshot pendingSnapshot;
        private long pendingBytes;
        private byte[] compressedPayload;

        StoredEntry(long token, ThreadSnapshot pendingSnapshot, long pendingBytes,
                    long cachedAtNanos, long serverGeneration) {
            this.token = token;
            this.pendingSnapshot = pendingSnapshot;
            this.pendingBytes = pendingBytes;
            this.cachedAtNanos = cachedAtNanos;
            this.serverGeneration = serverGeneration;
        }

        boolean isPending() {
            return pendingSnapshot != null;
        }

        int compressedLength() {
            return compressedPayload == null ? 0 : compressedPayload.length;
        }
    }

    private final Object lock = new Object();
    private final LongSupplier nanoClock;
    private final long ttlNanos;
    private final int maxEntries;
    private final long maxTotalBytes;
    private final int maxEntryBytes;
    private final Executor worker;
    private final LinkedHashMap<String, StoredEntry> entries;
    private long totalBytes;
    private long totalPendingBytes;
    private int pendingCount;
    private long nextToken;

    SessionThreadCache() {
        this(System::nanoTime, TimingConstants.SESSION_PANEL_CACHE_TTL_MS,
                MAX_ENTRIES, MAX_TOTAL_BYTES, MAX_ENTRY_BYTES, WORKER);
    }

    SessionThreadCache(LongSupplier nanoClock, long ttlMs, int maxEntries) {
        this(nanoClock, ttlMs, maxEntries, MAX_TOTAL_BYTES, MAX_ENTRY_BYTES, WORKER);
    }

    SessionThreadCache(LongSupplier nanoClock, long ttlMs, int maxEntries,
                       long maxTotalBytes, int maxEntryBytes) {
        this(nanoClock, ttlMs, maxEntries, maxTotalBytes, maxEntryBytes, WORKER);
    }

    SessionThreadCache(LongSupplier nanoClock, long ttlMs, int maxEntries,
                       long maxTotalBytes, int maxEntryBytes, Executor worker) {
        this.nanoClock = nanoClock;
        this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, ttlMs));
        this.maxEntries = Math.max(1, maxEntries);
        this.maxTotalBytes = Math.max(1L, maxTotalBytes);
        this.maxEntryBytes = Math.max(1, maxEntryBytes);
        this.worker = worker == null ? WORKER : worker;
        this.entries = new LinkedHashMap<>(16, 0.75f, true);
    }

    /** Queues a session snapshot for off-EDT JSON serialization and GZIP compression. */
    boolean put(String sessionId, ThreadSnapshot snapshot, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()
                || snapshot == null || snapshot.entries().isEmpty()) {
            return false;
        }
        long estimatedPendingBytes = estimateSnapshotBytes(snapshot);
        final long token;
        synchronized (lock) {
            evictExpiredLocked();
            StoredEntry previous = entries.remove(sessionId);
            if (previous != null) {
                subtractEntryLocked(previous);
            }
            if (estimatedPendingBytes > maxPendingBudget()) {
                LOG.fine("Skipped caching oversized pending session {0}: ~{1} B exceeds pending budget",
                        sessionId, estimatedPendingBytes);
                return false;
            }
            token = ++nextToken;
            entries.put(sessionId, new StoredEntry(
                    token, snapshot, estimatedPendingBytes, nanoClock.getAsLong(), serverGeneration));
            totalPendingBytes += estimatedPendingBytes;
            pendingCount++;
            evictExcessPendingLocked(token);
            evictExcessLocked();
        }
        worker.execute(() -> compressAndCommit(sessionId, token, snapshot));
        synchronized (lock) {
            StoredEntry current = entries.get(sessionId);
            return current != null && current.token == token;
        }
    }

    private void compressAndCommit(String sessionId, long token, ThreadSnapshot snapshot) {
        byte[] raw;
        byte[] compressed;
        try {
            raw = MAPPER.writeValueAsBytes(snapshot);
            compressed = gzip(raw);
        } catch (IOException e) {
            LOG.warn("Failed to compress cached thread for session {0}: {1}", sessionId, e.getMessage());
            synchronized (lock) {
                StoredEntry current = entries.get(sessionId);
                if (current != null && current.token == token) {
                    entries.remove(sessionId);
                    subtractEntryLocked(current);
                }
            }
            return;
        }
        synchronized (lock) {
            StoredEntry current = entries.get(sessionId);
            if (current == null || current.token != token) {
                return;
            }
            if (current.isPending()) {
                totalPendingBytes = Math.max(0L, totalPendingBytes - current.pendingBytes);
                pendingCount = Math.max(0, pendingCount - 1);
                current.pendingSnapshot = null;
                current.pendingBytes = 0L;
            }
            if (compressed.length > maxEntryBytes || compressed.length > maxTotalBytes) {
                entries.remove(sessionId);
                LOG.fine("Skipped caching oversized session {0}: {1} B gzip exceeds budget",
                        sessionId, compressed.length);
                return;
            }
            current.compressedPayload = compressed;
            totalBytes += compressed.length;
            evictExcessLocked();
            LOG.fine("Cached session {0}: {1} entries ({2} B -> {3} B gzip, total {4} B)",
                    sessionId, snapshot.entries().size(), raw.length, compressed.length, totalBytes);
        }
    }

    /** Returns {@code true} when an unexpired entry exists for {@code sessionId} and {@code serverGeneration}. */
    boolean hasValid(String sessionId, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        synchronized (lock) {
            evictExpiredLocked();
            StoredEntry entry = entries.get(sessionId);
            if (entry == null) {
                return false;
            }
            if (entry.serverGeneration != serverGeneration) {
                evictLocked(sessionId);
                return false;
            }
            return true;
        }
    }

    /**
     * Removes and returns the raw cached payload (either an uncompressed pending snapshot or
     * GZIP-compressed bytes) without performing decompression on the calling thread.
     */
    TakenEntry takeRaw(String sessionId, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        synchronized (lock) {
            evictExpiredLocked();
            StoredEntry entry = entries.remove(sessionId);
            if (entry == null) {
                return null;
            }
            subtractEntryLocked(entry);
            if (entry.serverGeneration != serverGeneration) {
                return null;
            }
            return new TakenEntry(entry.pendingSnapshot, entry.compressedPayload);
        }
    }

    /** Decompresses and deserializes a GZIP snapshot payload off the EDT. */
    CompletableFuture<ThreadSnapshot> decodeAsync(byte[] compressedPayload) {
        if (compressedPayload == null) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.supplyAsync(() -> decode(compressedPayload), worker);
    }

    /** Removes, decompresses, and returns a valid snapshot for {@code sessionId}, or {@code null}. */
    ThreadSnapshot take(String sessionId, long serverGeneration) {
        TakenEntry taken = takeRaw(sessionId, serverGeneration);
        if (taken == null) {
            return null;
        }
        if (taken.pendingSnapshot() != null) {
            return taken.pendingSnapshot();
        }
        return decode(taken.compressedPayload());
    }

    private ThreadSnapshot decode(byte[] compressedPayload) {
        if (compressedPayload == null) {
            return null;
        }
        try {
            byte[] raw = gunzip(compressedPayload);
            return MAPPER.readValue(raw, ThreadSnapshot.class);
        } catch (IOException e) {
            LOG.warn("Failed to decompress cached thread: {0}", e.getMessage());
            return null;
        }
    }

    /** Removes any cached entry for {@code sessionId}. */
    void evict(String sessionId) {
        if (sessionId != null) {
            synchronized (lock) {
                evictLocked(sessionId);
            }
        }
    }

    private void evictLocked(String sessionId) {
        StoredEntry removed = entries.remove(sessionId);
        if (removed != null) {
            subtractEntryLocked(removed);
        }
    }

    /** Removes all entries whose age has reached or exceeded the TTL. */
    int evictExpired() {
        synchronized (lock) {
            return evictExpiredLocked();
        }
    }

    private int evictExpiredLocked() {
        if (entries.isEmpty()) {
            return 0;
        }
        long now = nanoClock.getAsLong();
        int removed = 0;
        Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            StoredEntry entry = it.next().getValue();
            if (now - entry.cachedAtNanos >= ttlNanos) {
                it.remove();
                subtractEntryLocked(entry);
                removed++;
            }
        }
        return removed;
    }

    /** Removes every cached entry. */
    void clear() {
        synchronized (lock) {
            entries.clear();
            totalBytes = 0L;
            totalPendingBytes = 0L;
            pendingCount = 0;
        }
    }

    /** Returns {@code true} when no unexpired entries remain. */
    boolean isEmpty() {
        synchronized (lock) {
            evictExpiredLocked();
            return entries.isEmpty();
        }
    }

    /** Returns the number of unexpired cached entries. */
    int size() {
        synchronized (lock) {
            evictExpiredLocked();
            return entries.size();
        }
    }

    /** Returns the total compressed payload bytes currently retained. */
    long totalCompressedBytes() {
        synchronized (lock) {
            evictExpiredLocked();
            return totalBytes;
        }
    }

    /** Returns the estimated uncompressed bytes currently awaiting off-EDT compression. */
    long totalPendingBytes() {
        synchronized (lock) {
            evictExpiredLocked();
            return totalPendingBytes;
        }
    }

    private long maxPendingBudget() {
        return Math.max(maxTotalBytes, (long) maxEntryBytes * 2L);
    }

    private void evictExcessPendingLocked(long keepToken) {
        long pendingBudget = maxPendingBudget();
        Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator();
        while (it.hasNext() && (pendingCount > MAX_PENDING_ENTRIES || totalPendingBytes > pendingBudget)) {
            StoredEntry candidate = it.next().getValue();
            if (!candidate.isPending() || candidate.token == keepToken) {
                continue;
            }
            it.remove();
            subtractEntryLocked(candidate);
        }
    }

    private void evictExcessLocked() {
        Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator();
        while (it.hasNext() && (entries.size() > maxEntries || totalBytes > maxTotalBytes)) {
            StoredEntry eldest = it.next().getValue();
            it.remove();
            subtractEntryLocked(eldest);
        }
    }

    private void subtractEntryLocked(StoredEntry entry) {
        totalBytes = Math.max(0L, totalBytes - entry.compressedLength());
        if (entry.isPending()) {
            totalPendingBytes = Math.max(0L, totalPendingBytes - entry.pendingBytes);
            pendingCount = Math.max(0, pendingCount - 1);
        }
    }

    private static long estimateSnapshotBytes(ThreadSnapshot snapshot) {
        long bytes = 0L;
        for (CachedEntry entry : snapshot.entries()) {
            bytes += 64L;
            if (entry.text() != null) {
                bytes += entry.text().length();
            }
            if (entry.toolTitle() != null) {
                bytes += entry.toolTitle().length();
            }
            if (entry.messageId() != null) {
                bytes += entry.messageId().length();
            }
            if (entry.startupCard() != null && entry.startupCard().bannerText() != null) {
                bytes += entry.startupCard().bannerText().length();
            }
            if (entry.segments() != null) {
                for (CollapsibleToolPane.ToolSegment seg : entry.segments()) {
                    bytes += 32L;
                    if (seg.title() != null) {
                        bytes += seg.title().length();
                    }
                    if (seg.text() != null) {
                        bytes += seg.text().length();
                    }
                }
            }
        }
        return bytes;
    }

    /** Test seam: inserts a pre-compressed (or intentionally corrupt) payload directly. */
    void putCompressedForTest(String sessionId, byte[] compressedPayload, long serverGeneration) {
        synchronized (lock) {
            StoredEntry previous = entries.remove(sessionId);
            if (previous != null) {
                subtractEntryLocked(previous);
            }
            StoredEntry entry = new StoredEntry(++nextToken, null, 0L, nanoClock.getAsLong(), serverGeneration);
            entry.compressedPayload = compressedPayload;
            entries.put(sessionId, entry);
            totalBytes += entry.compressedLength();
        }
    }

    /** Test seam: compressed payload size in bytes for {@code sessionId}, or -1 if absent or still pending. */
    int compressedBytesForTest(String sessionId) {
        synchronized (lock) {
            StoredEntry entry = entries.get(sessionId);
            return entry == null || entry.compressedPayload == null ? -1 : entry.compressedPayload.length;
        }
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(256, raw.length / 4));
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(raw);
        }
        return baos.toByteArray();
    }

    private static byte[] gunzip(byte[] compressed) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            return gz.readAllBytes();
        }
    }
}
