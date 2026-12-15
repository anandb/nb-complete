package github.anandb.netbeans.support;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.nullValue;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import java.util.List;

import github.anandb.netbeans.support.ToolCallDiffParser.DiffPair;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exhaustive tests for ToolCallDiffParser covering all input formats,
 * edge cases, and failure modes.
 */
class ToolCallDiffParserTest {

    // ========================================================
    // parseUnifiedDiff
    // ========================================================

    @Test
    void parseUnifiedDiff_null() {
        assertTrue(ToolCallDiffParser.parseUnifiedDiff(null).isEmpty());
    }

    @Test
    void parseUnifiedDiff_empty() {
        assertTrue(ToolCallDiffParser.parseUnifiedDiff("").isEmpty());
    }

    @Test
    void parseUnifiedDiff_singleHunk() {
        String diff = "@@ -1,3 +1,4 @@\n a\n-b\n+c\n d\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertNotNull(dps);
        assertEquals("a\nb\nd", dps.get(0).oldContent());
        assertEquals("a\nc\nd", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_additionsOnly() {
        String diff = "@@ -1,0 +1,2 @@\n+a\n+b\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertNotNull(dps);
        assertEquals("", dps.get(0).oldContent());
        assertEquals("a\nb", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_deletionsOnly() {
        String diff = "@@ -1,2 +0,0 @@\n-a\n-b\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertNotNull(dps);
        assertEquals("a\nb", dps.get(0).oldContent());
        assertEquals("", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_multipleHunks() {
        String diff = "@@ -1,2 +1,2 @@\n a\n-b\n+c\n@@ -5,3 +5,4 @@\n x\n-y\n+z\n w\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertEquals(2, dps.size());
        assertEquals("a\nb", dps.get(0).oldContent());
        assertEquals("a\nc", dps.get(0).newContent());
        assertEquals("x\ny\nw", dps.get(1).oldContent());
        assertEquals("x\nz\nw", dps.get(1).newContent());
    }

    @Test
    void parseUnifiedDiff_withGitHeaders() {
        String diff = "--- a/file.java\n+++ b/file.java\n@@ -1,3 +1,4 @@\n a\n-b\n+c\n d\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertNotNull(dps);
        assertEquals("a\nb\nd", dps.get(0).oldContent());
        assertEquals("a\nc\nd", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_gitIndexStyle() {
        // Full git-style unified diff emitted by edit tools (Index: + === + ---/+++),
        // as seen in real session/request_permission messages. Includes a non-ASCII
        // em-dash in an added line to guard against encoding/parsing regressions.
        String diff = "Index: /proj/src/ui/MiniAssistantDialog.java\n"
            + "===================================================================\n"
            + "--- /proj/src/ui/MiniAssistantDialog.java\n"
            + "+++ /proj/src/ui/MiniAssistantDialog.java\n"
            + "@@ -815,10 +815,11 @@\n"
            + "             gb.setConstraints(c, gbc);\n"
            + "-            if (c instanceof RoundedPanel) {\n"
            + "-                ((JPanel) c).setBorder(BorderFactory.createEmptyBorder());\n"
            + "+            if (c instanceof RoundedPanel rp) {\n"
            + "+                rp.setDropShadow(false); // compact mini view \u2014 no bubble shadow\n"
            + "+                rp.setBorder(BorderFactory.createEmptyBorder());\n"
            + "             }\n"
            + "         }\n"
            + "     }\n"
            + " }\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertNotNull(dps);
        assertEquals(1, dps.size());
        assertTrue(dps.get(0).oldContent().contains("if (c instanceof RoundedPanel) {"));
        assertTrue(dps.get(0).newContent().contains("if (c instanceof RoundedPanel rp) {"));
        // UTF-8 content (e.g. an em-dash in an added line) must be preserved verbatim.
        assertTrue(dps.get(0).newContent().contains("\u2014"));
        assertFalse(dps.get(0).oldContent().equals(dps.get(0).newContent()));
    }

    @Test
    void parseUnifiedDiff_noHunkHeader() {
        String diff = " a\n-b\n+c\n";
        assertTrue(ToolCallDiffParser.parseUnifiedDiff(diff).isEmpty());
    }

    @Test
    void parseUnifiedDiff_contextOnly_noChanges() {
        // Context lines only, no + or - → returns DiffPair with equal content
        String diff = "@@ -1,2 +1,2 @@\n a\n b\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertFalse(dps.isEmpty());
        assertEquals("a\nb", dps.get(0).oldContent());
        assertEquals("a\nb", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_trailingNewline() {
        String diff = "@@ -1,1 +1,1 @@\n-old\n+new\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertFalse(dps.isEmpty());
        assertEquals("old", dps.get(0).oldContent());
        assertEquals("new", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_contentBeforeHunk() {
        String diff = "some header\n@@ -1,1 +1,2 @@\n a\n+b\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertFalse(dps.isEmpty());
        assertEquals("a", dps.get(0).oldContent());
        assertEquals("a\nb", dps.get(0).newContent());
    }

    @Test
    void parseUnifiedDiff_emptyLinesInHunk() {
        String diff = "@@ -1,2 +1,2 @@\n a\n-\n+\n";
        List<DiffPair> dps = ToolCallDiffParser.parseUnifiedDiff(diff);
        assertFalse(dps.isEmpty());
        assertEquals("a\n", dps.get(0).oldContent());
        assertEquals("a\n", dps.get(0).newContent());
    }

    // ========================================================
    // extractFilePath
    // ========================================================

    @Test
    void extractFilePath_fromArgsFilePath() {
        var tc = toJsonNode(obj("args", obj("filePath", "/src/main.java")));
        assertEquals("/src/main.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromArgsFilePathWithUnderscore() {
        var tc = toJsonNode(obj("args", obj("file_path", "/src/main.java")));
        assertEquals("/src/main.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromArgsPath() {
        var tc = toJsonNode(obj("args", obj("path", "/src/main.java")));
        assertEquals("/src/main.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromRawInput() {
        var tc = toJsonNode(obj("rawInput", obj("filePath", "/src/util.java")));
        assertEquals("/src/util.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromContentBlockPath() {
        var block = obj("type", "diff").put("path", "/home/anand/.cursor/cli-config.json");
        var tc = toJsonNode(obj("content", arr(block))
                .put("title", "Write /home/anand/.cursor/cli-config.json"));
        assertEquals("/home/anand/.cursor/cli-config.json", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromAcpLocation() {
        var tc = toJsonNode(obj("locations", arr(
                obj("path", "/workspace/src/Main.java").put("line", 12))));
        assertEquals("/workspace/src/Main.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_ambiguousAcpLocationsDoNotMisattributeFile() {
        var tc = toJsonNode(obj("locations", arr(
                obj("path", "/workspace/src/First.java"),
                obj("path", "/workspace/src/Second.java"))));
        assertNull(ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_argsTakesPriority() {
        var tc = toJsonNode(obj()
                .put("args", obj("filePath", "/from/args.java"))
                .put("rawInput", obj("filePath", "/from/raw.java")));
        assertEquals("/from/args.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromTitleWithSlash() {
        var tc = toJsonNode(obj("title", "/home/project/src/Main.java"));
        assertEquals("/home/project/src/Main.java", ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_fromTitleWithDotOnly_noPathSeparator() {
        // Title with a dot but no path separator is not a valid file path
        var tc = toJsonNode(obj("title", "Main.java"));
        assertNull(ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_nullWhenNotFound() {
        var tc = toJsonNode(obj("name", "write_file"));
        assertNull(ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_titleWithoutSlashOrDot() {
        var tc = toJsonNode(obj("title", "Edit file"));
        assertNull(ToolCallDiffParser.extractFilePath(tc));
    }

    @Test
    void extractFilePath_emptyArgsFilePath() {
        var tc = toJsonNode(obj("args", obj("filePath", "")));
        assertNull(ToolCallDiffParser.extractFilePath(tc));
    }

    // ========================================================
    // parse — null / empty inputs
    // ========================================================

    @Test
    void parse_null() {
        assertTrue(ToolCallDiffParser.parse(null).isEmpty());
    }

    @Test
    void parse_emptyObject() {
        assertTrue(ToolCallDiffParser.parse(toJsonNode(obj())).isEmpty());
    }

    // ========================================================
    // parse — args.oldString / newString
    // ========================================================

    @Test
    void parse_oldStringNewString_modified() {
        var tc = toJsonNode(obj("args", obj()
                .put("filePath", "/src/Main.java")
                .put("oldString", "foo")
                .put("newString", "bar")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/src/Main.java", result.get(0).filePath());
        assertEquals("foo", result.get(0).oldContent());
        assertEquals("bar", result.get(0).newContent());
        assertEquals('M', result.get(0).status());
    }

    @Test
    void parse_oldStringNewString_added() {
        var tc = toJsonNode(obj("args", obj()
                .put("filePath", "/src/New.java")
                .put("oldString", "")
                .put("newString", "class New {}")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals('A', result.get(0).status());
    }

    @Test
    void parse_oldStringNewString_deleted() {
        var tc = toJsonNode(obj("args", obj()
                .put("filePath", "/src/Old.java")
                .put("oldString", "class Old {}")
                .put("newString", "")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals('D', result.get(0).status());
    }

    @Test
    void parse_argumentsVariant() {
        var tc = toJsonNode(obj("arguments", obj()
                .put("filePath", "/src/App.java")
                .put("oldString", "old")
                .put("newString", "new")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/src/App.java", result.get(0).filePath());
        assertEquals('M', result.get(0).status());
    }

    @Test
    void parse_oldStringNewString_identical() {
        // Identical old and new content produces no change — filtered out
        var tc = toJsonNode(obj("args", obj()
                .put("filePath", "/src/Main.java")
                .put("oldString", "unchanged")
                .put("newString", "unchanged")));
        assertTrue(ToolCallDiffParser.parse(tc).isEmpty());
    }

    // ========================================================
    // parse — rawInput.before/after (goose edit tool)
    // ========================================================

    @Test
    void parse_rawInputBeforeAfter() {
        var ri = obj()
                .put("path", "/home/proj/CHANGELOG.md")
                .put("before", "old line")
                .put("after", "new line");
        var tc = toJsonNode(obj()
                .put("kind", "other")
                .put("title", "edit \u00b7 /home/proj/CHANGELOG.md")
                .put("rawInput", ri));

        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/home/proj/CHANGELOG.md", result.get(0).filePath());
        assertEquals("old line", result.get(0).oldContent());
        assertEquals("new line", result.get(0).newContent());
        assertEquals('M', result.get(0).status());
    }

    @Test
    void parse_rawInputBeforeAfter_emptyBeforeIsAnAddition() {
        var tc = toJsonNode(obj("rawInput", obj()
                .put("path", "/src/New.java")
                .put("before", "")
                .put("after", "class New {}")));

        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals('A', result.get(0).status());
    }

    @Test
    void parse_rawInputBeforeAfter_identicalIsDropped() {
        var tc = toJsonNode(obj("rawInput", obj()
                .put("path", "/src/Same.java")
                .put("before", "same")
                .put("after", "same")));
        assertTrue(ToolCallDiffParser.parse(tc).isEmpty());
    }

    @Test
    void parse_argsBeforeAfter() {
        var tc = toJsonNode(obj("args", obj("path", "/src/Args.java").put("before", "a").put("after", "b")));

        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/src/Args.java", result.get(0).filePath());
    }

    @Test
    void extractFilePath_fromRawInputPath() {
        var tc = toJsonNode(obj("rawInput", obj("path", "/src/Bare.java")));
        assertEquals("/src/Bare.java", ToolCallDiffParser.extractFilePath(tc));
    }

    /** Copilot's edit tool sends rawInput.fileName plus a git-style diff, no content[]. */
    @Test
    void parse_copilotFileNameAndGitDiff() {
        String diff = "diff --git a/src/Edit.java b/src/Edit.java\n"
                + "index 111..222 100644\n"
                + "--- a/src/Edit.java\n"
                + "+++ b/src/Edit.java\n"
                + "@@ -1,2 +1,2 @@\n"
                + " keep\n"
                + "-old\n"
                + "+new\n";
        var tc = toJsonNode(obj("kind", "edit")
                .put("rawInput", obj("fileName", "/workspace/src/Edit.java").put("diff", diff)));

        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/workspace/src/Edit.java", result.get(0).filePath());
        assertEquals("keep\nold", result.get(0).oldContent());
        assertEquals("keep\nnew", result.get(0).newContent());
        assertEquals('M', result.get(0).status());
    }

    // ========================================================
    // parse — rawInput.diff
    // ========================================================

    @Test
    void parse_rawInputDiff() {
        String diff = "@@ -1,1 +1,2 @@\n-old\n+new\n+extra\n";
        var tc = toJsonNode(obj("rawInput", obj("diff", diff)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("old", result.get(0).oldContent());
        assertEquals("new\nextra", result.get(0).newContent());
        assertEquals('M', result.get(0).status());
    }

    @Test
    void parse_rawInputDiff_withFilePath() {
        String diff = "@@ -1,1 +1,1 @@\n-a\n+b\n";
        var tc = toJsonNode(obj("rawInput", obj("filePath", "/src/Edit.java").put("diff", diff)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/src/Edit.java", result.get(0).filePath());
    }

    @Test
    void parse_rawInputDiff_withAcpLocation() {
        String diff = "@@ -1,1 +1,1 @@\n-old\n+new\n";
        var tc = toJsonNode(obj()
                .put("rawInput", obj("diff", diff))
                .put("locations", arr(obj("path", "/workspace/src/Edit.java").put("line", 12))));

        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/workspace/src/Edit.java", result.get(0).filePath());
    }

    @Test
    void parse_rawInputDiff_emptyDiff() {
        var tc = toJsonNode(obj("rawInput", obj("diff", "")));
        assertTrue(ToolCallDiffParser.parse(tc).isEmpty());
    }

    @Test
    void parse_rawInputDiff_malformed() {
        var tc = toJsonNode(obj("rawInput", obj("diff", "not a diff")));
        assertTrue(ToolCallDiffParser.parse(tc).isEmpty());
    }

    @Test
    void parse_rawInputDiff_overriddenByOldString() {
        String diff = "@@ -1,1 +1,1 @@\n-x\n+y\n";
        var tc = toJsonNode(obj()
                .put("args", obj("oldString", "alpha").put("newString", "beta"))
                .put("rawInput", obj("diff", diff)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("alpha", result.get(0).oldContent());
        assertEquals("beta", result.get(0).newContent());
    }

    // ========================================================
    // parse — content[] blocks
    // ========================================================

    @Test
    void parse_contentDiff_oldTextNewText() {
        var block = obj("type", "diff").put("oldText", "original").put("newText", "updated");
        var tc = toJsonNode(obj("content", arr(block)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("original", result.get(0).oldContent());
        assertEquals("updated", result.get(0).newContent());
    }

    @Test
    void parse_contentDiff_patch() {
        String patch = "@@ -1,1 +1,1 @@\n-old\n+new\n";
        var tc = toJsonNode(obj("content", arr(obj("type", "diff").put("patch", patch))));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("old", result.get(0).oldContent());
        assertEquals("new", result.get(0).newContent());
    }

    @Test
    void parse_contentDiff_textField() {
        String patch = "@@ -1,1 +1,1 @@\n-foo\n+bar\n";
        var tc = toJsonNode(obj("content", arr(obj("type", "diff").put("text", patch))));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("foo", result.get(0).oldContent());
        assertEquals("bar", result.get(0).newContent());
    }

    @Test
    void parse_contentText_ignored() {
        var tc = toJsonNode(obj("content", arr(obj("type", "text").put("text", "just some text"))));
        assertTrue(ToolCallDiffParser.parse(tc).isEmpty());
    }

    @Test
    void parse_contentMultipleDiffBlocks() {
        var b1 = obj("type", "diff").put("oldText", "v1").put("newText", "v2");
        var b2 = obj("type", "diff").put("oldText", "a").put("newText", "b");
        var tc = toJsonNode(obj("content", arr(b1, b2)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(2, result.size());
        assertEquals("v1", result.get(0).oldContent());
        assertEquals("a", result.get(1).oldContent());
    }

    @Test
    void parse_contentDiff_oldTextNewTextWithNulls() {
        var block = obj("type", "diff").put("oldText", "").put("newText", "content");
        var tc = toJsonNode(obj("content", arr(block)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals('A', result.get(0).status());
    }

    @Test
    void parse_contentDiff_jsonNullOldText_isNewFile() {
        var block = obj()
                .put("type", "diff")
                .put("path", "/home/anand/.cursor/cli-config.json")
                .put("newText", "{\n  \"version\": 1\n}\n")
                .put("oldText", nullValue());
        var tc = toJsonNode(obj()
                .put("content", arr(block))
                .put("kind", "edit")
                .put("title", "Write /home/anand/.cursor/cli-config.json"));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/home/anand/.cursor/cli-config.json", result.get(0).filePath());
        assertEquals("", result.get(0).oldContent());
        assertEquals("{\n  \"version\": 1\n}\n", result.get(0).newContent());
        assertEquals('A', result.get(0).status());
    }

    // ========================================================
    // parse — old-style write (args.filePath + content)
    // ========================================================

    @Test
    void parse_oldStyleWrite_content() {
        var tc = toJsonNode(obj("args", obj("filePath", "/src/NewFile.java").put("content", "class New {}")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/src/NewFile.java", result.get(0).filePath());
        assertEquals("", result.get(0).oldContent());
        assertEquals("class New {}", result.get(0).newContent());
        assertEquals('A', result.get(0).status());
    }

    @Test
    void parse_oldStyleWrite_text() {
        var tc = toJsonNode(obj("args", obj("filePath", "/src/Notes.md").put("text", "hello")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("hello", result.get(0).newContent());
        assertEquals('A', result.get(0).status());
    }

    @Test
    void parse_oldStyleWrite_noContent() {
        var tc = toJsonNode(obj("args", obj("filePath", "/src/Empty.java")));
        assertTrue(ToolCallDiffParser.parse(tc).isEmpty());
    }

    @Test
    void parse_oldStyleWrite_overriddenByOldString() {
        var tc = toJsonNode(obj("args", obj()
                .put("filePath", "/src/Foo.java")
                .put("oldString", "before")
                .put("newString", "after")
                .put("content", "this should be ignored")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("before", result.get(0).oldContent());
        assertEquals("after", result.get(0).newContent());
    }

    // ========================================================
    // parse — content[] combined with other formats
    // ========================================================

    @Test
    void parse_oldStringPlusContentDiff() {
        var tc = toJsonNode(obj()
                .put("args", obj("filePath", "/src/A.java").put("oldString", "a").put("newString", "b"))
                .put("content", arr(obj("type", "diff").put("oldText", "x").put("newText", "y"))));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(2, result.size());
        assertEquals("/src/A.java", result.get(0).filePath());
    }

    @Test
    void parse_duplicateDiffs_areDeduplicated() {
        var tc = toJsonNode(obj()
                .put("args", obj("filePath", "/src/A.java").put("oldString", "a").put("newString", "b"))
                .put("content", arr(obj("type", "diff").put("oldText", "a").put("newText", "b"))));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("/src/A.java", result.get(0).filePath());
    }

    // ========================================================
    // parse — no file path fallback
    // ========================================================

    @Test
    void parse_noFilePath_fallbackToUnknown() {
        var tc = toJsonNode(obj("args", obj("oldString", "a").put("newString", "b")));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("unknown", result.get(0).filePath());
    }

    @Test
    void parse_rawInputDiff_noFilePath() {
        String diff = "@@ -1,1 +1,1 @@\n-x\n+y\n";
        var tc = toJsonNode(obj("rawInput", obj("diff", diff)));
        List<FileChange> result = ToolCallDiffParser.parse(tc);
        assertEquals(1, result.size());
        assertEquals("unknown", result.get(0).filePath());
    }

    // ========================================================
    // FileChange record
    // ========================================================

    @Test
    void fileChange_constructorAndAccessors() {
        FileChange fc = new FileChange("pom.xml", "<old/>", "<new/>", 'M');
        assertEquals("pom.xml", fc.filePath());
        assertEquals("<old/>", fc.oldContent());
        assertEquals("<new/>", fc.newContent());
        assertEquals('M', fc.status());
    }
}
