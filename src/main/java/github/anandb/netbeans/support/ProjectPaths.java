package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Utilities;

/**
 * Native OS form of a NetBeans project directory.
 *
 * <p>ACP's {@code cwd} and every directory a session is compared against must be an OS path.
 * {@link FileObject#getPath()} is a virtual path: forward slashes everywhere, and a Windows UNC
 * root comes out as {@code //host/share/...}. Harnesses treat that as a POSIX path (OpenCode 2.x
 * collapses it to {@code /host/share/...}), so the session points at a directory that does not
 * exist. {@link FileUtil#toFile} gives the native file where the directory is local; non-local
 * filesystems keep the virtual path, as before.</p>
 */
public final class ProjectPaths {

    private ProjectPaths() {
    }

    /** Absolute OS path of {@code directory}, or its virtual path when it has no local file. */
    public static String nativePath(FileObject directory) {
        if (directory == null) {
            return null;
        }
        File file = FileUtil.toFile(directory);
        return file != null ? file.getAbsolutePath() : directory.getPath();
    }

    /** Native path of a project's directory. */
    public static String nativePath(Project project) {
        return project != null ? nativePath(project.getProjectDirectory()) : null;
    }

    /**
     * Repairs a path that reached us in NetBeans' virtual UNC form ({@code //host/share/...}) so
     * a caller that forgot {@link #nativePath} cannot send one to the harness. Only the leading
     * {@code //} is rewritten: the harness picks its path flavor from that character, and its
     * Windows normalizer converts the remaining separators. Idempotent and a no-op off Windows.
     */
    public static String nativeForm(String path) {
        return nativeForm(path, File.separatorChar);
    }

    static String nativeForm(String path, char separator) {
        if (path == null || separator != '\\' || !path.startsWith("//")) {
            return path;
        }
        return "\\\\" + path.substring(2);
    }

    /**
     * Relative slash-separated path of {@code file} under {@code root}, or {@code null}
     * when the file is outside it. The comparison uses a separator boundary, so a sibling
     * that only shares the root's string prefix is outside.
     */
    public static String relativeTo(File root, File file) {
        if (root == null || file == null) {
            return null;
        }
        String rootPath = root.getAbsolutePath();
        String prefix = rootPath.endsWith(File.separator) ? rootPath : rootPath + File.separator;
        String filePath = file.getAbsolutePath();
        if (!filePath.startsWith(prefix)) {
            return null;
        }
        return filePath.substring(prefix.length()).replace(File.separatorChar, '/');
    }

    /** Canonical path of {@code path}, falling back to the normalized absolute path. */
    public static String canonicalPath(String path) {
        if (path == null) {
            return null;
        }
        File file = new File(path);
        try {
            return file.getCanonicalPath();
        } catch (IOException ex) {
            return file.getAbsoluteFile().toPath().normalize().toString();
        }
    }

    /**
     * Normalizes {@code directories} for directory equality checks (canonical/native-form
     * paths, case-insensitive on Windows, plus WSL {@code /mnt/<drive>/...} forms when WSL
     * mode is enabled on Windows).
     */
    public static Set<String> normalizedDirectorySet(Collection<String> directories) {
        return normalizedDirectorySet(directories, Utilities.isWindows(), PluginSettings.isUseWsl());
    }

    static Set<String> normalizedDirectorySet(Collection<String> directories,
            boolean windows, boolean wsl) {
        Set<String> allowed = new HashSet<>();
        if (directories == null) {
            return allowed;
        }
        boolean wslOnWindows = windows && wsl;
        for (String dir : directories) {
            String normalized = normalizeDirectoryForMatch(dir, windows);
            if (normalized != null) {
                allowed.add(normalized);
            }
            if (wslOnWindows && dir != null && !dir.isBlank()) {
                String wslPath = normalizeDirectoryForMatch(BinaryResolver.toWslPath(dir), true);
                if (wslPath != null) {
                    allowed.add(wslPath);
                }
            }
        }
        return allowed;
    }

    /**
     * Normalizes a single directory path for equality comparisons against
     * {@link #normalizedDirectorySet(Collection)}.
     */
    public static String normalizeDirectoryForMatch(String path) {
        return normalizeDirectoryForMatch(path, Utilities.isWindows());
    }

    static String normalizeDirectoryForMatch(String path, boolean windows) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String trimmed = path.trim();
        if (windows && trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            String posix = trimmed.replace('\\', '/');
            while (posix.length() > 1 && posix.endsWith("/")) {
                posix = posix.substring(0, posix.length() - 1);
            }
            return posix.toLowerCase(Locale.ROOT);
        }
        String nativePath = nativeForm(trimmed, windows ? '\\' : File.separatorChar);
        String canonical = canonicalPath(nativePath);
        if (canonical == null) {
            return null;
        }
        return windows ? canonical.toLowerCase(Locale.ROOT) : canonical;
    }

    /**
     * True when {@code path} is the IDE's temp directory or, on Unix-like systems, {@code /tmp},
     * after resolving symlinks and {@code ..} escapes. Agents write reports and scratch files
     * there, so the file-access policy allows them even though they are outside the project.
     */
    public static boolean isTemporaryPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        try {
            File target = new File(path).getCanonicalFile();
            if (underRoot(target, new File(System.getProperty("java.io.tmpdir", "/tmp")))) {
                return true;
            }
            // /tmp exists only on Unix-like systems; on Windows the same name would
            // resolve to C:\tmp, an ordinary user directory. Utilities.isUnix() covers
            // Linux, macOS and the other POSIX platforms NetBeans recognises.
            return Utilities.isUnix() && underRoot(target, new File("/tmp"));
        } catch (IOException | SecurityException ex) {
            return false;
        }
    }

    private static boolean underRoot(File target, File root) {
        try {
            File canonicalRoot = root.getCanonicalFile();
            return target.equals(canonicalRoot)
                    || target.getPath().startsWith(canonicalRoot.getPath() + File.separator);
        } catch (IOException | SecurityException ex) {
            return false;
        }
    }
}
