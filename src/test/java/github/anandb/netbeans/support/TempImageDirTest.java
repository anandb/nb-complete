package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TempImageDirTest {

    @AfterEach
    void tearDown() {
        TempImageDir.resetContext();
    }

    @Test
    void pathUsesHarnessAndSessionSubdirectoryUnderTempDir() throws Exception {
        Path tmpRoot = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();

        TempImageDir.setContext("Copilot", "sess-42");
        Path imageDir = TempImageDir.path().toAbsolutePath().normalize();

        assertNotEquals(tmpRoot, imageDir, "image dir must be a subdirectory of temp dir, not temp dir itself");
        assertTrue(imageDir.startsWith(tmpRoot), "image dir must live under java.io.tmpdir");
        assertEquals(tmpRoot.resolve("copilot").resolve("sess-42"), imageDir);

        Path created = TempImageDir.ensureCreated();
        assertTrue(Files.isDirectory(created));
    }

    @Test
    void sanitizesUnsafeSegmentsAndFallsBackWhenBlank() {
        Path tmpRoot = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();

        Path defaults = TempImageDir.path(null, "  ").toAbsolutePath().normalize();
        assertEquals(tmpRoot.resolve("beanbot").resolve("shared"), defaults);

        Path sanitized = TempImageDir.path("../evil/harness", "..//bad:id").toAbsolutePath().normalize();
        assertTrue(sanitized.startsWith(tmpRoot), "sanitized path must never escape java.io.tmpdir");
        assertEquals(tmpRoot, sanitized.getParent().getParent());
    }
}
