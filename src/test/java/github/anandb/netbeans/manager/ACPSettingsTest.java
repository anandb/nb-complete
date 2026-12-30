package github.anandb.netbeans.manager;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import github.anandb.netbeans.support.PreambleTemplateStore;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ACPSettingsTest {

    @Test
    void templatePersistsInUserdirFile(@TempDir Path userDir) {
        Path dir = PreambleTemplateStore.templateDirectory(userDir);
        PreambleTemplateStore.saveTo(dir, "Test Preamble");

        assertEquals("Test Preamble", PreambleTemplateStore.loadFrom(dir));
    }

    @Test
    void templateHasNoPreferenceLengthLimit(@TempDir Path userDir) {
        Path dir = PreambleTemplateStore.templateDirectory(userDir);
        String large = "x".repeat(10_000);

        PreambleTemplateStore.saveTo(dir, large);

        assertEquals(large, PreambleTemplateStore.loadFrom(dir));
    }
}
