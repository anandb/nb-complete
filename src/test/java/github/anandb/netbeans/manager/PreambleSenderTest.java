package github.anandb.netbeans.manager;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.PluginSettings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreambleSenderTest {

    @Test
    void preambleChunksIncludeRendererLineAfterCriticalRulesAndBeforeUserPreamble() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        String originalPreamble = PluginSettings.getPreamble();
        try {
            PluginSettings.setPreambleEnabled(true);
            PluginSettings.setPreamble("chunk-one\n---\nchunk-two");
            String rendererLine = "IDE inline renderers — installed: PNG/JPEG/GIF/BMP.";

            String[] chunks = PreambleSender.preambleChunks(() -> rendererLine);

            assertNotNull(chunks);
            assertEquals(2, chunks.length);
            String criticalRules = PluginSettings.getCriticalRules().trim();
            assertTrue(chunks[0].startsWith(criticalRules),
                    "first chunk must still start verbatim with critical rules for thread/export stripping");
            int rulesEnd = chunks[0].indexOf(criticalRules) + criticalRules.length();
            int rendererPos = chunks[0].indexOf(rendererLine);
            int preamblePos = chunks[0].indexOf("chunk-one");
            assertTrue(rendererPos >= rulesEnd, "renderer summary must follow critical rules");
            assertTrue(preamblePos > rendererPos, "user preamble must follow renderer summary");
            assertEquals("chunk-two", chunks[1]);
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
            PluginSettings.setPreamble(originalPreamble);
        }
    }

    @Test
    void disabledPreambleSkipsRendererProbe() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        try {
            PluginSettings.setPreambleEnabled(false);
            AtomicBoolean probed = new AtomicBoolean();

            String[] chunks = PreambleSender.preambleChunks(() -> {
                probed.set(true);
                return "should not run";
            });

            assertNull(chunks);
            assertFalse(probed.get(), "disabled preamble must not probe PATH for renderers");
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
        }
    }
}
