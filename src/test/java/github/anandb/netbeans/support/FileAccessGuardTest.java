package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.util.Utilities;

/** Policy matrix shared by the ACP fs tools and the internal MCP file tools. */
class FileAccessGuardTest {

    private static Predicate<String> inside(String projectRoot) {
        return path -> FileAccessGuard.isInsideProject(projectRoot, path);
    }

    private static final Predicate<String> ALWAYS_INSIDE = path -> true;

    /** A path outside both the project and the temp directory. */
    private static String outsidePath() {
        return new File("target", "beanbot-guard-outside.txt").getAbsolutePath();
    }

    @Test
    void allowConfinesReadsAndWritesToTheProject(@TempDir Path dir) {
        String project = dir.resolve("project").toString();
        String outside = outsidePath();

        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, project + "/src/Main.java", false, inside(project)));
        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, project + "/src/Main.java", true, inside(project)));
        assertEquals(FileAccessGuard.Denial.OUTSIDE_PROJECT,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, outside, false, inside(project)));
        assertEquals(FileAccessGuard.Denial.OUTSIDE_PROJECT,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, outside, true, inside(project)));
    }

    @Test
    void readOnlyDeniesWritesButAllowsProjectReads(@TempDir Path dir) {
        String project = dir.toString();

        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.READ_ONLY, project + "/a.txt", false, inside(project)));
        assertEquals(FileAccessGuard.Denial.WRITE_DENIED,
                FileAccessGuard.check(AcpFsPolicy.READ_ONLY, project + "/a.txt", true, inside(project)));
    }

    @Test
    void readAnyAllowsExternalReadsAndStillConfinesWrites(@TempDir Path dir) {
        String project = dir.resolve("project").toString();
        String outside = outsidePath();

        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.READ_ANY_WRITE_PROJECT, outside, false, inside(project)));
        assertEquals(FileAccessGuard.Denial.OUTSIDE_PROJECT,
                FileAccessGuard.check(AcpFsPolicy.READ_ANY_WRITE_PROJECT, outside, true, inside(project)));
        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.READ_ANY_WRITE_PROJECT, project + "/a.txt", true,
                        inside(project)));
    }

    @Test
    void tempDirectoryIsAllowedForReadAndWriteExceptReadOnly() {
        String temp = new File(System.getProperty("java.io.tmpdir"),
                "beanbot-guard-scratch.txt").getAbsolutePath();

        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, temp, false, ALWAYS_INSIDE.negate()));
        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, temp, true, ALWAYS_INSIDE.negate()));
        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.READ_ANY_WRITE_PROJECT, temp, true,
                        ALWAYS_INSIDE.negate()));
        assertEquals(FileAccessGuard.Denial.WRITE_DENIED,
                FileAccessGuard.check(AcpFsPolicy.READ_ONLY, temp, true, ALWAYS_INSIDE.negate()));

        if (Utilities.isUnix()) {
            assertEquals(FileAccessGuard.Denial.ALLOWED,
                    FileAccessGuard.check(AcpFsPolicy.ALLOW, "/tmp/beanbot-guard-scratch.txt", false,
                            ALWAYS_INSIDE.negate()));
        }
    }

    @Test
    void secretFilesAreDeniedForReadAndWrite() {
        assertEquals(FileAccessGuard.Denial.SECRET_FILE,
                FileAccessGuard.check(AcpFsPolicy.READ_ANY_WRITE_PROJECT, "/tmp/.env", false, ALWAYS_INSIDE));
        assertEquals(FileAccessGuard.Denial.SECRET_FILE,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, "/tmp/.env", true, ALWAYS_INSIDE));
    }

    @Test
    void protectedDirectoriesAreDeniedForWritesOnly() {
        assertEquals(FileAccessGuard.Denial.PROTECTED_PATH,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, "/tmp/.git/hooks/pre-commit", true, ALWAYS_INSIDE));
        assertEquals(FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.check(AcpFsPolicy.ALLOW, "/tmp/.git/hooks/pre-commit", false, ALWAYS_INSIDE));
    }

    @Test
    void nullPolicyBehavesLikeAllow() {
        assertEquals(FileAccessGuard.Denial.OUTSIDE_PROJECT,
                FileAccessGuard.check(null, outsidePath(), false, ALWAYS_INSIDE.negate()));
    }

    @Test
    void isInsideProjectUsesPathBoundariesAndResolvesParentSegments(@TempDir Path dir) {
        Path project = dir.resolve("project");
        assertTrue(FileAccessGuard.isInsideProject(project.toString(), project.toString()));
        assertTrue(FileAccessGuard.isInsideProject(project.toString(),
                project.resolve("src/Main.java").toString()));
        assertFalse(FileAccessGuard.isInsideProject(project.toString(),
                dir.resolve("project-other").toString()),
                "a sibling sharing the prefix is outside the project");
        assertFalse(FileAccessGuard.isInsideProject(project.toString(),
                project.resolve("../escape.txt").toString()));
    }

    @Test
    void isEscalatableEnforcesRegularModeMatrix() {
        // ALLOW: external read escalatable, external write blocked
        assertTrue(FileAccessGuard.isEscalatable(
                AcpFsPolicy.ALLOW, FileAccessGuard.Denial.OUTSIDE_PROJECT, false, false));
        assertFalse(FileAccessGuard.isEscalatable(
                AcpFsPolicy.ALLOW, FileAccessGuard.Denial.OUTSIDE_PROJECT, true, false));

        // READ_ONLY: external read escalatable, writes blocked
        assertTrue(FileAccessGuard.isEscalatable(
                AcpFsPolicy.READ_ONLY, FileAccessGuard.Denial.OUTSIDE_PROJECT, false, false));
        assertFalse(FileAccessGuard.isEscalatable(
                AcpFsPolicy.READ_ONLY, FileAccessGuard.Denial.WRITE_DENIED, true, false));
        assertFalse(FileAccessGuard.isEscalatable(
                AcpFsPolicy.READ_ONLY, FileAccessGuard.Denial.OUTSIDE_PROJECT, true, false));

        // READ_ANY_WRITE_PROJECT: external write escalatable
        assertTrue(FileAccessGuard.isEscalatable(
                AcpFsPolicy.READ_ANY_WRITE_PROJECT, FileAccessGuard.Denial.OUTSIDE_PROJECT, true, false));
        assertFalse(FileAccessGuard.isEscalatable(
                AcpFsPolicy.READ_ANY_WRITE_PROJECT, FileAccessGuard.Denial.OUTSIDE_PROJECT, false, false));

        // null policy defaults to ALLOW
        assertTrue(FileAccessGuard.isEscalatable(
                null, FileAccessGuard.Denial.OUTSIDE_PROJECT, false, false));
        assertFalse(FileAccessGuard.isEscalatable(
                null, FileAccessGuard.Denial.OUTSIDE_PROJECT, true, false));
    }

    @Test
    void isEscalatableNeverAllowsBreakModeOrHardDenials() {
        for (AcpFsPolicy policy : AcpFsPolicy.values()) {
            for (FileAccessGuard.Denial denial : FileAccessGuard.Denial.values()) {
                assertFalse(FileAccessGuard.isEscalatable(policy, denial, false, true),
                        "Break mode must never escalate read for " + policy + "/" + denial);
                assertFalse(FileAccessGuard.isEscalatable(policy, denial, true, true),
                        "Break mode must never escalate write for " + policy + "/" + denial);
            }
            for (FileAccessGuard.Denial hard : new FileAccessGuard.Denial[] {
                FileAccessGuard.Denial.ALLOWED,
                FileAccessGuard.Denial.SECRET_FILE,
                FileAccessGuard.Denial.PROTECTED_PATH,
                FileAccessGuard.Denial.WRITE_DENIED,
                null
            }) {
                assertFalse(FileAccessGuard.isEscalatable(policy, hard, false, false),
                        "Must never escalate " + hard + " read under " + policy);
                assertFalse(FileAccessGuard.isEscalatable(policy, hard, true, false),
                        "Must never escalate " + hard + " write under " + policy);
            }
        }
    }
}
