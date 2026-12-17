package github.anandb.netbeans.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Shared subdirectory under {@code java.io.tmpdir} organized at the
 * {@code <tmpdir>/<harness>/<session>} level for BeanBot image files (browser-opened inline
 * images, rendered LaTeX equations, pasted clipboard images, and rasterizer scratch files),
 * keeping them out of the top-level temp directory.
 */
public final class TempImageDir {

    static final String DEFAULT_HARNESS = "beanbot";
    static final String DEFAULT_SESSION = "shared";
    private static final Pattern UNSAFE_SEGMENT_CHARS = Pattern.compile("[^A-Za-z0-9._-]");

    private static volatile String currentHarness = DEFAULT_HARNESS;
    private static volatile String currentSession = DEFAULT_SESSION;

    private TempImageDir() {
    }

    /** Updates the active harness and session segments used by {@link #path()} and {@link #ensureCreated()}. */
    public static void setContext(String harnessId, String sessionId) {
        currentHarness = sanitizeSegment(harnessId, DEFAULT_HARNESS, true);
        currentSession = sanitizeSegment(sessionId, DEFAULT_SESSION, false);
    }

    /** Updates the active harness segment while preserving the current session segment. */
    public static void setHarness(String harnessId) {
        currentHarness = sanitizeSegment(harnessId, DEFAULT_HARNESS, true);
    }

    /** Updates the active session segment while preserving the current harness segment. */
    public static void setSession(String sessionId) {
        currentSession = sanitizeSegment(sessionId, DEFAULT_SESSION, false);
    }

    /** Resets both segments back to their defaults (primarily for tests). */
    public static void resetContext() {
        currentHarness = DEFAULT_HARNESS;
        currentSession = DEFAULT_SESSION;
    }

    /** Returns {@code <java.io.tmpdir>/<harness>/<session>} for the current context. */
    public static Path path() {
        return Path.of(System.getProperty("java.io.tmpdir"), currentHarness, currentSession);
    }

    /** Returns {@code <java.io.tmpdir>/<harness>/<session>} for an explicit harness and session. */
    public static Path path(String harnessId, String sessionId) {
        return Path.of(System.getProperty("java.io.tmpdir"),
                sanitizeSegment(harnessId, DEFAULT_HARNESS, true),
                sanitizeSegment(sessionId, DEFAULT_SESSION, false));
    }

    /** Ensures {@link #path()} exists on disk and returns it. */
    public static Path ensureCreated() throws IOException {
        Path dir = path();
        Files.createDirectories(dir);
        return dir;
    }

    /** Ensures {@link #path(String, String)} exists on disk and returns it. */
    public static Path ensureCreated(String harnessId, String sessionId) throws IOException {
        Path dir = path(harnessId, sessionId);
        Files.createDirectories(dir);
        return dir;
    }

    private static String sanitizeSegment(String raw, String fallback, boolean lowercase) {
        if (raw == null) {
            return fallback;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return fallback;
        }
        if (lowercase) {
            trimmed = trimmed.toLowerCase(Locale.ROOT);
        }
        String sanitized = UNSAFE_SEGMENT_CHARS.matcher(trimmed).replaceAll("_");
        while (sanitized.startsWith(".")) {
            sanitized = sanitized.substring(1);
        }
        return sanitized.isEmpty() ? fallback : sanitized;
    }
}
