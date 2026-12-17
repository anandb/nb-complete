package github.anandb.netbeans.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import net.openhft.hashing.LongHashFunction;

/**
 * User-scoped subdirectory under {@code java.io.tmpdir} organized at
 * {@code <tmpdir>/beanbot-<user>/<harness>/<session>} for BeanBot image files (browser-opened
 * inline images, rendered LaTeX equations, pasted clipboard images, and rasterizer scratch files).
 */
public final class TempImageDir {

    static final String DEFAULT_HARNESS = "beanbot";
    static final String DEFAULT_SESSION = "shared";
    static final int MAX_SEGMENT_LENGTH = 64;

    private static final Pattern UNSAFE_SEGMENT_CHARS = Pattern.compile("[^A-Za-z0-9._-]");
    private static final LongHashFunction HASHER = LongHashFunction.xx();
    private static final Set<PosixFilePermission> OWNER_ONLY_DIR = EnumSet.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE);

    private record Context(String harness, String session) { }

    private static final Context DEFAULT_CONTEXT = new Context(DEFAULT_HARNESS, DEFAULT_SESSION);
    private static volatile Context context = DEFAULT_CONTEXT;

    private TempImageDir() {
    }

    /** Updates the active harness and session segments atomically. */
    public static void setContext(String harnessId, String sessionId) {
        context = new Context(
                sanitizeSegment(harnessId, DEFAULT_HARNESS, true),
                sanitizeSegment(sessionId, DEFAULT_SESSION, false));
    }

    /** Updates the active harness segment while preserving the current session segment. */
    public static void setHarness(String harnessId) {
        Context current = context;
        context = new Context(sanitizeSegment(harnessId, DEFAULT_HARNESS, true), current.session());
    }

    /** Updates the active session segment while preserving the current harness segment. */
    public static void setSession(String sessionId) {
        Context current = context;
        context = new Context(current.harness(), sanitizeSegment(sessionId, DEFAULT_SESSION, false));
    }

    /** Resets both segments back to their defaults (primarily for tests). */
    public static void resetContext() {
        context = DEFAULT_CONTEXT;
    }

    /** Returns the user-scoped root {@code <java.io.tmpdir>/beanbot-<user>}. */
    static Path rootPath() {
        String user = sanitizeSegment(System.getProperty("user.name"), "user", true);
        return Path.of(System.getProperty("java.io.tmpdir"), "beanbot-" + user);
    }

    /** Returns {@code <java.io.tmpdir>/beanbot-<user>/<harness>/<session>} for the current context. */
    public static Path path() {
        Context current = context;
        return rootPath().resolve(current.harness()).resolve(current.session());
    }

    /** Returns {@code <java.io.tmpdir>/beanbot-<user>/<harness>/<session>} for an explicit harness and session. */
    public static Path path(String harnessId, String sessionId) {
        return rootPath()
                .resolve(sanitizeSegment(harnessId, DEFAULT_HARNESS, true))
                .resolve(sanitizeSegment(sessionId, DEFAULT_SESSION, false));
    }

    /** Ensures {@link #path()} exists on disk with owner-only root permissions and returns it. */
    public static Path ensureCreated() throws IOException {
        return ensureCreated(path());
    }

    /** Ensures {@link #path(String, String)} exists on disk with owner-only root permissions and returns it. */
    public static Path ensureCreated(String harnessId, String sessionId) throws IOException {
        return ensureCreated(path(harnessId, sessionId));
    }

    /** Ensures {@code dir} exists on disk, rejecting symlinked directories along the BeanBot temp hierarchy. */
    public static Path ensureCreated(Path dir) throws IOException {
        Path root = rootPath();
        createOwnerOnlyDirectory(root);
        Path harnessDir = dir.getParent();
        if (harnessDir != null && !harnessDir.equals(root)) {
            rejectSymlink(harnessDir);
        }
        rejectSymlink(dir);
        Files.createDirectories(dir);
        return dir;
    }

    /** Throws {@link IOException} if {@code target} or its parent directory is a symbolic link. */
    public static Path rejectSymlinkTarget(Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            rejectSymlink(parent);
        }
        rejectSymlink(target);
        return target;
    }

    private static void createOwnerOnlyDirectory(Path root) throws IOException {
        rejectSymlink(root);
        if (Files.isDirectory(root)) {
            return;
        }
        try {
            Files.createDirectories(root, PosixFilePermissions.asFileAttribute(OWNER_ONLY_DIR));
        } catch (UnsupportedOperationException e) {
            Files.createDirectories(root);
        }
        try {
            Files.setPosixFilePermissions(root, OWNER_ONLY_DIR);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystem or directory already owned with compatible mode.
        }
    }

    private static void rejectSymlink(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) {
            throw new IOException("Refusing to use symbolic link in temp image directory: " + path);
        }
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
        if (sanitized.isEmpty()) {
            return fallback;
        }
        if (sanitized.length() > MAX_SEGMENT_LENGTH) {
            String suffix = "-" + Long.toHexString(HASHER.hashChars(raw));
            int prefixLen = Math.max(1, MAX_SEGMENT_LENGTH - suffix.length());
            sanitized = sanitized.substring(0, prefixLen) + suffix;
        }
        return sanitized;
    }
}
