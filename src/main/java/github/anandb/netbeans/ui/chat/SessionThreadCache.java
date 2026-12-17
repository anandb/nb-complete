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
import github.anandb.netbeans.model.Message;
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
            List<CachedEntry> entries,
            List<Message> cachedMessages) {
        ThreadSnapshot {
            entries = entries == null ? List.of() : List.copyOf(entries);
            cachedMessages = cachedMessages == null ? null : List.copyOf(cachedMessages);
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
    private final LinkedHashMap<String, StoredEntry> entries;

    SessionThreadCache() {
        this(System::nanoTime, TimingConstants.SESSION_PANEL_CACHE_TTL_MS, MAX_ENTRIES);
    }

    SessionThreadCache(LongSupplier nanoClock, long ttlMs, int maxEntries) {
        this.nanoClock = nanoClock;
        this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, ttlMs));
        this.maxEntries = Math.max(1, maxEntries);
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, StoredEntry> eldest) {
                return size() > SessionThreadCache.this.maxEntries;
            }
        };
    }

    /** Serializes and GZIP-compresses a session's message snapshot. Empty snapshots are ignored. */
    boolean put(String sessionId, ThreadSnapshot snapshot, long serverGeneration) {
        if (sessionId == null || sessionId.isBlank()
                || snapshot == null || snapshot.entries().isEmpty()) {
            return false;
        }
        evictExpired();
        try {
            byte[] raw = MAPPER.writeValueAsBytes(snapshot);
            byte[] compressed = gzip(raw);
            entries.put(sessionId, new StoredEntry(compressed, nanoClock.getAsLong(), serverGeneration));
            LOG.fine("Cached session {0}: {1} entries ({2} B -> {3} B gzip)",
                    sessionId, snapshot.entries().size(), raw.length, compressed.length);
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
            entries.remove(sessionId);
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
        if (entry == null || entry.serverGeneration() != serverGeneration) {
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
            entries.remove(sessionId);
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
                removed++;
            }
        }
        return removed;
    }

    /** Removes every cached entry. */
    void clear() {
        entries.clear();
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
