package github.anandb.netbeans.manager.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.json.MapperSupplier;

/**
 * Message-chunk text extraction accepts only {@code text} parts' own text; the
 * nested {@code content.text} tool-call shape must not surface as message text.
 */
class MessageTypeRegistryTextTest {

    private static JsonNode json(String text) throws Exception {
        return MapperSupplier.get().readTree(text);
    }

    @Test
    void plainTextPartsAreConcatenated() throws Exception {
        JsonNode content = json("[{\"type\":\"text\",\"text\":\"a\"},{\"type\":\"text\",\"text\":\"b\"}]");
        assertEquals("ab", MessageTypeRegistry.extractText(content));
    }

    @Test
    void nestedContentTextIsNotMessageText() throws Exception {
        JsonNode content = json("[{\"type\":\"image\",\"content\":{\"text\":\"leaked\"}}]");
        assertEquals("", MessageTypeRegistry.extractText(content));
    }

    @Test
    void outerTextWinsOverNestedContent() throws Exception {
        JsonNode content = json(
                "[{\"type\":\"text\",\"text\":\"outer\",\"content\":{\"text\":\"inner\"}}]");
        assertEquals("outer", MessageTypeRegistry.extractText(content));
    }

    @Test
    void singleObjectAndTextualContent() throws Exception {
        assertEquals("one", MessageTypeRegistry.extractText(json("{\"type\":\"text\",\"text\":\"one\"}")));
        assertEquals("raw", MessageTypeRegistry.extractText(json("\"raw\"")));
        assertEquals("", MessageTypeRegistry.extractText(null));
    }
}
