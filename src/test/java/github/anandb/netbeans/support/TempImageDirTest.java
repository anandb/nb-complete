package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TempImageDirTest {

    @AfterEach
    void tearDown() {
        TempImageDir.resetContext();
    }

    @Test
    void pathUsesUserScopedRootAndHarnessSessionSubdirectory() throws Exception {
        Path tmpRoot = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        Path scopedRoot = TempImageDir.rootPath().toAbsolutePath().normalize();
        assertTrue(scopedRoot.startsWith(tmpRoot), "scoped root must live under java.io.tmpdir");
        assertTrue(scopedRoot.getFileName().toString().startsWith("beanbot-"),
                "scoped root must be user-namespaced under beanbot-<user>: " + scopedRoot);

        TempImageDir.setContext("Copilot", "sess-42");
        Path imageDir = TempImageDir.path().toAbsolutePath().normalize();

        assertNotEquals(tmpRoot, imageDir, "image dir must be a subdirectory of temp dir");
        assertEquals(scopedRoot.resolve("copilot").resolve("sess-42"), imageDir);

        Path created = TempImageDir.ensureCreated();
        assertTrue(Files.isDirectory(created));
    }

    @Test
    void sanitizesUnsafeSegmentsBoundsLengthAndFallsBackWhenBlank() {
        Path scopedRoot = TempImageDir.rootPath().toAbsolutePath().normalize();

        Path defaults = TempImageDir.path(null, "  ").toAbsolutePath().normalize();
        assertEquals(scopedRoot.resolve("beanbot").resolve("shared"), defaults);

        Path sanitized = TempImageDir.path("../evil/harness", "..//bad:id").toAbsolutePath().normalize();
        assertTrue(sanitized.startsWith(scopedRoot), "sanitized path must never escape scoped root");
        assertEquals(scopedRoot, sanitized.getParent().getParent());

        String longA = "session-" + "a".repeat(200) + "-1";
        String longB = "session-" + "a".repeat(200) + "-2";
        Path pathA = TempImageDir.path("copilot", longA);
        Path pathB = TempImageDir.path("copilot", longB);
        assertTrue(pathA.getFileName().toString().length() <= TempImageDir.MAX_SEGMENT_LENGTH,
                "long session segment must be bounded");
        assertNotEquals(pathA, pathB, "bounded long segments must stay distinct via hash suffix");
    }

    @Test
    void rejectSymlinkTargetThrowsOnSymbolicLink(@TempDir Path tempDir) throws Exception {
        Path realFile = Files.writeString(tempDir.resolve("real.png"), "data");
        Path link = tempDir.resolve("link.png");
        try {
            Files.createSymbolicLink(link, realFile);
        } catch (UnsupportedOperationException | IOException e) {
            return;
        }
        assertThrows(IOException.class, () -> TempImageDir.rejectSymlinkTarget(link));
    }

    @Test
    void setContextUpdatesHarnessAndSessionAtomicallyAndSettersPreserveSibling() {
        Path scopedRoot = TempImageDir.rootPath().toAbsolutePath().normalize();

        TempImageDir.setContext("Claude", "s-1");
        assertEquals(scopedRoot.resolve("claude").resolve("s-1"), TempImageDir.path().toAbsolutePath().normalize());

        TempImageDir.setSession("s-2");
        assertEquals(scopedRoot.resolve("claude").resolve("s-2"), TempImageDir.path().toAbsolutePath().normalize());

        TempImageDir.setHarness("Goose");
        assertEquals(scopedRoot.resolve("goose").resolve("s-2"), TempImageDir.path().toAbsolutePath().normalize());

        TempImageDir.setSession(null);
        assertEquals(scopedRoot.resolve("goose").resolve("shared"), TempImageDir.path().toAbsolutePath().normalize());
    }

    @Test
    void ensureCreatedTightensPermissionsOnPreExistingRootAndMatchesOwnerNames() throws Exception {
        Path scopedRoot = TempImageDir.rootPath();
        Files.createDirectories(scopedRoot);
        try {
            Files.setPosixFilePermissions(scopedRoot, PosixFilePermissions.fromString("rwxrwxrwx"));
        } catch (UnsupportedOperationException e) {
            return;
        }
        TempImageDir.ensureCreated("copilot", "s-perm");
        Set<PosixFilePermission> perms = Files.getPosixFilePermissions(scopedRoot);
        assertEquals(PosixFilePermissions.fromString("rwx------"), perms,
                "pre-existing temp root must be tightened to owner-only 0700 permissions");

        assertTrue(TempImageDir.matchesUser("alice", "alice"));
        assertTrue(TempImageDir.matchesUser("CORP\\alice", "alice"));
        assertFalse(TempImageDir.matchesUser("mallory", "alice"));
    }
}
