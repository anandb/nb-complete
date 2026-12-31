package github.anandb.netbeans.support;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.util.NbPreferences;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreambleTemplateStoreTest {

    private String previousLegacy;

    @BeforeEach
    void clearLegacyPreference() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        previousLegacy = prefs.get("preamble", null);
        prefs.remove("preamble");
    }

    @AfterEach
    void restoreLegacyPreference() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        if (previousLegacy == null) {
            prefs.remove("preamble");
        } else {
            prefs.put("preamble", previousLegacy);
        }
    }

    private static Path templateDir(Path userDir) {
        return PreambleTemplateStore.templateDirectory(userDir);
    }

    @Test
    void loadWritesDefaultTemplateAndIncludesWhenMissing(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        Path file = dir.resolve("preamble.md");
        assertFalse(Files.exists(file));

        String loaded = PreambleTemplateStore.loadFrom(dir);

        assertEquals(PreambleTemplateStore.defaultTemplate(), loaded);
        assertTrue(Files.isRegularFile(file));
        assertTrue(Files.readString(file, StandardCharsets.UTF_8).contains("# Critical Rules"));
    }

    @Test
    void templateFileIsInUserdirBeanbotFolder(@TempDir Path userDir) {
        assertEquals(userDir.resolve("beanbot").resolve("preamble.md"),
                PreambleTemplateStore.templateFile(templateDir(userDir)));
    }

    @Test
    void legacyPreambleFileIsMigratedUpOneFolder(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        Path legacy = dir.resolve("preamble").resolve("preamble.md");
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "legacy moved template", StandardCharsets.UTF_8);

        String loaded = PreambleTemplateStore.loadFrom(dir);

        assertEquals("legacy moved template", loaded);
        assertEquals("legacy moved template",
                Files.readString(dir.resolve("preamble.md"), StandardCharsets.UTF_8));
        assertFalse(Files.exists(legacy), "the legacy copy is removed after migration");
    }

    @Test
    void legacyPreferenceIsReplacedByBundledDefaultNeverAppended(@TempDir Path userDir) {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        Path dir = templateDir(userDir);
        prefs.put("preamble", "Use ${HOME} and </#noparse> literally");

        String loaded = PreambleTemplateStore.loadFrom(dir);

        assertEquals(PreambleTemplateStore.defaultTemplate(), loaded);
        assertFalse(loaded.contains("Use ${HOME}"));
        assertEquals(null, prefs.get("preamble", null),
                "legacy preference is cleared after seeding");
        prefs.put("preamble", "CHANGED LATER");
        assertEquals(loaded, PreambleTemplateStore.loadFrom(dir),
                "the file wins after one-time seeding");
    }

    @Test
    void explicitlyClearedLegacyPreferenceMigratesToEmptyFile(@TempDir Path userDir) {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        prefs.put("preamble", "");

        assertEquals("", PreambleTemplateStore.loadFrom(templateDir(userDir)));
    }

    @Test
    void malformedUtf8LoadsWithReplacementInsteadOfFailing(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        Files.createDirectories(dir);
        Files.write(dir.resolve("preamble.md"), new byte[]{'a', (byte) 0xFF, 'b'});

        assertEquals("a\uFFFDb", PreambleTemplateStore.loadFrom(dir));
    }

    @Test
    void readFailureSurfacesTemplateError(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        Files.createDirectories(dir.resolve("preamble.md"));

        assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateStore.loadFrom(dir));
    }

    @Test
    void installPreservesModifiedFileAndRefreshMovesItToOrig(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md"), "custom template");

        PreambleTemplateStore.installBundledTemplatesIn(dir);
        assertEquals("custom template", Files.readString(dir.resolve("preamble.md")));
        assertFalse(Files.exists(dir.resolve("preamble.md.orig")));

        PreambleTemplateStore.refreshBundledTemplatesIn(dir);
        assertEquals(PreambleTemplateStore.defaultTemplate(),
                Files.readString(dir.resolve("preamble.md")));
        assertEquals("custom template", Files.readString(dir.resolve("preamble.md.orig")));
    }

    @Test
    void refreshNumbersBackupsWhenOrigAlreadyExists(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md.orig"), "earlier backup");
        Files.writeString(dir.resolve("preamble.md"), "modified once");

        PreambleTemplateStore.refreshBundledTemplatesIn(dir);

        assertEquals("earlier backup", Files.readString(dir.resolve("preamble.md.orig")));
        assertEquals("modified once", Files.readString(dir.resolve("preamble.md.orig1")));
        assertEquals(PreambleTemplateStore.defaultTemplate(),
                Files.readString(dir.resolve("preamble.md")));

        Files.writeString(dir.resolve("preamble.md"), "modified twice");
        PreambleTemplateStore.refreshBundledTemplatesIn(dir);

        assertEquals("modified twice", Files.readString(dir.resolve("preamble.md.orig2")));
    }

    @Test
    void refreshLeavesUnmodifiedTemplateAndExistingOrigUntouched(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md.orig"), "earlier backup");
        String crlf = PreambleTemplateStore.defaultTemplate().replace("\n", "\r\n");
        Files.writeString(dir.resolve("preamble.md"), crlf);

        PreambleTemplateStore.refreshBundledTemplatesIn(dir);

        assertEquals(crlf, Files.readString(dir.resolve("preamble.md")));
        assertEquals("earlier backup", Files.readString(dir.resolve("preamble.md.orig")));
        assertFalse(Files.exists(dir.resolve("preamble.md.orig1")));
    }

    @Test
    void blankBundledTemplateRefusesToOverwriteUserTemplate(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md"), "customized template");
        Files.writeString(dir.resolve("preamble.md.orig"), "previous backup");

        assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateStore.copyBundledTemplate(dir, true, true, ""));

        assertEquals("customized template", Files.readString(dir.resolve("preamble.md")));
        assertEquals("previous backup", Files.readString(dir.resolve("preamble.md.orig")));
        assertFalse(Files.exists(dir.resolve("preamble.md.orig1")));
    }

    @Test
    void refreshSyncsStaleScriptEvenWhenLegacyPreferencePresent(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md"), "stale script");
        NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).put("preamble", "legacy still stored");

        PreambleTemplateStore.refreshBundledTemplatesIn(dir);

        assertEquals(PreambleTemplateStore.defaultTemplate(),
                Files.readString(dir.resolve("preamble.md")));
        assertEquals("stale script", Files.readString(dir.resolve("preamble.md.orig")));
    }

    @Test
    void resetCopiesFullBundledSetIncludingMainTemplate(@TempDir Path userDir) throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md"), "custom main");

        Path backup = PreambleTemplateStore.resetBundledTemplatesIn(dir);

        assertEquals(dir.resolve("preamble.md.orig"), backup);
        assertEquals(PreambleTemplateStore.defaultTemplate(),
                Files.readString(dir.resolve("preamble.md")));
        assertEquals("custom main", Files.readString(dir.resolve("preamble.md.orig")));
    }

    @Test
    void evaluatedPreambleIsCachedUntilSaveThroughStore() throws Exception {
        Path dir = PreambleTemplateStore.templateDirectory();
        Path file = PreambleTemplateStore.templateFile();
        String original = Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        try {
            PreambleTemplateStore.saveTo(dir, "first evaluated");
            assertEquals("first evaluated", PreambleTemplateStore.evaluatedPreamble(() -> ""));

            Files.writeString(file, "edited on disk");
            assertEquals("first evaluated", PreambleTemplateStore.evaluatedPreamble(() -> ""),
                    "direct file edits must not affect the cached evaluation (restart required)");

            PreambleTemplateStore.saveTo(dir, "saved through store");
            assertEquals("saved through store", PreambleTemplateStore.evaluatedPreamble(() -> ""));

            PreambleTemplateStore.saveTo(dir, "{{missing_var}}");
            assertThrows(PreambleTemplateException.class,
                    () -> PreambleTemplateStore.evaluatedPreamble(() -> ""));
            PreambleTemplateStore.saveTo(dir, "recovered");
            assertEquals("recovered", PreambleTemplateStore.evaluatedPreamble(() -> ""),
                    "failed evaluations are not cached");
        } finally {
            if (original == null) {
                Files.deleteIfExists(file);
                PreambleTemplateStore.saveTo(dir, PreambleTemplateStore.defaultTemplate());
            } else {
                PreambleTemplateStore.saveTo(dir, original);
            }
        }
    }

    @Test
    void installPopulatesCachedTemplateFromExistingUserdirFile() throws Exception {
        Path dir = PreambleTemplateStore.templateDirectory();
        Path file = PreambleTemplateStore.templateFile();
        String original = Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        try {
            PreambleTemplateStore.saveTo(dir, "saved through store");
            assertEquals("saved through store", PreambleTemplateStore.cachedTemplate());

            Files.writeString(file, "edited on disk");
            PreambleTemplateStore.installBundledTemplates();

            assertEquals("edited on disk", PreambleTemplateStore.cachedTemplate(),
                    "startup install must cache the existing userdir source for EDT evaluation");
        } finally {
            if (original == null) {
                Files.deleteIfExists(file);
                PreambleTemplateStore.saveTo(dir, PreambleTemplateStore.defaultTemplate());
            } else {
                PreambleTemplateStore.saveTo(dir, original);
            }
        }
    }

    @Test
    void concurrentRefreshAndLoadNeverObserveMissingOrPartialTemplate(@TempDir Path userDir)
            throws Exception {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.installBundledTemplatesIn(dir);
        Files.writeString(dir.resolve("preamble.md"), "modified template");

        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int round = 0; round < 10; round++) {
                        String loaded = PreambleTemplateStore.loadFrom(dir);
                        assertTrue(loaded.equals("modified template")
                                        || loaded.equals(PreambleTemplateStore.defaultTemplate()),
                                "load must never observe a missing or partial template");
                        PreambleTemplateStore.refreshBundledTemplatesIn(dir);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(PreambleTemplateStore.defaultTemplate(),
                Files.readString(dir.resolve("preamble.md")));
        assertEquals("modified template", Files.readString(dir.resolve("preamble.md.orig")));
        assertFalse(Files.exists(dir.resolve("preamble.md.orig1")));
    }

    @Test
    void saveOverwritesTemplate(@TempDir Path userDir) {
        Path dir = templateDir(userDir);
        PreambleTemplateStore.saveTo(dir, "first script");
        PreambleTemplateStore.saveTo(dir, "custom template");

        assertEquals("custom template", PreambleTemplateStore.loadFrom(dir));
    }
}
