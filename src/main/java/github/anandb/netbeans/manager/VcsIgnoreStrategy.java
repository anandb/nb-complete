package github.anandb.netbeans.manager;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.logging.Level;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.VcsUtils;

/**
 * Strategy interface for VCS-aware file ignore filtering.
 * Implementations detect a specific VCS (Git, Mercurial, SVN) and
 * provide the list of tracked/ignorable files under a root directory.
 *
 * <p>Manager-internal strategy. Implementations are selected by file-cache orchestration.</p>
 */
public interface VcsIgnoreStrategy {

    /**
     * Extracts non-empty output lines from a bulk VCS file-listing command, returning an
     * empty set and logging a warning if the command was truncated, timed out, or failed.
     */
    static Set<String> parseListedFiles(VcsUtils.CapturedCommand result, String commandLabel,
            File projectRoot, Logger log) {
        if (result.truncated()) {
            log.log(Level.WARNING, "{0} output exceeded the capture limit in {1}",
                    new Object[]{commandLabel, projectRoot});
            return Set.of();
        }
        if (result.timedOut()) {
            log.log(Level.WARNING, "{0} timed out in {1}",
                    new Object[]{commandLabel, projectRoot});
            return Set.of();
        }
        if (result.exitCode() != 0) {
            log.log(Level.WARNING, "{0} failed (exit {1}) in {2}",
                    new Object[]{commandLabel, result.exitCode(), projectRoot});
            return Set.of();
        }
        Set<String> files = new LinkedHashSet<>();
        result.output().lines().filter(line -> !line.isEmpty()).forEach(files::add);
        return files;
    }

    /** Returns {@code true} if this strategy can handle the given project root. */
    boolean isAvailable(File projectRoot);

    /**
     * Returns the set of relative paths (from {@code projectRoot}) of files
     * that are NOT ignored by the VCS. The initial scan uses a bulk command
     * for efficiency; incremental updates go through {@link #isIgnored}.
     *
     * @param projectRoot the project root directory
     * @return unmodifiable set of non-ignored relative paths (slash-separated)
     */
    Set<String> listNonIgnoredFiles(File projectRoot);

    /**
     * Checks whether a single file is ignored by the VCS.
     * Used for incremental updates after the initial bulk scan.
     *
     * @param projectRoot the project root directory
     * @param file        the file to check (absolute path)
     * @return {@code true} if the file should be excluded
     */
    boolean isIgnored(File projectRoot, File file);
}
