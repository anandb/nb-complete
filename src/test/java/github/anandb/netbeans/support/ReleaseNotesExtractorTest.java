package github.anandb.netbeans.support;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleaseNotesExtractorTest {

    private static final String SAMPLE_CHANGELOG = """
            # Release Notes

            ## Unreleased
            - Work in progress

            ## v1.38.0 (Changes since v1.37.0)
            ### Features
            - Future release note

            ## v1.37.0 (Changes since v1.36.1)
            ### Features
            - Feature A
            ```markdown
            ## v9.9.9
            not a real release heading
            ```
            - Feature B

            ## v1.36.1 (Changes since v1.35.1)
            ### Fixes
            - Fix C

            ## v1.35.1 / v1.35.0 (Changes since v1.34.0)
            ### Features
            - Combined release D

            ## v1.34.0 (Changes since v1.33.0)
            ### Features
            - Older feature E

            ## 1.4.1 (2026-04-27)
            - Legacy heading without v prefix
            """;

    @Test
    void extractsSectionsStrictlyNewerThanFromUpToTo() {
        String notes = ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "1.35.1", "1.37.0");

        assertTrue(notes.contains("## v1.37.0 (Changes since v1.36.1)"));
        assertTrue(notes.contains("- Feature A"));
        assertTrue(notes.contains("- Feature B"));
        assertTrue(notes.contains("## v1.36.1 (Changes since v1.35.1)"));
        assertTrue(notes.contains("- Fix C"));

        assertFalse(notes.contains("Unreleased"));
        assertFalse(notes.contains("v1.38.0"));
        assertFalse(notes.contains("v1.35.1 / v1.35.0"));
        assertFalse(notes.contains("v1.34.0"));
    }

    @Test
    void preservesCodeFenceContainingDoubleHashInsideMatchedSection() {
        String notes = ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "1.36.1", "1.37.0");

        assertTrue(notes.contains("## v9.9.9"));
        assertTrue(notes.contains("- Feature B"));
        assertFalse(notes.contains("- Fix C"));
    }

    @Test
    void handlesCombinedVersionHeadings() {
        String from1350 = ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "1.35.0", "1.37.0");
        assertTrue(from1350.contains("## v1.35.1 / v1.35.0"));
        assertTrue(from1350.contains("- Combined release D"));

        String from1351 = ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "1.35.1", "1.37.0");
        assertFalse(from1351.contains("## v1.35.1 / v1.35.0"));
    }

    @Test
    void handlesPreReleaseAndHeadingsWithoutVPrefix() {
        String snapshotToRelease = ReleaseNotesExtractor.extractBetween(
                SAMPLE_CHANGELOG, "1.37.0-SNAPSHOT", "1.37.0");
        assertTrue(snapshotToRelease.contains("## v1.37.0"));
        assertFalse(snapshotToRelease.contains("## v1.36.1"));

        String newerSnapshot = ReleaseNotesExtractor.extractBetween(
                SAMPLE_CHANGELOG, "1.38.0-SNAPSHOT", "1.37.0");
        assertEquals("", newerSnapshot);

        String legacyHeading = ReleaseNotesExtractor.extractBetween(
                SAMPLE_CHANGELOG, "1.4.0", "1.4.1");
        assertTrue(legacyHeading.contains("## 1.4.1 (2026-04-27)"));
        assertTrue(legacyHeading.contains("Legacy heading without v prefix"));
    }

    @Test
    void returnsEmptyOnInvalidOrBlankInputs() {
        assertEquals("", ReleaseNotesExtractor.extractBetween(null, "1.0.0", "2.0.0"));
        assertEquals("", ReleaseNotesExtractor.extractBetween("   ", "1.0.0", "2.0.0"));
        assertEquals("", ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, null, "1.37.0"));
        assertEquals("", ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "1.36.0", null));
        assertEquals("", ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "invalid", "1.37.0"));
        assertEquals("", ReleaseNotesExtractor.extractBetween(SAMPLE_CHANGELOG, "1.37.0", "1.37.0"));
    }

    @Test
    void extractsRealRepositoryChangelogSections() throws Exception {
        Path changelog = findChangelog();
        assertNotNull(changelog,
                "CHANGELOG.md not found walking up from " + System.getProperty("user.dir"));
        String content = Files.readString(changelog);
        String notes = ReleaseNotesExtractor.extractBetween(content, "1.35.1", "1.37.0");

        assertTrue(notes.contains("## v1.37.0"));
        assertTrue(notes.contains("## v1.36.1"));
        assertFalse(notes.contains("## Unreleased"));
        assertFalse(notes.contains("## v1.35.1 / v1.35.0"));
    }

    /** Walks up from the working directory to the checkout root holding CHANGELOG.md and pom.xml. */
    private static Path findChangelog() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("CHANGELOG.md");
            if (Files.isRegularFile(candidate) && Files.isRegularFile(dir.resolve("pom.xml"))) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return null;
    }
}
