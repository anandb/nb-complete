package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import java.util.Collection;
import java.util.Locale;
import org.openide.filesystems.FileObject;

/**
 * Query interface for the cached file index built by {@code FileCacheManager}.
 * UI layer reads from this; the manager writes to it.
 *
 * <p>Layer: contract (lowest) — imports only java.util and openide.filesystems.</p>
 */
@HexagonalPort
public interface FileCacheQuery {

    /** Returns {@code true} if the initial cache build has completed. */
    boolean isReady();

    /**
     * Returns all cached, non-ignored files across all open projects.
     * Each entry is a {@link FileObject} mapped to its source root's project name.
     *
     * @return collection of (FileObject, projectName, relativePath) tuples
     */
    Collection<CachedFile> getAllFiles();

    /**
     * Returns the cached files of one project. Callers that already know the project (for
     * example {@code find_file}, whose scope is the session's directory) use this instead of
     * matching every open project's files and discarding the misses afterwards.
     *
     * @param projectName the project name stored on {@link CachedFile#projectName()}
     */
    default Collection<CachedFile> getFiles(String projectName) {
        return getAllFiles().stream()
                .filter(file -> file.projectName().equals(projectName))
                .toList();
    }

    /**
     * Returns the name of the cached project whose source root contains {@code directory}, or
     * {@code null} when the directory belongs to no open project.
     */
    default String getProjectName(String directory) {
        return null;
    }

    /** Registers a listener that fires once when the cache first becomes ready. */
    void onReady(Runnable action);

    /** Returns the current version of the cache (increments on mutation). */
    default long getCacheVersion() { return 0L; }

    /**
     * Releases listeners held for the cache's lifetime. Called on module shutdown,
     * and by tests so a manager instance does not outlive its test.
     */
    default void dispose() { }

    /** A single entry in the file cache, with lower-case search text cached once per index entry. */
    record CachedFile(FileObject fileObject, String projectName, String relativePath,
                      String lowerFileName, String lowerRelativePath) {
        /** Plain constructor for tests and callers that do not need the cached file name. */
        public CachedFile(FileObject fileObject, String projectName, String relativePath) {
            this(fileObject, projectName, relativePath, null, lower(relativePath));
        }

        /** Builds a cache entry with its lower-case search strings computed once. */
        public static CachedFile indexed(FileObject fileObject, String projectName, String relativePath) {
            return new CachedFile(fileObject, projectName, relativePath,
                    lower(fileObject.getNameExt()), lower(relativePath));
        }

        /** Cached lower-case file name, falling back to lower-casing {@code fileName} when absent. */
        public String lowerFileNameOr(String fileName) {
            return lowerFileName != null ? lowerFileName : lower(fileName);
        }

        private static String lower(String value) {
            return value == null ? "" : value.toLowerCase(Locale.ROOT);
        }
    }
}
