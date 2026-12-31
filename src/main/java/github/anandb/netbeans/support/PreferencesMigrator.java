package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Migrates this plugin's preferences from a previous NetBeans user directory
 * into the current one.
 *
 * <p>On the first launch of a new IDE version NetBeans runs its built-in
 * user-directory migration, which copies most user data forward. That copy only
 * includes preference files for modules already installed in the new IDE at
 * migration time. Because this plugin is typically imported into the new IDE
 * <em>after</em> the upgrade, its data file
 * ({@code config/Preferences/io/github/anandb/beanbot.properties}, which also
 * holds the cached session titles, hidden flags, usage, pinned messages, input
 * history and the per-harness model lists) is left behind in the previous user
 * directory.</p>
 *
 * <p>All plugin preferences share this one file because
 * {@code NbPreferences.forModule(...)} is scoped to the module, not to the
 * anchor class — so a new pref key (e.g. {@code modelList.<harnessId>}) rides
 * along with the file copy without any change here.</p>
 *
 * <p>On startup {@link #migrateIfNeeded()} copies that file from the most
 * recently used previous NetBeans user directory (a sibling of the current one)
 * when the current user directory does not already contain plugin data. The
 * {@code beanbot/preamble.md} template file is copied with it (from its legacy
 * {@code beanbot/preamble/preamble.md} location when that is where it lives).</p>
 */
public final class PreferencesMigrator {

    private static final Logger LOG = Logger.from(PreferencesMigrator.class);

    /** Relative path, under {@code config/Preferences}, of this module's preference node. */
    static final String MODULE_PREFS_RELATIVE_PATH = "io/github/anandb/beanbot";

    private PreferencesMigrator() {
    }

    /**
     * Copies this plugin's preferences into the current user directory from the
     * most recent previous NetBeans user directory that has them, but only when
     * the current user directory does not yet contain them. On such a migration
     * the {@code beanbot/preamble.md} template file is copied over too (from the
     * legacy {@code beanbot/preamble/preamble.md} location when present).
     * Templates are copied first and preferences last (atomically) as the commit
     * marker: if either step fails, the preferences file is absent and the next
     * startup retries the whole migration. Safe to call on every startup; it is a
     * no-op unless a migration is actually required.
     */
    public static void migrateIfNeeded() {
        File currentUserDir = new File(System.getProperty("netbeans.user", ""));
        File currentPrefs = preferencesFile(currentUserDir);
        if (currentPrefs.exists()) {
            return; // plugin data already present in this user directory
        }
        File sourceUserDir = findSourceUserDirectory(currentUserDir);
        File source = sourceUserDir == null ? null : preferencesFile(sourceUserDir);
        if (source == null) {
            LOG.fine("No previous NetBeans user directory with plugin data found; skipping migration");
            return;
        }
        File sourceTemplate = sourcePreambleFile(sourceUserDir);
        try {
            if (sourceTemplate != null) {
                copyFileAtomically(sourceTemplate, preambleFile(currentUserDir));
                LOG.info("Migrated preamble template from previous user directory: {0}",
                        sourceTemplate.getPath());
            }
        } catch (IOException ex) {
            LOG.warn("Failed to migrate preamble template from {0}: {1}", sourceTemplate.getPath(), ex);
            return; // preferences not copied yet, so the next startup retries
        }
        try {
            copyFileAtomically(source, currentPrefs);
            LOG.info("Migrated plugin preferences from previous user directory: {0}", source.getPath());
        } catch (IOException ex) {
            LOG.warn("Failed to migrate plugin preferences from {0}: {1}", source.getPath(), ex);
        }
    }

    /** The directory holding the preamble template inside a NetBeans user directory. */
    static File templatesDirectory(File userDir) {
        return new File(userDir, "beanbot");
    }

    /** The preamble template file inside a NetBeans user directory. */
    static File preambleFile(File userDir) {
        return new File(templatesDirectory(userDir), "preamble.md");
    }

    /** The source preamble file to migrate, preferring the current over the legacy location. */
    private static File sourcePreambleFile(File userDir) {
        File current = preambleFile(userDir);
        if (current.isFile()) {
            return current;
        }
        File legacy = new File(new File(templatesDirectory(userDir), "preamble"), "preamble.md");
        return legacy.isFile() ? legacy : null;
    }

    /** The plugin preference file location inside a NetBeans user directory. */
    static File preferencesFile(File userDir) {
        // NetBeans stores module preferences as a .properties file located at
        // config/Preferences/<node-path>/<last-segment>.properties, e.g.
        // config/Preferences/io/github/anandb/beanbot.properties. The relative
        // path above is the node path; the .properties suffix is required or
        // the file is never found and migration silently does nothing.
        return new File(new File(userDir, "config" + File.separator + "Preferences"),
                MODULE_PREFS_RELATIVE_PATH + ".properties");
    }

    /**
     * Locates the plugin preference file in the previous NetBeans user directory
     * (a sibling of the current one), or {@code null} if no such file exists.
     * Selection prefers the highest versioned user directory older than the
     * current one (e.g. for a current {@code 31} it prefers {@code 31-rc2} over
     * {@code 30}), falling back to the most recently modified when versions
     * cannot be compared.
     */
    static File findSourcePreferences(File currentUserDir) {
        File sourceUserDir = findSourceUserDirectory(currentUserDir);
        return sourceUserDir == null ? null : preferencesFile(sourceUserDir);
    }

    /** User directory chosen by {@link #findSourcePreferences(File)}, or {@code null}. */
    static File findSourceUserDirectory(File currentUserDir) {
        File root = userDirRoot(currentUserDir);
        if (root == null || !root.isDirectory()) {
            return null;
        }
        File[] children = root.listFiles(File::isDirectory);
        if (children == null) {
            return null;
        }
        long currentRank = versionRank(currentUserDir.getName());
        File best = null;
        long bestRank = Long.MIN_VALUE;
        long bestModified = Long.MIN_VALUE;
        for (File child : children) {
            if (child.equals(currentUserDir)) {
                continue;
            }
            File candidate = preferencesFile(child);
            if (!candidate.exists()) {
                continue;
            }
            long rank = versionRank(child.getName());
            if (currentRank != Long.MIN_VALUE && rank != Long.MIN_VALUE && rank > currentRank) {
                continue; // a user directory newer than the current IDE
            }
            if (best == null || rank > bestRank
                    || (rank == bestRank && candidate.lastModified() > bestModified)) {
                best = child;
                bestRank = rank;
                bestModified = candidate.lastModified();
            }
        }
        return best;
    }

    /**
     * Returns a comparable rank for a versioned NetBeans user directory name
     * such as {@code 30}, {@code 31-rc2} or {@code 31}, where stable versions
     * outrank their RCs ({@code 31-rc1} &lt; {@code 31-rc2} &lt; {@code 31}).
     * Returns {@link Long#MIN_VALUE} when the name is not version-like.
     */
    static long versionRank(String name) {
        if (name == null || name.isEmpty()) {
            return Long.MIN_VALUE;
        }
        int i = 0;
        while (i < name.length() && Character.isDigit(name.charAt(i))) {
            i++;
        }
        if (i == 0) {
            return Long.MIN_VALUE;
        }
        long major;
        try {
            major = Long.parseLong(name.substring(0, i));
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
        String rest = name.substring(i);
        if (rest.isEmpty()) {
            return major * 1000 + 999; // stable release
        }
        if (rest.startsWith("-rc")) {
            String rc = rest.substring(3);
            try {
                return major * 1000 + 100 + (rc.isEmpty() ? 0 : Long.parseLong(rc));
            } catch (NumberFormatException e) {
                return major * 1000 + 100;
            }
        }
        return Long.MIN_VALUE; // unrecognised suffix — not version-like
    }

    /**
     * The directory holding the versioned NetBeans user directories. Prefers
     * the {@code netbeans.default_userdir_root} property and falls back to the
     * parent of the current user directory.
     */
    static File userDirRoot(File currentUserDir) {
        String root = System.getProperty("netbeans.default_userdir_root");
        if (root != null && !root.isBlank()) {
            return new File(root);
        }
        return currentUserDir == null ? null : currentUserDir.getParentFile();
    }

    /** Copies {@code source} to {@code target} via a temp file and atomic move. */
    private static void copyFileAtomically(File source, File target) throws IOException {
        Files.createDirectories(target.getParentFile().toPath());
        Path temp = Files.createTempFile(target.getParentFile().toPath(), ".beanbot-prefs-", ".tmp");
        try {
            Files.copy(source.toPath(), temp, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(temp, target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // Best-effort cleanup of a failed atomic copy.
            }
        }
    }

}
