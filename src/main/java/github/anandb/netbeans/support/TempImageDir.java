package github.anandb.netbeans.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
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
    private static final AtomicReference<Context> CONTEXT = new AtomicReference<>(DEFAULT_CONTEXT);

    private TempImageDir() {
    }

    /** Updates the active harness and session segments atomically. */
    public static void setContext(String harnessId, String sessionId) {
        CONTEXT.set(new Context(
                sanitizeSegment(harnessId, DEFAULT_HARNESS, true),
                sanitizeSegment(sessionId, DEFAULT_SESSION, false)));
    }

    /** Updates the active harness segment atomically while preserving the current session segment. */
    public static void setHarness(String harnessId) {
        String sanitized = sanitizeSegment(harnessId, DEFAULT_HARNESS, true);
        CONTEXT.updateAndGet(cur -> new Context(sanitized, cur.session()));
    }

    /** Updates the active session segment atomically while preserving the current harness segment. */
    public static void setSession(String sessionId) {
        String sanitized = sanitizeSegment(sessionId, DEFAULT_SESSION, false);
        CONTEXT.updateAndGet(cur -> new Context(cur.harness(), sanitized));
    }

    /** Resets both segments back to their defaults (primarily for tests). */
    public static void resetContext() {
        CONTEXT.set(DEFAULT_CONTEXT);
    }

    /** Returns the user-scoped root {@code <java.io.tmpdir>/beanbot-<user>}. */
    static Path rootPath() {
        String user = sanitizeSegment(System.getProperty("user.name"), "user", true);
        return Path.of(System.getProperty("java.io.tmpdir"), "beanbot-" + user);
    }

    /** Returns {@code <java.io.tmpdir>/beanbot-<user>/<harness>/<session>} for the current context. */
    public static Path path() {
        Context current = CONTEXT.get();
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
        if (!Files.isDirectory(root)) {
            try {
                Files.createDirectories(root, PosixFilePermissions.asFileAttribute(OWNER_ONLY_DIR));
            } catch (UnsupportedOperationException e) {
                Files.createDirectories(root);
            }
        }
        verifyOwner(root);
        try {
            Files.setPosixFilePermissions(root, OWNER_ONLY_DIR);
        } catch (UnsupportedOperationException ignored) {
            // Non-POSIX filesystem.
        }
    }

    private static void verifyOwner(Path root) throws IOException {
        String expectedUser = System.getProperty("user.name");
        if (expectedUser == null || expectedUser.isBlank()) {
            return;
        }
        try {
            UserPrincipal owner = Files.getOwner(root);
            if (owner != null && !matchesUser(owner.getName(), expectedUser)) {
                throw new IOException("Refusing to use temp image directory owned by another user ("
                        + owner.getName() + "): " + root);
            }
        } catch (UnsupportedOperationException ignored) {
            // Filesystem does not expose owner attributes.
        }
    }

    static boolean matchesUser(String ownerName, String expectedUser) {
        if (ownerName == null || ownerName.isBlank()) {
            return true;
        }
        if (ownerName.equals(expectedUser)) {
            return true;
        }
        int sep = ownerName.lastIndexOf('\\');
        return sep >= 0 && ownerName.substring(sep + 1).equalsIgnoreCase(expectedUser);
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
