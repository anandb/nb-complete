package github.anandb.netbeans.manager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openide.util.NbPreferences;

import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.PreambleTemplateStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PreambleSenderTest {

    private String originalMain;

    @BeforeAll
    static void installTemplates() {
        var prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        String previous = prefs.get("preamble", null);
        prefs.remove("preamble");
        try {
            PreambleTemplateStore.installBundledTemplates();
        } finally {
            if (previous == null) {
                prefs.remove("preamble");
            } else {
                prefs.put("preamble", previous);
            }
        }
    }

    @BeforeEach
    void snapshotMainTemplate() throws Exception {
        Path file = PreambleTemplateStore.templateFile();
        originalMain = Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
    }

    @AfterEach
    void restoreMainTemplate() throws Exception {
        if (originalMain == null) {
            Files.deleteIfExists(PreambleTemplateStore.templateFile());
        } else {
            saveMain(originalMain);
        }
    }

    private static void saveMain(String text) {
        PreambleTemplateStore.saveTo(PreambleTemplateStore.templateDirectory(), text);
    }

    @Test
    void preambleChunksIncludeRendererLineAfterCriticalRulesAndBeforeUserPreamble() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        try {
            PluginSettings.setPreambleEnabled(true);
            saveMain("# Critical Rules\n\nNEVER automatically commit\n\n"
                    + "{{#graphics_tool_availability}}\n{{graphics_tool_availability}}\n{{/graphics_tool_availability}}\n\n"
                    + "chunk-one\n---\nchunk-two");
            String rendererLine = "IDE inline renderers — installed: PNG/JPEG/GIF/BMP.";

            String[] chunks = PreambleSender.preambleChunks(() -> rendererLine);

            assertNotNull(chunks);
            assertEquals(2, chunks.length);
            int rulesPos = chunks[0].indexOf("NEVER automatically commit");
            int rendererPos = chunks[0].indexOf(rendererLine);
            int preamblePos = chunks[0].indexOf("chunk-one");
            assertTrue(rulesPos >= 0, "critical rules must lead the first chunk");
            assertTrue(rendererPos > rulesPos, "renderer summary must follow critical rules");
            assertTrue(preamblePos > rendererPos, "user preamble must follow renderer summary");
            assertEquals("chunk-two", chunks[1]);
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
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
        try {
            PluginSettings.setPreambleEnabled(true);
            saveMain("chunk-one\n---\nchunk-two");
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
        }
    }

    @Test
    void fullPreambleBuildsEntireConstructedPreambleWithoutSplitting() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        try {
            PluginSettings.setPreambleEnabled(true);
            saveMain("{{graphics_tool_availability}}\n\npart-one\n---\npart-two");
            String rendererLine = "IDE inline renderers — installed: SVG.";

            String full = PreambleSender.fullPreamble(() -> rendererLine);

            assertNotNull(full);
            assertTrue(full.contains(rendererLine));
            assertTrue(full.contains("part-one\n---\npart-two"));
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
        }
    }

    @Test
    void templateErrorSurfacesViaSessionError() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        try {
            PluginSettings.setPreambleEnabled(true);
            saveMain("{{missing_var}}");
            SessionListener listener = mock(SessionListener.class);
            SessionEventBus events = new SessionEventBus();
            events.add(listener);
            PreambleSender sender = new PreambleSender(events,
                    (sessionId, text, label) -> CompletableFuture.completedFuture(null));

            sender.sendForNewSession("s1", List.of());

            verify(listener).onSessionError(contains("missing_var"));
            verify(listener).onPreambleDone();
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
        }
    }

    @Test
    void fullPreambleWithoutErrorSinkReturnsNullOnEvaluationFailure() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        try {
            PluginSettings.setPreambleEnabled(true);
            saveMain("{{missing_var}}");

            assertNull(PreambleSender.fullPreamble(() -> ""));
        } finally {
            PluginSettings.setPreambleEnabled(originalEnabled);
        }
    }

    @Test
    void sendForNewSessionSkipsPromptChunksWhenSystemPromptIsSupported() {
        boolean originalEnabled = PluginSettings.isPreambleEnabled();
        try {
            PluginSettings.setPreambleEnabled(true);
            saveMain("chunk-one\n---\nchunk-two");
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
