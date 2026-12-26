package github.anandb.netbeans.manager;

import java.io.File;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Short-lived, thread-safe handshake cache correlating denied out-of-project
 * file accesses with {@code session/request_permission} approvals in Regular
 * mode.
 *
 * <p>Two bounded tables are maintained with a 30-second TTL each, both keyed by
 * {@code (sessionId, canonicalPath, write)} so read and write entries never
 * overwrite each other:
 * <ul>
 *   <li>{@code pending} &mdash; records escalatable denials awaiting a matching
 *       {@code session/request_permission}. Claiming a pending entry at request
 *       arrival decouples the 30-second handshake window from how long the user
 *       deliberates on the dialog.</li>
 *   <li>{@code approved} &mdash; records one-shot retry grants after the user
 *       approves a file permission request. Consumed on the first matching retry
 *       or expired after 30 seconds.</li>
 * </ul></p>
 */
final class FileAccessEscalationCache {

    static final long TTL_NANOS = TimeUnit.SECONDS.toNanos(30);
    static final int MAX_ENTRIES = 256;

    record Key(String sessionId, String canonicalPath, boolean write) {}

    record PendingClaim(String sessionId, String canonicalPath, boolean write) {}

    private final Object lock = new Object();
    private final LongSupplier nanoClock;
    private final int maxEntries;
    private final LinkedHashMap<Key, Long> pending = new LinkedHashMap<>();
    private final LinkedHashMap<Key, Long> approved = new LinkedHashMap<>();

    FileAccessEscalationCache() {
        this(System::nanoTime, MAX_ENTRIES);
    }

    FileAccessEscalationCache(LongSupplier nanoClock) {
        this(nanoClock, MAX_ENTRIES);
    }

    FileAccessEscalationCache(LongSupplier nanoClock, int maxEntries) {
        this.nanoClock = nanoClock != null ? nanoClock : System::nanoTime;
        this.maxEntries = Math.max(1, maxEntries);
    }

    /** The cache key for a session/path/direction tuple, or null when the path cannot be canonicalized. */
    private Key keyFor(String sessionId, String path, boolean write) {
        String canonical = canonicalize(path);
        if (canonical == null) {
            return null;
        }
        return new Key(normalizeSessionId(sessionId), canonical, write);
    }

    /** Records a 30-second pending handshake entry for an escalatable denial. */
    void recordPending(String sessionId, String path, boolean write) {
        Key key = keyFor(sessionId, path, write);
        if (key == null) {
            return;
        }
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            evictExpired(pending, now);
            pending.remove(key);
            enforceCapacity(pending);
            pending.put(key, now + TTL_NANOS);
        }
    }

    /** Returns {@code true} when an unexpired pending entry exists for the tuple. */
    boolean hasPending(String sessionId, String path, boolean write) {
        Key key = keyFor(sessionId, path, write);
        if (key == null) {
            return false;
        }
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            evictExpired(pending, now);
            return pending.containsKey(key);
        }
    }

    /**
     * Claims and removes a matching unexpired pending entry on arrival of
     * {@code session/request_permission}.
     *
     * <p>When {@code writeHint} is non-null, only a pending entry with the same
     * read/write direction matches (write-hint compatibility check). When
     * {@code writeHint} is {@code null}, any matching pending entry for that
     * session and path is claimed, preferring the most recently recorded one if
     * both directions exist.</p>
     */
    PendingClaim claimPending(String sessionId, String path, Boolean writeHint) {
        String canonical = canonicalize(path);
        return canonical != null ? claimPendingCanonical(sessionId, canonical, writeHint) : null;
    }

    /** Zero-I/O overload accepting an already-canonicalized path. */
    PendingClaim claimPendingCanonical(String sessionId, String canonicalPath, Boolean writeHint) {
        if (canonicalPath == null || canonicalPath.isBlank()) {
            return null;
        }
        String normSession = normalizeSessionId(sessionId);
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            evictExpired(pending, now);
            if (writeHint != null) {
                Key key = new Key(normSession, canonicalPath, writeHint);
                return pending.remove(key) != null
                        ? new PendingClaim(normSession, canonicalPath, writeHint) : null;
            }
            Key readKey = new Key(normSession, canonicalPath, false);
            Key writeKey = new Key(normSession, canonicalPath, true);
            Long readExp = pending.get(readKey);
            Long writeExp = pending.get(writeKey);
            if (readExp == null && writeExp == null) {
                return null;
            }
            if (readExp != null && (writeExp == null || (readExp - writeExp) >= 0L)) {
                pending.remove(readKey);
                return new PendingClaim(normSession, canonicalPath, false);
            }
            pending.remove(writeKey);
            return new PendingClaim(normSession, canonicalPath, true);
        }
    }

    /** Zero-I/O batch claim over already-canonicalized paths. */
    List<PendingClaim> claimPendingCanonical(String sessionId, List<String> canonicalPaths, Boolean writeHint) {
        if (canonicalPaths == null || canonicalPaths.isEmpty()) {
            return List.of();
        }
        List<PendingClaim> claims = new ArrayList<>();
        for (String canonical : canonicalPaths) {
            PendingClaim claim = claimPendingCanonical(sessionId, canonical, writeHint);
            if (claim != null) {
                claims.add(claim);
            }
        }
        return claims;
    }

    /** Records a 30-second one-shot approval from a previously claimed pending entry (zero I/O). */
    void recordApproval(PendingClaim claim) {
        if (claim == null) {
            return;
        }
        recordApprovalCanonical(claim.sessionId(), claim.canonicalPath(), claim.write());
    }

    /**
     * Records a 30-second one-shot approval for an explicit read or write
     * direction approved via {@code session/request_permission}.
     */
    void recordApproval(String sessionId, String path, boolean write) {
        String canonical = canonicalize(path);
        if (canonical == null) {
            return;
        }
        recordApprovalCanonical(sessionId, canonical, write);
    }

    /** Zero-I/O overload safe to invoke on the Swing EDT. */
    void recordApprovalCanonical(String sessionId, String canonicalPath, boolean write) {
        if (canonicalPath == null || canonicalPath.isBlank()) {
            return;
        }
        String normSession = normalizeSessionId(sessionId);
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            evictExpired(approved, now);
            Key key = new Key(normSession, canonicalPath, write);
            approved.remove(key);
            enforceCapacity(approved);
            approved.put(key, now + TTL_NANOS);
        }
    }

    /**
     * Consumes and removes an unexpired approval matching {@code sessionId},
     * {@code path}, and {@code write}. Returns {@code false} if no matching
     * approval exists or it has expired.
     */
    boolean consumeApproval(String sessionId, String path, boolean write) {
        Key key = keyFor(sessionId, path, write);
        if (key == null) {
            return false;
        }
        synchronized (lock) {
            long now = nanoClock.getAsLong();
            evictExpired(approved, now);
            return approved.remove(key) != null;
        }
    }

    /**
     * Clears pending and compatible approved entries for {@code sessionId} and
     * {@code path}, used when the user rejects a permission request.
     */
    void clear(String sessionId, String path, Boolean writeHint) {
        String canonical = canonicalize(path);
        if (canonical != null) {
            clearCanonical(sessionId, canonical, writeHint);
        }
    }

    /** Zero-I/O overload safe to invoke on the Swing EDT. */
    void clearCanonical(String sessionId, String canonicalPath, Boolean writeHint) {
        if (canonicalPath == null || canonicalPath.isBlank()) {
            return;
        }
        String normSession = normalizeSessionId(sessionId);
        synchronized (lock) {
            if (writeHint == null) {
                pending.remove(new Key(normSession, canonicalPath, false));
                pending.remove(new Key(normSession, canonicalPath, true));
                approved.remove(new Key(normSession, canonicalPath, false));
                approved.remove(new Key(normSession, canonicalPath, true));
            } else {
                Key key = new Key(normSession, canonicalPath, writeHint);
                pending.remove(key);
                approved.remove(key);
            }
        }
    }

    /** Removes every pending and approved entry (e.g. on server restart or shutdown). */
    void clearAll() {
        synchronized (lock) {
            pending.clear();
            approved.clear();
        }
    }

    int pendingSize() {
        synchronized (lock) {
            evictExpired(pending, nanoClock.getAsLong());
            return pending.size();
        }
    }

    int approvedSize() {
        synchronized (lock) {
            evictExpired(approved, nanoClock.getAsLong());
            return approved.size();
        }
    }

    static String normalizeSessionId(String sessionId) {
        return sessionId == null ? "" : sessionId.trim();
    }

    static String canonicalize(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        File file = new File(path);
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            try {
                return file.getAbsoluteFile().toPath().normalize().toString();
            } catch (InvalidPathException ex) {
                return file.getAbsolutePath();
            }
        }
    }

    private void evictExpired(LinkedHashMap<Key, Long> map, long now) {
        Iterator<Map.Entry<Key, Long>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            if (isExpired(now, it.next().getValue())) {
                it.remove();
            }
        }
    }

    private static boolean isExpired(long now, long expiresAtNanos) {
        return now - expiresAtNanos >= 0L;
    }

    private void enforceCapacity(LinkedHashMap<?, ?> map) {
        while (map.size() >= maxEntries) {
            Iterator<?> it = map.keySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
    }
}
