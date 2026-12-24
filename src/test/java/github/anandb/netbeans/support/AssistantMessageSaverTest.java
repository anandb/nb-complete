package github.anandb.netbeans.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssistantMessageSaverTest {

    @TempDir
    Path tempDir;

    @Test
    void writesContentAndCreatesMissingDirectory() throws IOException {
        Path dir = tempDir.resolve("nested/save-here");

        Path written = AssistantMessageSaver.save("# Answer\nbody", dir, "session-1");

        assertTrue(Files.isDirectory(dir));
        assertEquals("# Answer\nbody", Files.readString(written, StandardCharsets.UTF_8));
        assertTrue(written.getFileName().toString().startsWith("beanbot-session-1-"));
        assertEquals(".md", written.getFileName().toString()
                .substring(written.getFileName().toString().lastIndexOf('.')));
    }

    @Test
    void sanitizesBaseNameIntoTimestampedMarkdown() throws IOException {
        Path written = AssistantMessageSaver.save("x", tempDir, "Session/ID 42\"<>");

        String name = written.getFileName().toString();
        assertTrue(name.matches("beanbot-session-id-42-[0-9-]+\\.md"), name);
    }

    @Test
    void fallsBackToAssistantWhenBaseNameIsBlankOrNull() {
        assertEquals("assistant", AssistantMessageSaver.sanitize(null));
        assertEquals("assistant", AssistantMessageSaver.sanitize("   "));
        assertEquals("assistant", AssistantMessageSaver.sanitize("///"));
    }

    @Test
    void repeatedSavesProduceDistinctFiles() throws IOException {
        Path first = AssistantMessageSaver.save("a", tempDir, "same");
        Path second = AssistantMessageSaver.save("b", tempDir, "same");

        assertNotEquals(first, second);
        List<Path> files;
        try (var stream = Files.list(tempDir)) {
            files = stream.toList();
        }
        assertEquals(2, files.size());
    }

    @Test
    void saveTooltipPutsAbbreviatedPathOnSecondLine() {
        assertEquals("<html>Save content to<br>/tmp/x</html>",
                AssistantMessageSaver.saveTooltip("/tmp/x"));
        String longDir = "/home/user/Documents/notes/vault/projects/beanbot-exports/archive/2026";
        String tip = AssistantMessageSaver.saveTooltip(longDir);
        assertTrue(tip.startsWith("<html>Save content to<br>"), tip);
        assertTrue(tip.endsWith("</html>"), tip);
        String pathLine = tip.substring("<html>Save content to<br>".length(), tip.length() - "</html>".length());
        assertTrue(pathLine.length() <= AssistantMessageSaver.TOOLTIP_PATH_CHARS, pathLine);
        assertTrue(pathLine.contains("..."), pathLine);
    }

    @Test
    void saveTooltipShortensHomeDirectory() {
        String home = System.getProperty("user.home", "");
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        String marker = windows ? "%USERPROFILE%" : "~";
        assertEquals(marker, AssistantMessageSaver.shortenHome(home));
        assertEquals(marker + "/docs", AssistantMessageSaver.shortenHome(home + "/docs"));
        assertEquals("/other/docs", AssistantMessageSaver.shortenHome("/other/docs"));
        assertEquals(home + "2/docs", AssistantMessageSaver.shortenHome(home + "2/docs"));
        if (!home.isEmpty()) {
            assertTrue(AssistantMessageSaver.saveTooltip(home + "/docs").contains(marker + "/docs"));
        }
    }

    @Test
    void ensureScratchpadCreatesDirectoryAndEmptyFileWhenMissing() throws IOException {
        Path dir = tempDir.resolve("nested/notes");

        Path file = AssistantMessageSaver.ensureScratchpad(dir);

        assertEquals(dir.resolve(AssistantMessageSaver.SCRATCHPAD_NAME), file);
        assertTrue(Files.isRegularFile(file));
        assertEquals("", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void ensureScratchpadPreservesExistingContent() throws IOException {
        Path existing = tempDir.resolve(AssistantMessageSaver.SCRATCHPAD_NAME);
        Files.writeString(existing, "line 1\nline 2\n", StandardCharsets.UTF_8);

        Path file = AssistantMessageSaver.ensureScratchpad(tempDir);

        assertEquals(existing, file);
        assertEquals("line 1\nline 2\n", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void ensureScratchpadRejectsNullOrDirectoryCollision() throws IOException {
        assertThrows(IOException.class, () -> AssistantMessageSaver.ensureScratchpad(null));
        Files.createDirectories(tempDir.resolve(AssistantMessageSaver.SCRATCHPAD_NAME));
        assertThrows(IOException.class, () -> AssistantMessageSaver.ensureScratchpad(tempDir));
    }

    @Test
    void scratchpadTooltipShowsScratchpadHeadingAndDirectory() {
        assertEquals("<html>Open scratchpad.txt<br>/tmp/notes</html>",
                AssistantMessageSaver.scratchpadTooltip("/tmp/notes"));
    }
}
