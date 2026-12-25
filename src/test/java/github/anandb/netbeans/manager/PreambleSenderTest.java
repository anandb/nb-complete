package github.anandb.netbeans.manager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.PluginSettings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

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

    @Test
    void sendForNewSessionWrapsEachChunkInPreambleMarkers() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        String originalPreamble = PluginSettings.getPreamble();
        try {
            PluginSettings.setPreambleEnabled(true);
            PluginSettings.setPreamble("chunk-one\n---\nchunk-two");
            List<String> sent = new ArrayList<>();
            PreambleSender sender = new PreambleSender(new SessionEventBus(), (sessionId, text, label) -> {
                sent.add(text);
                return CompletableFuture.completedFuture(null);
            });

            sender.sendForNewSession("s1", List.of());

            assertEquals(2, sent.size());
            for (String text : sent) {
                assertTrue(text.startsWith(PreambleBlockPattern.BEGIN_MARKER + "\n"),
                        "posted preamble must start with begin marker");
                assertTrue(text.endsWith("\n" + PreambleBlockPattern.END_MARKER),
                        "posted preamble must end with end marker");
            }
            assertEquals(PreambleBlockPattern.wrap("chunk-two"), sent.get(1));
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
            PluginSettings.setPreamble(originalPreamble);
        }
    }

    @Test
    void fullPreambleBuildsEntireConstructedPreambleWithoutSplitting() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        String originalPreamble = PluginSettings.getPreamble();
        try {
            PluginSettings.setPreambleEnabled(true);
            PluginSettings.setPreamble("part-one\n---\npart-two");
            String rendererLine = "IDE inline renderers — installed: SVG.";

            String full = PreambleSender.fullPreamble(() -> rendererLine);

            assertNotNull(full);
            assertTrue(full.startsWith(PluginSettings.getCriticalRules().trim()));
            assertTrue(full.contains(rendererLine));
            assertTrue(full.contains("part-one\n---\npart-two"));
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
            PluginSettings.setPreamble(originalPreamble);
        }
    }

    @Test
    void sendForNewSessionSkipsPromptChunksWhenSystemPromptIsSupported() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        String originalPreamble = PluginSettings.getPreamble();
        try {
            PluginSettings.setPreambleEnabled(true);
            PluginSettings.setPreamble("chunk-one\n---\nchunk-two");
            List<String> sent = new ArrayList<>();
            SessionListener listener = mock(SessionListener.class);
            SessionEventBus events = new SessionEventBus();
            events.add(listener);
            PreambleSender sender = new PreambleSender(events, (sessionId, text, label) -> {
                sent.add(text);
                return CompletableFuture.completedFuture(null);
            }, () -> true);

            sender.sendForNewSession("s1", List.of());

            assertTrue(sent.isEmpty(), "must not send session/prompt chunks when systemPrompt was used");
            verify(listener).onPreambleStarted("s1");
            verify(listener).onPreambleDone();
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
            PluginSettings.setPreamble(originalPreamble);
        }
    }

    @Test
    void sendOrSkipStillSignalsDoneWhenAttachedProbeThrows() {
        SessionListener listener = mock(SessionListener.class);
        SessionEventBus events = new SessionEventBus();
        events.add(listener);
        PreambleSender sender = new PreambleSender(events,
                (sessionId, text, label) -> CompletableFuture.completedFuture(null),
                () -> {
                    throw new IllegalStateException("probe failed");
                });

        sender.sendForNewSession("s1", List.of());

        verify(listener).onPreambleDone();
    }
}
