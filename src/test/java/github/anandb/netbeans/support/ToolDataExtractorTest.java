package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.pattern.EditorContextSelectionPattern;
import github.anandb.netbeans.model.ModelRecords.MessageClassification;
import github.anandb.netbeans.model.SessionUpdate;
import org.junit.jupiter.api.Test;

import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolDataExtractorTest {

    private static final JsonMapper MAPPER = MapperSupplier.get();

    /** Wraps a tool-call status string as the JsonNode the wire record carries. */
    private static JsonNode text(String value) {
        return value == null ? null : toJsonNode(val(value));
    }

    @Test
    void testStripMetadataRemovesComments() {
        String result = ToolDataExtractor.stripMetadata("hello <!-- comment --> world");
        assertEquals("hello  world", result);
    }

    @Test
    void testStripMetadataRemovesMultilineComments() {
        String result = ToolDataExtractor.stripMetadata("before <!-- line1\nline2\nline3 --> after");
        assertEquals("before  after", result);
    }

    @Test
    void testStripMetadataRemovesMetadataTags() {
        String result = ToolDataExtractor.stripMetadata("text <metadata>some meta</metadata> end");
        assertEquals("text  end", result);
    }

    @Test
    void testStripMetadataRemovesBothTypes() {
        String result = ToolDataExtractor.stripMetadata(
            "a <!-- comment --> b <metadata>data</metadata> c"
        );
        assertEquals("a  b  c", result);
    }

    @Test
    void testStripMetadataWithNoMetadata() {
        String result = ToolDataExtractor.stripMetadata("clean text no tags");
        assertEquals("clean text no tags", result);
    }

    @Test
    void testStripMetadataWithEmptyString() {
        String result = ToolDataExtractor.stripMetadata("");
        assertEquals("", result);
    }

    @Test
    void testStripMetadataWithNullString() {
        String result = ToolDataExtractor.stripMetadata(null);
        assertNull(result);
    }

    @Test
    void testStripMetadataWithOnlyWhitespace() {
        String result = ToolDataExtractor.stripMetadata("   ");
        assertEquals("   ", result);
    }

    @Test
    void testStripMetadataWithNestedMetadata() {
        String result = ToolDataExtractor.stripMetadata(
            "<metadata><!-- inner comment --></metadata>"
        );
        assertEquals("", result);
    }

    @Test
    void testStripSystemBlocksRemovesReminder() {
        String result = ToolDataExtractor.stripSystemBlocks(
            "hello\n<system-reminder>\nbe nice\n</system-reminder>\nworld");
        assertEquals("hello\n\nworld", result);
    }

    @Test
    void testStripSystemBlocksKeepsNoticeWithAttributes() {
        // Notices are first-class ACP updates and rendered as entries; an inline notice
        // block must not be dropped together with reminders.
        String result = ToolDataExtractor.stripSystemBlocks(
            "hello\n<system-notice id=\"mcp-instructions\">\nserver changed\n</system-notice>\nworld");
        assertEquals("hello\n<system-notice id=\"mcp-instructions\">\nserver changed\n</system-notice>\nworld", result);
    }

    @Test
    void testStripSystemBlocksWithNullString() {
        assertNull(ToolDataExtractor.stripSystemBlocks(null));
    }

    @Test
    void testStripMessageNoiseStripsMetadataAndReminders() {
        String text = "ask <metadata>meta</metadata>\n<system-reminder>reminder</system-reminder>";
        assertEquals("ask \n", ToolDataExtractor.stripMessageNoise(text));
    }

    @Test
    void testStripMessageNoiseKeepsNotices() {
        assertEquals("ask <system-notice>notice</system-notice>",
                ToolDataExtractor.stripMessageNoise("ask <system-notice>notice</system-notice>"));
    }

    @Test
    void testStripEditorContextInjectedIntoUserPrompt() {
        String text = "<metadata>\n  <purpose>reference</purpose>\n  <file_path>/tmp/Foo.java</file_path>\n"
                + "  <cursor>12</cursor>\n  <selection>6:12</selection>\n</metadata>\n\n"
                + "Selection from `Foo.java`:\n```java\npublic class Foo {}\n```\n\n"
                + "now ?";
        assertEquals("now ?", ToolDataExtractor.stripEditorContext(text));
        assertEquals("now ?", ToolDataExtractor.stripMessageNoise(text));
    }

    @Test
    void testStripEditorContextWithInnerFencesUsesLongFence() {
        String text = "Selection from `Doc.md`:\n````markdown\n# Doc\n```\ninner\n```\n````\n\nnow ?";
        assertEquals("now ?", ToolDataExtractor.stripEditorContext(text));
    }

    @Test
    void testFenceForExceedsLongestBacktickRun() {
        assertEquals("```", EditorContextSelectionPattern.fenceFor("plain `code` text"));
        assertEquals("````", EditorContextSelectionPattern.fenceFor("has ``` inside"));
        assertEquals("`````", EditorContextSelectionPattern.fenceFor("has ```` inside"));
        assertEquals("```", EditorContextSelectionPattern.fenceFor(null));
    }

    @Test
    void testEditorContextOnlyPromptStripsToBlank() {
        String text = "<metadata>\n  <purpose>reference</purpose>\n</metadata>\n\n"
                + "Selection from `Foo.java`:\n```java\nx\n```\n";
        assertTrue(ToolDataExtractor.stripEditorContext(text).isBlank());
    }


    @Test
    void testExtractToolTitleWithSkillContent() {
        String result = ToolDataExtractor.extractToolTitle(
            "skill",
            "<skill_content name=\"test-skill\">some content</skill_content>", null, null
        );
        assertEquals("skill test-skill", result);
    }

    @Test
    void testExtractToolTitleWithPath() {
        String result = ToolDataExtractor.extractToolTitle(
            "path",
            "<path>/some/long/path/here</path> content", null, null
        );
        assertEquals("Tool /some/long/path/here", result);
    }

    @Test
    void testExtractToolTitleWithNullMessageId() {
        String result = ToolDataExtractor.extractToolTitle(
            null,
            "<skill_content name=\"my-skill\">content</skill_content>", null, null
        );
        assertEquals("skill my-skill", result);
    }

    @Test
    void testExtractToolTitleWithColon() {
        String result = ToolDataExtractor.extractToolTitle(
            "tool:subtype",
            "some text here", null, null
        );
        assertEquals("tool ", result);
    }

    @Test
    void testExtractToolTitleWithLongTag() {
        String longTag = "a".repeat(100);
        String result = ToolDataExtractor.extractToolTitle(longTag, "plain text", null, null);
        assertEquals("Tool ", result);
    }

    @Test
    void testExtractToolTitleWithPlainText() {
        String result = ToolDataExtractor.extractToolTitle(
            "tool",
            "just some plain text with no special tags", null, null
        );
        assertEquals("Tool ", result);
    }

    @Test
    void testExtractToolTitleFromRead() {
        String result = ToolDataExtractor.extractToolTitle(
            "read:322",
            "<path>/home/user/ab</path>", null, null
        );
        assertEquals("read /home/user/ab", result);
    }

    @Test
    void testExtractToolTitlePrefersSkillContentOverPath() {
        String result = ToolDataExtractor.extractToolTitle(
            "skill-name",
            "<path>/some/path</path> <skill_content name=\"skill-name\">content</skill_content>",
            null, null
        );
        assertEquals("skill skill-name", result);
    }

    @Test
    void testExtractToolTitleWithKindFallback() {
        String result = ToolDataExtractor.extractToolTitle(
            null, "plain text", new MessageClassification(MessageType.tool_call, "customKind"), updateWithTitle("Hello")
        );
        assertEquals("customKind Hello", result);
    }

    @Test
    void testExtractToolTitleKeepsAPathForTheHeaderToFit() {
        String path = "/home/anand/workspace/nb-complete/src/main/java/github/anandb/netbeans/"
                + "ui/chat/MessageBubble.java";

        String result = ToolDataExtractor.extractToolTitle(
                "tag", "<path>" + path + "</path>", null, null);

        assertTrue(result.contains(path),
                "the display layer elides to its real width; the extractor must not pre-abbreviate");
    }

    @Test
    void testExtractToolTitleCapsAPathologicalIdentifier() {
        String longIdent = "a".repeat(1000);

        String result = ToolDataExtractor.extractToolTitle(
            "tag",
            "<skill_content name=\"" + longIdent + "\">content</skill_content>",
            null, null
        );

        assertTrue(result.length() < 310, "the safety cap still applies: " + result.length());
        assertTrue(result.contains("..."));
    }

    @Test
    void codexGenericEditTitleUsesPathFromDiffContent() throws Exception {
        String path = "/home/project/src/App.java";
        SessionUpdate update = claudeToolCall("Editing files", "edit", "{}",
                "[{\"type\":\"diff\",\"path\":\"" + path + "\"}]");

        String title = ToolDataExtractor.extractToolTitle("edit:call-1", null,
                new MessageClassification(MessageType.tool_call, "edit"), update);

        assertEquals("edit " + path, title);
    }

    @Test
    void claudeEmptyEditIsDetailLess() throws Exception {
        assertTrue(ToolDataExtractor.isDetailLessToolCall(claudeToolCall("Edit", "edit", "{}", null)));
    }

    @Test
    void claudeEditWithoutContentIsDetailLess() throws Exception {
        assertTrue(ToolDataExtractor.isDetailLessToolCall(
                claudeToolCall("Edit", "edit", "{\"replace_all\":false}", null)));
    }

    @Test
    void claudeReadWithPathIsNotDetailLess() throws Exception {
        assertFalse(ToolDataExtractor.isDetailLessToolCall(
                claudeToolCall("Read", "read", "{\"file_path\":\"/tmp/a.java\"}", null)));
    }

    @Test
    void claudeEditWithContentIsNotDetailLess() throws Exception {
        String content = "[{\"type\":\"content\",\"content\":"
                + "{\"type\":\"text\",\"text\":\"+1 -1\"}}]";
        assertFalse(ToolDataExtractor.isDetailLessToolCall(
                claudeToolCall("Edit", "edit", "{}", content)));
    }

    @Test
    void bashCallWithCommandIsNotDetailLess() throws Exception {
        assertFalse(ToolDataExtractor.isDetailLessToolCall(
                claudeToolCall("Bash", "execute", "{\"command\":\"npm build\"}", null)));
    }

    @Test
    void claudeExecutePendingIsDetailLess() throws Exception {
        assertTrue(ToolDataExtractor.isDetailLessToolCall(claudeToolCall("execute", "other", "{}", null)));
    }

    @Test
    void claudeExecuteWithCommandIsNotDetailLess() throws Exception {
        assertFalse(ToolDataExtractor.isDetailLessToolCall(
                claudeToolCall("execute", "other", "{\"command\":\"ls -l\"}", null)));
    }

    @Test
    void descriptiveTitleIsNotDetailLess() throws Exception {
        assertFalse(ToolDataExtractor.isDetailLessToolCall(
                claudeToolCall("Execute the migration", "other", "{}", null)));
    }

    @Test
    void toolCallIdSupportsEveryWireShape() throws Exception {
        assertEquals("a", ToolDataExtractor.extractToolCallId(MAPPER.readTree("{\"toolCallId\":\"a\"}")));
        assertEquals("b", ToolDataExtractor.extractToolCallId(MAPPER.readTree("{\"tool_call_id\":\"b\"}")));
        assertEquals("c", ToolDataExtractor.extractToolCallId(
                MAPPER.readTree("{\"toolCall\":{\"toolCallId\":\"c\"}}")));
        assertEquals("d", ToolDataExtractor.extractToolCallId(
                MAPPER.readTree("{\"toolCall\":{\"id\":\"d\"}}")));
        assertEquals("e", ToolDataExtractor.extractToolCallId(
                MAPPER.readTree("{\"tool_call\":{\"id\":\"e\"}}")));
        assertNull(ToolDataExtractor.extractToolCallId(MAPPER.readTree("{}")));
    }

    @Test
    void classifyRecognizesCleanupMcpThinkAndTitleKinds() {
        assertEquals("context cleanup", ToolDataExtractor.classify(
                MessageType.tool_call, "DCP Statistics", "", "").kind());
        assertEquals("mcp", ToolDataExtractor.classify(
                MessageType.tool_call, "", "", "nb_read_file").kind());
        assertEquals("edit", ToolDataExtractor.classify(
                MessageType.tool_call, "", "", "edit \u00b7 src/Main.java").kind());
        assertEquals("tool", ToolDataExtractor.classify(
                MessageType.tool_call, "", "think", "").kind());
        assertTrue(ToolDataExtractor.isDcpCleanup("DCP Statistics"));
        assertFalse(ToolDataExtractor.isDcpCleanup(null));
    }

    @Test
    void contentTextHandlesTextObjectAndArrays() throws Exception {
        assertNull(ToolDataExtractor.contentText(null));
        assertEquals("plain", ToolDataExtractor.contentText(text("plain")));
        assertEquals("object", ToolDataExtractor.contentText(MAPPER.readTree("{\"text\":\"object\"}")));
        assertEquals("nested-direct", ToolDataExtractor.contentText(MAPPER.readTree(
                "[{\"content\":{\"text\":\"nested-\"}},{\"type\":\"text\",\"text\":\"direct\"}]")));
    }

    @Test
    void compressedContextTitleIsLowercased() {
        assertEquals("context compressed 5 messages", ToolDataExtractor.extractToolTitle(
                "context", "Compressed 5 messages into a summary", null, null));
    }

    @Test
    void toolNameIsTheLastIdentifierFallback() throws Exception {
        SessionUpdate update = claudeToolCall("", "", "{\"tool\":\"search\"}", null);

        assertEquals("x search", ToolDataExtractor.extractToolTitle("x:y", null, null, update));
    }

    @Test
    void acpToolCallNameSuppliesTagWhenKindIsAbsent() throws Exception {
        SessionUpdate update = toolCallWithName("grep", "Search for foo", null, "{}", null);

        assertEquals("grep Search for foo", ToolDataExtractor.extractToolTitle("call_1", null, null, update));
    }

    @Test
    void acpToolCallNameReplacesGenericOtherKind() throws Exception {
        SessionUpdate update = toolCallWithName("web_search", "ACP v2 spec", "other", "{}", null);

        assertEquals("web_search ACP v2 spec", ToolDataExtractor.extractToolTitle(
                "call_1", null, new MessageClassification(MessageType.tool_call, "other"), update));
    }

    @Test
    void acpToolCallNameDoesNotDuplicateWhenTitleIsAbsent() throws Exception {
        SessionUpdate update = toolCallWithName("web_search", "", null, "{}", null);

        assertEquals("web_search ", ToolDataExtractor.extractToolTitle("call_1", null, null, update));
    }

    @Test
    void acpToolCallNameIsUsedAsIdentifierWhenKindIsSpecificAndTitleIsAbsent() throws Exception {
        SessionUpdate update = toolCallWithName("grep", "", "search", "{}", null);

        assertEquals("search grep", ToolDataExtractor.extractToolTitle(
                "call_1", null, new MessageClassification(MessageType.tool_call, "search"), update));
    }

    @Test
    void acpToolCallNameIdentifiesEditToolWhenKindIsAbsent() throws Exception {
        SessionUpdate update = toolCallWithName("edit_file", "", null, "{\"file_path\":\"/tmp/A.java\"}", null);

        assertTrue(ToolDataExtractor.isEditToolCall(update, null));
    }

    @Test
    void detailLessCheckTreatsTitleMatchingToolNameAsBare() throws Exception {
        SessionUpdate update = toolCallWithName("Read File", "Read File", "read", "{}", null);

        assertTrue(ToolDataExtractor.isDetailLessToolCall(update));
    }

    @Test
    void acpToolCallNameClassifiesNbPrefixedToolAsMcp() {
        assertEquals("mcp", ToolDataExtractor.classify(
                MessageType.tool_call, "", null, "Reading Main.java", "nb_read_file").kind());
    }

    private static SessionUpdate toolCallWithName(String name, String title, String kind,
                                                  String rawInput, String content) throws Exception {
        SessionUpdate.UpdateData ud = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.tool_call)
                .name(name)
                .title(title)
                .kind(kind)
                .toolCallId("tc1")
                .messageId("tc1")
                .status(text("pending"))
                .rawInput(rawInput == null ? null : MAPPER.readTree(rawInput))
                .content(content == null ? null : MAPPER.readTree(content))
                .build();
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("s1", ud));
    }

    private static SessionUpdate claudeToolCall(String title, String kind, String rawInput, String content)
            throws Exception {
        SessionUpdate.UpdateData ud = new SessionUpdate.UpdateData(
                MessageType.tool_call,
                title,
                rawInput == null ? null : MAPPER.readTree(rawInput),
                "tc1",
                content == null ? null : MAPPER.readTree(content),
                null, null, null, null,
                text("pending"), kind, "tc1", null, null, null, null, null, null, null, null, null);
        return new SessionUpdate("2.0", "session/update", new SessionUpdate.Params("s1", ud));
    }

    private SessionUpdate updateWithTitle(String title) {
        return new SessionUpdate(title, title, new SessionUpdate.Params(
                title,
                new SessionUpdate.UpdateData(
                        MessageType.plan,
                        title,
                        null,
                        "IDWithNoColon",
                        null,
                        null,
                        null,
                        null,
                        Boolean.TRUE,
                        text(title),
                        title,
                        title,
                        null,
                        null,
                        null,
                        Long.MIN_VALUE,
                        Long.MIN_VALUE,
                        null,
                        null,
                        null,
                        null)));
    }
}
