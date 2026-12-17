package github.anandb.netbeans.ui.chat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TimingConstants;
import github.anandb.netbeans.ui.assistant.StartupInfoBubble;

/**
 * EDT-only bounded LRU cache of GZIP-compressed message snapshots for recently viewed
 * sessions. Retains no Swing components or decoded image rasters in memory.
 *
 * <p>Entries expire after a fixed TTL (default 4 minutes) and are scoped to the ACP server
 * generation so a server restart, reconnect, or harness switch never restores stale history.</p>
 */
final class SessionThreadCache {

    private static final Logger LOG = Logger.from(SessionThreadCache.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    /** Maximum number of compressed session snapshots retained simultaneously. */
    static final int MAX_ENTRIES = 10;

    /** Maximum total compressed bytes retained across all cached session snapshots. */
    static final long MAX_TOTAL_BYTES = 16L * 1024 * 1024;

    /** Maximum compressed bytes permitted for any single cached session snapshot. */
    static final int MAX_ENTRY_BYTES = 4 * 1024 * 1024;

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
            List<CollapsibleToolPane.ToolSegment> segments) {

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
                    null);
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
                    null);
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
                    null);
        }

        static CachedEntry combinedActivity(List<CollapsibleToolPane.ToolSegment> segments) {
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
                    segments == null ? List.of() : List.copyOf(segments));
        }
    }

    record ThreadSnapshot(
            List<CachedEntry> entries) {
        ThreadSnapshot {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    private record StoredEntry(
            byte[] compressedPayload,
            long cachedAtNanos,
            long serverGeneration) {
    }

    private final LongSupplier nanoClock;
    private final long ttlNanos;
    private final int maxEntries;
    private final long maxTotalBytes;
    private final int maxEntryBytes;
    private final LinkedHashMap<String, StoredEntry> entries;
    private long totalBytes;

    SessionThreadCache() {
        this(System::nanoTime, TimingConstants.SESSION_PANEL_CACHE_TTL_MS,
                MAX_ENTRIES, MAX_TOTAL_BYTES, MAX_ENTRY_BYTES);
    }

    SessionThreadCache(LongSupplier nanoClock, long ttlMs, int maxEntries) {
        this(nanoClock, ttlMs, maxEntries, MAX_TOTAL_BYTES, MAX_ENTRY_BYTES);
    }

    SessionThreadCache(LongSupplier nanoClock, long ttlMs, int maxEntries,
                       long maxTotalBytes, int maxEntryBytes) {
        this.nanoClock = nanoClock;
        this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, ttlMs));
        this.maxEntries = Math.max(1, maxEntries);
        this.maxTotalBytes = Math.max(1L, maxTotalBytes);
        this.maxEntryBytes = Math.max(1, maxEntryBytes);
        this.entries = new LinkedHashMap<>(16, 0.75f, true);
    }

    /** Serializes and GZIP-compresses a session's message snapshot. Empty or oversized snapshots are ignored. */
    boolean put(String sessionId, ThreadSnapshot snapshot, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()
                || snapshot == null || snapshot.entries().isEmpty()) {
            return false;
        }
        evictExpired();
        try {
            byte[] raw = MAPPER.writeValueAsBytes(snapshot);
            byte[] compressed = gzip(raw);
            if (compressed.length > maxEntryBytes || compressed.length > maxTotalBytes) {
                evict(sessionId);
                LOG.fine("Skipped caching oversized session {0}: {1} B gzip exceeds budget",
                        sessionId, compressed.length);
                return false;
            }
            StoredEntry previous = entries.remove(sessionId);
            if (previous != null) {
                totalBytes = Math.max(0L, totalBytes - previous.compressedPayload().length);
            }
            entries.put(sessionId, new StoredEntry(compressed, nanoClock.getAsLong(), serverGeneration));
            totalBytes += compressed.length;
            evictExcess();
            LOG.fine("Cached session {0}: {1} entries ({2} B -> {3} B gzip, total {4} B)",
                    sessionId, snapshot.entries().size(), raw.length, compressed.length, totalBytes);
            return true;
        } catch (IOException e) {
            LOG.warn("Failed to compress cached thread for session {0}: {1}", sessionId, e.getMessage());
            return false;
        }
    }

    /** Returns {@code true} when an unexpired entry exists for {@code sessionId} and {@code serverGeneration}. */
    boolean hasValid(String sessionId, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        evictExpired();
        StoredEntry entry = entries.get(sessionId);
        if (entry == null) {
            return false;
        }
        if (entry.serverGeneration() != serverGeneration) {
            evict(sessionId);
            return false;
        }
        return true;
    }

    /** Removes, decompresses, and returns a valid snapshot for {@code sessionId}, or {@code null}. */
    ThreadSnapshot take(String sessionId, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        evictExpired();
        StoredEntry entry = entries.remove(sessionId);
        if (entry == null) {
            return null;
        }
        totalBytes = Math.max(0L, totalBytes - entry.compressedPayload().length);
        if (entry.serverGeneration() != serverGeneration) {
            return null;
        }
        try {
            byte[] raw = gunzip(entry.compressedPayload());
            return MAPPER.readValue(raw, ThreadSnapshot.class);
        } catch (IOException e) {
            LOG.warn("Failed to decompress cached thread for session {0}: {1}", sessionId, e.getMessage());
            return null;
        }
    }

    /** Removes any cached entry for {@code sessionId}. */
    void evict(String sessionId) {
        if (sessionId != null) {
            StoredEntry removed = entries.remove(sessionId);
            if (removed != null) {
                totalBytes = Math.max(0L, totalBytes - removed.compressedPayload().length);
            }
        }
    }

    /** Removes all entries whose age has reached or exceeded the TTL. */
    int evictExpired() {
        if (entries.isEmpty()) {
            return 0;
        }
        long now = nanoClock.getAsLong();
        int removed = 0;
        Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            StoredEntry entry = it.next().getValue();
            if (now - entry.cachedAtNanos() >= ttlNanos) {
                it.remove();
                totalBytes = Math.max(0L, totalBytes - entry.compressedPayload().length);
                removed++;
            }
        }
        return removed;
    }

    /** Removes every cached entry. */
    void clear() {
        entries.clear();
        totalBytes = 0L;
    }

    /** Returns {@code true} when no unexpired entries remain. */
    boolean isEmpty() {
        evictExpired();
        return entries.isEmpty();
    }

    /** Returns the number of unexpired cached entries. */
    int size() {
        evictExpired();
        return entries.size();
    }

    /** Returns the total compressed payload bytes currently retained. */
    long totalCompressedBytes() {
        evictExpired();
        return totalBytes;
    }

    private void evictExcess() {
        Iterator<Map.Entry<String, StoredEntry>> it = entries.entrySet().iterator();
        while (it.hasNext() && (entries.size() > maxEntries || totalBytes > maxTotalBytes)) {
            StoredEntry eldest = it.next().getValue();
            it.remove();
            totalBytes = Math.max(0L, totalBytes - eldest.compressedPayload().length);
        }
    }

    /** Test seam: compressed payload size in bytes for {@code sessionId}, or -1 if absent. */
    int compressedBytesForTest(String sessionId) {
        StoredEntry entry = entries.get(sessionId);
        return entry == null ? -1 : entry.compressedPayload().length;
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
