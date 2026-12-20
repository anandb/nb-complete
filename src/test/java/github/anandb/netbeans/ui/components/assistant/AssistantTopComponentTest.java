package github.anandb.netbeans.ui.components.assistant;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.support.ToolContextExtractor;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for ToolContextExtractor: truncateCommand and extractToolContext.
 */
class AssistantTopComponentTest {

    // -----------------------------------------------------------------------
    // truncateCommand
    // -----------------------------------------------------------------------

    @Test
    void testTruncateCommandNull() {
        assertNull(ToolContextExtractor.truncateCommand(null, 80));
    }

    @Test
    void testTruncateCommandEmpty() {
        assertEquals("", ToolContextExtractor.truncateCommand("", 80));
    }

    @Test
    void testTruncateCommandShort() {
        String cmd = "ls -la";
        assertSame(cmd, ToolContextExtractor.truncateCommand(cmd, 80));
    }

    @Test
    void testTruncateCommandAtBoundary() {
        String cmd = "a".repeat(80);
        assertEquals(cmd, ToolContextExtractor.truncateCommand(cmd, 80));
    }

    @Test
    void testTruncateCommandJustOverBoundary() {
        // 81 chars → first 77 chars + "..."
        String cmd = "a".repeat(81);
        String result = ToolContextExtractor.truncateCommand(cmd, 80);
        assertEquals(80, result.length());
        assertTrue(result.endsWith("..."));
        assertEquals(cmd.substring(0, 77), result.substring(0, 77));
    }

    @Test
    void testTruncateCommandLong() {
        String cmd = "a".repeat(100);
        String result = ToolContextExtractor.truncateCommand(cmd, 80);
        assertEquals(80, result.length());
        assertTrue(result.endsWith("..."));
        assertEquals(cmd.substring(0, 77), result.substring(0, 77));
    }

    @Test
    void testTruncateCommandWithSpecialChars() {
        String cmd = "echo 'hello world' | grep hello && npm test -- --coverage";
        assertEquals(cmd, ToolContextExtractor.truncateCommand(cmd, 80));
    }

    // -----------------------------------------------------------------------
    // extractToolContext
    // -----------------------------------------------------------------------

    @Test
    void testExtractContextNullArgs() {
        // toolCall with no "args" or "arguments" key
        JsonNode tc = toJsonNode(obj());
        assertNull(ToolContextExtractor.extractToolContext(tc));
    }

    @Test
    void testExtractContextNonObjectArgs() {
        JsonNode tc = toJsonNode(obj("args", arr()));
        assertNull(ToolContextExtractor.extractToolContext(tc));
    }

    @Test
    void testExtractContextFilePath() {
        JsonNode tc = toJsonNode(obj("args", obj("filePath", "/home/user/project/src/main/java/Test.java")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/user/project/src/main/java/Test.java", result);
    }

    @Test
    void testExtractContextFilePathUnderscore() {
        JsonNode tc = toJsonNode(obj("args", obj("file_path", "/home/user/data.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/user/data.txt", result);
    }

    @Test
    void testExtractContextPath() {
        JsonNode tc = toJsonNode(obj("args", obj("path", "/some/directory")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/some/directory", result);
    }

    @Test
    void testExtractContextCommand() {
        JsonNode tc = toJsonNode(obj("args", obj("command", "npm test -- --coverage")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("npm test -- --coverage", result);
    }

    @Test
    void testExtractContextUrl() {
        JsonNode tc = toJsonNode(obj("args", obj("url", "https://example.com/api")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("https://example.com/api", result);
    }

    @Test
    void testExtractContextUri() {
        JsonNode tc = toJsonNode(obj("args", obj("uri", "file:///tmp/test")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("file:///tmp/test", result);
    }

    @Test
    void testExtractContextFilePathTakesPrecedenceOverCommand() {
        JsonNode tc = toJsonNode(obj("args", obj("filePath", "/path/to/file.java").put("command", "rm -rf /")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/path/to/file.java", result);
    }

    @Test
    void testExtractContextFilePathTakesPrecedenceOverUrl() {
        JsonNode tc = toJsonNode(obj("args", obj("filePath", "/important/file.txt").put("url", "https://example.com")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/important/file.txt", result);
    }

    @Test
    void testExtractContextFallbackToStringField() {
        JsonNode tc = toJsonNode(obj("args", obj("query", "find all java files").put("count", 42)));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("query: find all java files", result);
    }

    @Test
    void testExtractContextFallbackSkipsShortStrings() {
        // Values ≤ 5 chars should be skipped in fallback
        JsonNode tc = toJsonNode(obj("args", obj("short", "abc").put("longEnough", "abcdef")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("longEnough: abcdef", result);
    }

    @Test
    void testExtractContextFallbackSkipsLongStrings() {
        // Values ≥ 120 chars should be skipped in fallback
        String longVal = "a".repeat(120);
        JsonNode tc = toJsonNode(obj("args", obj("tooLong", longVal).put("ok", "reasonable value")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("ok: reasonable value", result);
    }

    @Test
    void testExtractContextNoStringFieldsReturnsNull() {
        JsonNode tc = toJsonNode(obj("args", obj("count", 42).put("flag", true)));
        assertNull(ToolContextExtractor.extractToolContext(tc));
    }

    @Test
    void testExtractContextArgumentsFallbackKey() {
        // Should handle "arguments" key as alternative to "args"
        JsonNode tc = toJsonNode(obj("arguments", obj("filePath", "/alt/path.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/alt/path.txt", result);
    }

    @Test
    void testExtractContextTruncatesLongFilePath() {
        String longPath = "/a/" + "x".repeat(70);
        JsonNode tc = toJsonNode(obj("args", obj("filePath", longPath)));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals(longPath, result);
    }

    @Test
    void testExtractContextTruncatesLongCommand() {
        String longCmd = "tool " + "a".repeat(80);
        JsonNode tc = toJsonNode(obj("args", obj("command", longCmd)));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertTrue(result.length() <= 80, "Truncated command should be ≤ 80 chars");
        assertTrue(result.endsWith("..."), "Truncated command should end with ellipsis");
    }

    @Test
    void testExtractContextArgsWithUnknownKeyUsesFallback() {
        // "args" present but object has only non-standard keys
        JsonNode tc = toJsonNode(obj("args", obj("content", "some meaningful text here")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("content: some meaningful text here", result);
    }

    // -----------------------------------------------------------------------
    // extractToolContext — ACP permission format (rawInput, locations, patterns)
    // -----------------------------------------------------------------------

    @Test
    void testExtractContextRawInputFilePath() {
        // ACP format: rawInput with camelCase filePath
        JsonNode tc = toJsonNode(obj("rawInput", obj("filePath", "/home/user/project/src/main.java")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/user/project/src/main.java", result);
    }

    @Test
    void testExtractContextContentBlockPath() {
        JsonNode tc = toJsonNode(obj("content", arr(
                obj("type", "diff").put("path", "/home/anand/.cursor/cli-config.json"))));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/anand/.cursor/cli-config.json", result);
    }

    @Test
    void testExtractContextRawInputLowercaseFilepath() {
        // ACP format: rawInput with lowercase filepath (used by write/edit tools)
        JsonNode tc = toJsonNode(obj("rawInput", obj("filepath", "/home/user/output.log")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/user/output.log", result);
    }

    @Test
    void testExtractContextRawInputSnakeCaseFilePath() {
        // ACP format: rawInput with snake_case file_path
        JsonNode tc = toJsonNode(obj("rawInput", obj("file_path", "/home/user/data.csv")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/user/data.csv", result);
    }

    @Test
    void testExtractContextRawInputFilePathTakesPrecedenceOverLowercase() {
        // CamelCase filePath should take precedence over lowercase filepath
        JsonNode tc = toJsonNode(obj("rawInput", obj("filePath", "/primary/path.txt")
                .put("filepath", "/secondary/path.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/primary/path.txt", result);
    }

    @Test
    void testExtractContextRawInputPath() {
        // ACP format: rawInput with path key
        JsonNode tc = toJsonNode(obj("rawInput", obj("path", "/some/directory")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/some/directory", result);
    }

    @Test
    void testExtractContextRawInputCommand() {
        // ACP format: rawInput with command
        JsonNode tc = toJsonNode(obj("rawInput", obj("command", "ls -la /home/user")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("ls -la /home/user", result);
    }

    @Test
    void testExtractContextRawInputUrl() {
        // ACP format: rawInput with url
        JsonNode tc = toJsonNode(obj("rawInput", obj("url", "https://example.com/api")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("https://example.com/api", result);
    }

    @Test
    void testExtractContextRawInputUri() {
        // ACP format: rawInput with uri
        JsonNode tc = toJsonNode(obj("rawInput", obj("uri", "file:///tmp/test")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("file:///tmp/test", result);
    }

    @Test
    void testExtractContextRawInputFallbackToStringField() {
        // ACP format: rawInput with non-standard string field
        JsonNode tc = toJsonNode(obj("rawInput", obj("query", "find all java files").put("count", 42)));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("query: find all java files", result);
    }

    @Test
    void testExtractContextRawInputEmptyFallsThroughToLocations() {
        // Empty rawInput should fall through to locations array
        JsonNode tc = toJsonNode(obj()
                .put("rawInput", obj())
                .put("locations", arr(obj("path", "/from/locations/file.txt"))));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/from/locations/file.txt", result);
    }

    @Test
    void testExtractContextRawInputEmptyFallsThroughToPatterns() {
        // Empty rawInput with no locations should fall through to patterns
        JsonNode tc = toJsonNode(obj()
                .put("rawInput", obj())
                .put("patterns", arr("/from/patterns/path.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/from/patterns/path.txt", result);
    }

    @Test
    void testExtractContextLocationsOnly() {
        // ACP format: only locations array (no rawInput)
        JsonNode tc = toJsonNode(obj("locations", arr(obj("path", "/location/path.txt"))));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/location/path.txt", result);
    }

    @Test
    void testExtractContextLocationsMultiplePathsUsesFirst() {
        // Multiple locations, should use first entry
        JsonNode tc = toJsonNode(obj("locations", arr(
                obj("path", "/first/path.txt"),
                obj("path", "/second/path.txt"))));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/first/path.txt", result);
    }

    @Test
    void testExtractContextPatternsOnly() {
        // ACP format: only patterns array (no rawInput, no locations)
        JsonNode tc = toJsonNode(obj("patterns", arr("/home/user/from/patterns.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/home/user/from/patterns.txt", result);
    }

    @Test
    void testExtractContextPatternsCommandLooksLikePath() {
        // Pattern with slash is treated as path
        JsonNode tc = toJsonNode(obj("patterns", arr("npm run build")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("npm run build", result);
    }

    @Test
    void testExtractContextPatternsNoSlashTreatedAsCommand() {
        // Pattern without slash is treated as command
        JsonNode tc = toJsonNode(obj("patterns", arr("ls")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("ls", result);
    }

    @Test
    void testExtractContextRawInputTakesPrecedenceOverLocations() {
        // rawInput should be checked before locations
        JsonNode tc = toJsonNode(obj()
                .put("rawInput", obj("filePath", "/from/rawInput/file.txt"))
                .put("locations", arr(obj("path", "/from/locations/file.txt"))));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/from/rawInput/file.txt", result);
    }

    @Test
    void testExtractContextRawInputTakesPrecedenceOverPatterns() {
        // rawInput should be checked before patterns
        JsonNode tc = toJsonNode(obj()
                .put("rawInput", obj("filePath", "/from/rawInput/file.txt"))
                .put("patterns", arr("/from/patterns/file.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/from/rawInput/file.txt", result);
    }

    @Test
    void testExtractContextNoArgsNoRawInputNoLocationsNoPatterns() {
        // No context available at all
        JsonNode tc = toJsonNode(obj());
        assertNull(ToolContextExtractor.extractToolContext(tc));
    }

    @Test
    void testExtractContextLocationsEmptyArray() {
        // Empty locations array should not match
        JsonNode tc = toJsonNode(obj("locations", arr()));
        assertNull(ToolContextExtractor.extractToolContext(tc));
    }

    @Test
    void testExtractContextPatternsEmptyArray() {
        // Empty patterns array should not match
        JsonNode tc = toJsonNode(obj("patterns", arr()));
        assertNull(ToolContextExtractor.extractToolContext(tc));
    }

    @Test
    void testExtractContextRawInputAndArgsMixed() {
        // args should take precedence over rawInput when both present
        JsonNode tc = toJsonNode(obj()
                .put("args", obj("filePath", "/from/args/file.txt"))
                .put("rawInput", obj("filePath", "/from/rawInput/file.txt")));
        String result = ToolContextExtractor.extractToolContext(tc);
        assertEquals("/from/args/file.txt", result);
    }
}
