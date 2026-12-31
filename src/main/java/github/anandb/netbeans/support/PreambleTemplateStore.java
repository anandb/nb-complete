package github.anandb.netbeans.support;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Supplier;
import java.util.logging.Level;

import javax.swing.SwingUtilities;

import org.openide.modules.Places;

/**
 * Global storage for the single-file Markdown preamble template under the
 * NetBeans user directory at {@code beanbot/preamble.md}. The bundled
 * template is copied there on install; rendering references the userdir copy,
 * never the classpath. A file is a file rather than a preference value so it
 * has no 8,192-character cap.
 */
public final class PreambleTemplateStore {

    private static final Logger LOG = Logger.from(PreambleTemplateStore.class);
    private static final String MAIN_FILE = "preamble.md";

    /** Serializes every template file read/write so refresh, load, and save cannot interleave. */
    private static final Object TEMPLATE_LOCK = new Object();

    private static volatile CachedTemplate cached;

    /** The one evaluated prompt for this IDE run; file edits apply only after a restart. */
    private static volatile String evaluatedCache;

    private record CachedTemplate(Path templateDirectory, String text) { }

    private PreambleTemplateStore() {
    }

    /** NetBeans user directory, falling back to {@code netbeans.user} then a temp cache folder. */
    public static Path userDirectory() {
        File userDir = Places.getUserDirectory();
        if (userDir != null) {
            return userDir.toPath();
        }
        String netbeansUser = System.getProperty("netbeans.user");
        if (netbeansUser != null && !netbeansUser.isBlank()) {
            return Path.of(netbeansUser);
        }
        return Path.of(System.getProperty("java.io.tmpdir", "."), "nbcache");
    }

    /** Directory holding the global template: {@code <userdir>/beanbot}. */
    public static Path templateDirectory() {
        return templateDirectory(userDirectory());
    }

    public static Path templateDirectory(Path userDirectory) {
        return userDirectory.resolve("beanbot");
    }

    /** Main template file in the userdir template folder. */
    public static Path templateFile() {
        return templateFile(templateDirectory());
    }

    public static Path templateFile(Path templateDirectory) {
        return templateDirectory.resolve(MAIN_FILE);
    }

    /** Bundled default Markdown template (seed/reset source only; rendering uses the userdir copy). */
    public static String defaultTemplate() {
        return PluginSettings.getDefaultPreamble();
    }

    /** Copies the bundled template into the userdir folder when missing; user edits are preserved. */
    public static void installBundledTemplates() {
        installBundledTemplatesIn(templateDirectory());
    }

    public static void installBundledTemplatesIn(Path templateDirectory) {
        copyBundledTemplate(templateDirectory, false, !hasLegacyPendingMigration(templateDirectory));
    }

    /**
     * Copies the bundled template over the userdir copy. A modified user file is
     * first moved aside to {@code preamble.md.orig} (numbered {@code .orig1},
     * {@code .orig2}, … when that name is taken); an identical file is left alone.
     */
    /** @return backup path of a modified prior copy, or {@code null} when none was made */
    public static Path refreshBundledTemplates() {
        return refreshBundledTemplatesIn(templateDirectory(), false);
    }

    public static Path refreshBundledTemplatesIn(Path templateDirectory) {
        return refreshBundledTemplatesIn(templateDirectory, false);
    }

    /** Reset action: refresh the bundled template, including when a legacy migration is pending. */
    public static Path resetBundledTemplates() {
        return refreshBundledTemplatesIn(templateDirectory(), true);
    }

    public static Path resetBundledTemplatesIn(Path templateDirectory) {
        return refreshBundledTemplatesIn(templateDirectory, true);
    }

    private static Path refreshBundledTemplatesIn(Path templateDirectory, boolean forceMain) {
        return copyBundledTemplate(templateDirectory, true,
                forceMain || !hasLegacyPendingMigration(templateDirectory));
    }

    /** A legacy preference is only pending while no main script exists yet in this folder. */
    private static boolean hasLegacyPendingMigration(Path templateDirectory) {
        return PluginSettings.getLegacyPreamblePreference() != null
                && !Files.exists(templateFile(templateDirectory));
    }

    /** Cached main template for the userdir folder, or the bundled default before any load. Never does I/O. */
    public static String cachedTemplate() {
        CachedTemplate current = cached;
        return current != null && current.templateDirectory().equals(templateDirectory())
                ? current.text() : defaultTemplate();
    }

    /** Whether the cached userdir template differs from the bundled template in the jar. */
    public static boolean isCachedTemplateCustomized() {
        CachedTemplate current = cached;
        return current != null && current.templateDirectory().equals(templateDirectory())
                && !sameTemplate(current.text().getBytes(StandardCharsets.UTF_8), defaultTemplate());
    }

    /**
     * The fully evaluated preamble, evaluated lazily on first use — the harness
     * is not known at startup until configured — and then cached in memory for
     * the rest of this IDE run. Editing the template file therefore takes
     * effect only after a restart, or immediately after a Reset/save through
     * this store, which clears the cache. Failures are not cached and may be
     * retried on the next use. On the EDT the cached source is rendered instead
     * of reading the file; the startup install populates that source cache off
     * the EDT so it holds the userdir copy.
     */
    public static String evaluatedPreamble(Supplier<String> graphicsSupplier) {
        String evaluated = evaluatedCache;
        if (evaluated != null) {
            return evaluated;
        }
        synchronized (PreambleTemplateStore.class) {
            evaluated = evaluatedCache;
            if (evaluated != null) {
                return evaluated;
            }
            PreambleTemplateRenderer.Context context =
                    PreambleTemplateRenderer.currentContext(PluginSettings.getConfiguredHarnessId());
            String template = SwingUtilities.isEventDispatchThread() ? cachedTemplate() : load();
            String text = template.isBlank() ? ""
                    : PreambleTemplateRenderer.render(template, context, graphicsSupplier).trim();
            evaluatedCache = text;
            return text;
        }
    }

    /**
     * Loads the global main template. When the file is absent, a legacy
     * {@code KEY_PREAMBLE} preference is migrated once. There are no
     * project-specific overrides; the template is common to all projects.
     */
    public static String load() {
        return loadFrom(templateDirectory());
    }

    public static String loadFrom(Path templateDirectory) {
        synchronized (TEMPLATE_LOCK) {
            return loadFromLocked(templateDirectory);
        }
    }

    private static String loadFromLocked(Path templateDirectory) {
        Path file = templateFile(templateDirectory);
        if (Files.exists(file)) {
            try {
                String text = readTemplateText(file);
                cached = new CachedTemplate(templateDirectory, text);
                return text;
            } catch (IOException e) {
                LOG.log(Level.WARNING, "Failed to read preamble template {0}", new Object[]{file, e});
                throw new PreambleTemplateException(
                        "Failed to read preamble template " + file + ": " + e.getMessage(), e);
            }
        }
        String migrated = migrateLegacyFile(templateDirectory);
        if (migrated != null) {
            return migrated;
        }
        String legacy = PluginSettings.getLegacyPreamblePreference();
        // The bundled template always replaces any legacy preference text: a
        // missing userdir file seeds the current default (appending the old
        // pref text would duplicate workflow/documentation sections). Only an
        // explicitly cleared legacy preference seeds an empty template.
        boolean explicitlyCleared = legacy != null && legacy.isEmpty();
        String initial = explicitlyCleared ? "" : defaultTemplate();
        if (!explicitlyCleared && initial.isBlank()) {
            throw new PreambleTemplateException(
                    "Bundled preamble template is missing or empty; refusing to seed an empty template", null);
        }
        saveTo(templateDirectory, initial);
        if (legacy != null) {
            PluginSettings.clearLegacyPreamblePreference();
        }
        return initial;
    }

    /** Writes the global main template atomically and drops any cached evaluation. */
    public static void saveTo(Path templateDirectory, String template) {
        synchronized (TEMPLATE_LOCK) {
            Path file = templateFile(templateDirectory);
            try {
                Files.createDirectories(templateDirectory);
                String text = template == null ? "" : template;
                writeAtomically(file, text);
                cached = new CachedTemplate(templateDirectory, text);
                evaluatedCache = null;
            } catch (IOException e) {
                LOG.log(Level.WARNING, "Failed to save preamble template {0}", new Object[]{file, e});
                throw new PreambleTemplateException(
                        "Failed to save preamble template " + file + ": " + e.getMessage(), e);
            }
        }
    }

    /** Writes {@code content} to a temp file beside {@code destination} and atomically moves it into place. */
    private static void writeAtomically(Path destination, String content) throws IOException {
        Path temp = writeTempCandidate(destination.getParent(), content);
        try {
            moveAtomically(temp, destination);
        } finally {
            deleteQuietly(temp);
        }
    }

    private static Path writeTempCandidate(Path directory, String content) throws IOException {
        Path temp = Files.createTempFile(directory, ".preamble-", ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        return temp;
    }

    private static void moveAtomically(Path temp, Path destination) throws IOException {
        try {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException ignored) {
            // Best-effort cleanup of a failed atomic write.
        }
    }

    private static Path copyBundledTemplate(Path templateDirectory, boolean refreshModified,
            boolean includeMain) {
        return copyBundledTemplate(templateDirectory, refreshModified, includeMain, defaultTemplate());
    }

    static Path copyBundledTemplate(Path templateDirectory, boolean refreshModified,
            boolean includeMain, String bundledContent) {
        if (!includeMain) {
            return null;
        }
        if (bundledContent == null || bundledContent.isBlank()) {
            throw new PreambleTemplateException(
                    "Bundled preamble template is missing or empty; refusing to overwrite the user template", null);
        }
        synchronized (TEMPLATE_LOCK) {
            String content = bundledContent;
            Path destination = templateFile(templateDirectory);
            Path backup = null;
            Path pendingTemp = null;
            try {
                Files.createDirectories(templateDirectory);
                if (!Files.isRegularFile(destination) && migrateLegacyFile(templateDirectory) != null) {
                    return null;
                }
                boolean installed = false;
                if (Files.isRegularFile(destination)) {
                    if (!refreshModified) {
                        // Populate the in-memory source cache off the EDT (startup install
                        // runs in the background) so a later EDT evaluation renders this
                        // userdir copy instead of falling back to the bundled default.
                        cached = new CachedTemplate(templateDirectory, readTemplateText(destination));
                        PluginSettings.clearLegacyPreamblePreference();
                        return null;
                    }
                    byte[] existing = Files.readAllBytes(destination);
                    if (sameTemplate(existing, content)) {
                        cached = new CachedTemplate(templateDirectory, content);
                        PluginSettings.clearLegacyPreamblePreference();
                        return null;
                    }
                    // Stage the replacement first, then swap: readers holding
                    // TEMPLATE_LOCK never observe a missing or partial file.
                    pendingTemp = writeTempCandidate(templateDirectory, content);
                    backup = backupPath(destination);
                    Files.move(destination, backup);
                    moveAtomically(pendingTemp, destination);
                    pendingTemp = null;
                    installed = true;
                } else if (Files.exists(destination)) {
                    throw new IOException("Preamble template path is not a file: " + destination);
                }
                if (!installed) {
                    writeAtomically(destination, content);
                }
                cached = new CachedTemplate(templateDirectory, content);
                evaluatedCache = null;
                PluginSettings.clearLegacyPreamblePreference();
                return backup;
            } catch (IOException e) {
                String detail = backup != null ? " (previous copy backed up to " + backup + ")" : "";
                LOG.log(Level.WARNING, "Failed to install preamble template in {0}",
                        new Object[]{templateDirectory, e});
                throw new PreambleTemplateException(
                        "Failed to install preamble template in " + templateDirectory + detail
                                + ": " + e.getMessage(), e);
            } finally {
                if (pendingTemp != null) {
                    deleteQuietly(pendingTemp);
                }
            }
        }
    }

    /**
     * Moves a template left at the legacy {@code preamble/preamble.md} location up into
     * the template directory itself. Returns its text, or {@code null} when there is no
     * legacy file or the move fails (logged; callers fall back to normal seeding).
     * Caller must hold {@code TEMPLATE_LOCK} (directly or via reentrant entry points).
     */
    private static String migrateLegacyFile(Path templateDirectory) {
        Path legacyFile = templateDirectory.resolve("preamble").resolve(MAIN_FILE);
        if (!Files.isRegularFile(legacyFile)) {
            return null;
        }
        try {
            String text = readTemplateText(legacyFile);
            saveTo(templateDirectory, text);
            try {
                Files.deleteIfExists(legacyFile);
            } catch (IOException ex) {
                LOG.log(Level.WARNING, "Could not remove legacy preamble template {0}", new Object[] {legacyFile, ex});
            }
            PluginSettings.clearLegacyPreamblePreference();
            LOG.log(Level.INFO, "Migrated preamble template from {0} to {1}",
                    new Object[] {legacyFile, templateFile(templateDirectory)});
            return text;
        } catch (IOException | RuntimeException ex) {
            LOG.log(Level.WARNING, "Failed to migrate legacy preamble template {0}", new Object[] {legacyFile, ex});
            return null;
        }
    }

    /**
     * Reads a template file leniently: malformed UTF-8 sequences become U+FFFD
     * instead of failing the load, and a leading UTF-8 BOM is stripped.
     */
    private static String readTemplateText(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** Whether the userdir copy matches the bundled template in the jar, ignoring line-ending differences. */
    private static boolean sameTemplate(byte[] existing, String bundledContent) {
        String existingText = new String(existing, StandardCharsets.UTF_8)
                .replace("\r\n", "\n").replace("\r", "\n");
        String bundledText = bundledContent.replace("\r\n", "\n").replace("\r", "\n");
        return existingText.strip().equals(bundledText.strip());
    }

    /** First free backup path: {@code <file>.orig}, then {@code <file>.orig1}, {@code <file>.orig2}, … */
    private static Path backupPath(Path destination) {
        Path backup = destination.resolveSibling(destination.getFileName() + ".orig");
        int suffix = 1;
        while (Files.exists(backup)) {
            backup = destination.resolveSibling(destination.getFileName() + ".orig" + suffix++);
        }
        return backup;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
