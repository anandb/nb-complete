package github.anandb.netbeans.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MessageTest {

    @Test
    void testMessageCreation() {
        Message.Prompt prompt = new Message.Prompt("test prompt", null);
        Message.Completion completion = new Message.Completion("test completion", null, null, null);
        Message message = new Message("1", "user", prompt, completion, "thinking");

        assertEquals("1", message.id());
        assertEquals("user", message.type());
        assertEquals("test prompt", message.prompt().text());
        assertEquals("test completion", message.completion().text());
        assertEquals("thinking", message.state());
    }

    @Test
    void testMessageWithNulls() {
        Message message = new Message("2", "assistant", null, null, null);
        assertEquals("2", message.id());
        assertEquals("assistant", message.type());
        assertNull(message.prompt());
        assertNull(message.completion());
        assertNull(message.state());
    }

    @Test
    void testPromptCreation() {
        Message.Prompt prompt = new Message.Prompt("hello", null);
        assertEquals("hello", prompt.text());
    }

    @Test
    void testAgentCreation() {
        ModelRecords.Agent agent = new ModelRecords.Agent("bot", "description");
        assertEquals("bot", agent.name());
        assertEquals("description", agent.description());
    }

    @Test
    void embeddedResourceDisplaysFileNameFromUri() {
        Message.ContentPart part = new Message.ContentPart("resource", null, null, null, null, null,
                null, null, new Message.ContentPart.Resource("file:///tmp/paste_1_notes.md", "text/markdown",
                        "# Notes", null), null);
        assertEquals("[File: paste_1_notes.md]", part.getDisplayText());
    }

    @Test
    void resourceLinkDisplaysName() {
        Message.ContentPart part = new Message.ContentPart("resource_link", null, null, null, null, null,
                "notes.md", "file:///tmp/notes.md", null, null);
        assertEquals("[File: notes.md]", part.getDisplayText());
    }

    @Test
    void resourceLinkDropsQueryAndFragmentFromTheUri() {
        Message.ContentPart part = new Message.ContentPart("resource_link", null, null, null, null, null,
                null, "file:///tmp/notes.md?rev=7#top", null, null);
        assertEquals("[File: notes.md]", part.getDisplayText());
    }

    @Test
    void assistantAudienceTextIsHiddenFromBubbles() {
        Message.ContentPart part = new Message.ContentPart("text", "file body", null, null, null, null,
                null, null, null, new Message.Annotations(List.of("assistant"), null));
        assertEquals("", part.getDisplayText());
    }

    @Test
    void extractsRoleAndTextFromLegacyMessages() {
        Message user = new Message("u", "user", new Message.Prompt("  hello  ", null), null, null);
        Message thought = new Message("t", "assistant", null,
                new Message.Completion("reasoning", null, null, null), "thinking");
        Message assistant = new Message("a", "assistant", null,
                new Message.Completion("answer", null, null, null), null);
        assertEquals("user", user.extractRole());
        assertEquals("thought", thought.extractRole());
        assertEquals("assistant", assistant.extractRole());
        assertEquals("hello", user.extractText());
        assertEquals("reasoning", thought.extractText());
    }

    @Test
    void concatenatesVisiblePartsAndToolCalls() {
        Message.ContentPart first = new Message.ContentPart("text", "one", null, null, null, null,
                null, null, null, null);
        Message.ContentPart second = new Message.ContentPart("text", "two", null, null, null, null,
                null, null, null, null);
        Message user = new Message("u", "user", new Message.Prompt(null, List.of(first, second)), null, null);
        Message assistant = new Message("a", "assistant", null,
                new Message.Completion(null, List.of(first, second),
                        List.of(new Message.ToolCall("id", "search", null, null)),
                        null), null);
        assertEquals("one\ntwo", user.extractText());
        assertEquals("one\n\ntwo\n\n[Tool Call: search]", assistant.extractText());
        assertEquals("", new Message("empty", "user", null, null, null).extractText());
    }

    @Test
    void hiddenTaggedContentIsNotDisplayed() {
        Message.ContentPart part = new Message.ContentPart("text", "secret", null, null, null, null,
                null, null, null, new Message.Annotations(null, List.of("hidden")));
        assertEquals("", part.getDisplayText());
    }

    @Test
    void imageUsesFilenameAndFallsBackToUrl() {
        Message.ContentPart named = new Message.ContentPart("image", null, "https://x/y.png", "shot.png",
                null, null, null, null, null, null);
        Message.ContentPart unnamed = new Message.ContentPart("image", null, "https://x/y.png", null,
                null, null, null, null, null, null);
        assertEquals("[Image: shot.png]", named.getDisplayText());
        assertEquals("[Image: https://x/y.png]", unnamed.getDisplayText());
    }

    @Test
    void assistantImagePartBecomesInlineMarkdownWhenPayloadPresent() {
        Message.ContentPart part = new Message.ContentPart("image", null, null, "shot.png",
                "image/png", "AAEC", null, null, null, null);

        assertEquals("![image](data:image/png;base64,AAEC)", part.toMarkdown());
        assertEquals("[Image: shot.png]", part.getDisplayText());
    }

    @Test
    void fileAndResourcePartsDisplayTheirTargets() {
        Message.ContentPart file = new Message.ContentPart("file", null, null, "notes.txt",
                null, null, null, null, null, null);
        Message.ContentPart noResource = new Message.ContentPart("resource", null, null, null,
                null, null, null, null, null, null);
        Message.ContentPart emptyTail = new Message.ContentPart("resource_link", null, null, null,
                null, null, null, "file:///tmp/", null, null);
        Message.ContentPart unknown = new Message.ContentPart("audio", null, null, null,
                null, null, null, null, null, null);
        assertEquals("[File: notes.txt]", file.getDisplayText());
        assertEquals("[File: attachment]", noResource.getDisplayText());
        assertEquals("[File: file:///tmp/]", emptyTail.getDisplayText());
        assertEquals("", unknown.getDisplayText());
    }
}
