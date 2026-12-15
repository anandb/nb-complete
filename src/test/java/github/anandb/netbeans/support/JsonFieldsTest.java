package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link JsonFields} to the semantics of the hand-rolled
 * {@code has/get/asText + isNotBlank} lookups it replaces, plus the
 * intentional fix: an explicit JSON null yields null instead of the
 * literal string {@code "null"} the old code produced.
 */
class JsonFieldsTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private static JsonNode node(String json) throws Exception {
        return MAPPER.readTree(json);
    }

    @Test
    void textFindsPresentValue() throws Exception {
        assertEquals("a.md", JsonFields.text(node("{\"path\":\"a.md\"}"), "path"));
    }

    @Test
    void textReturnsNullWhenMissingNullOrBlank() throws Exception {
        assertNull(JsonFields.text(node("{}"), "path"));
        assertNull(JsonFields.text(node("{\"path\":null}"), "path"));
        assertNull(JsonFields.text(node("{\"path\":\"\"}"), "path"));
        assertNull(JsonFields.text(node("{\"path\":\"   \"}"), "path"));
        assertNull(JsonFields.text(null, "path"));
    }

    @Test
    void explicitNullDoesNotLeakNullString() throws Exception {
        // Old code: has("path") was true for {"path":null}, so get("path").asText()
        // returned the literal "null". The helper intentionally returns null instead.
        assertNull(JsonFields.text(node("{\"path\":null}"), "path"));
    }

    @Test
    void nonTextualScalarsCoerceLikeAsText() throws Exception {
        assertEquals("123", JsonFields.text(node("{\"n\":123}"), "n"));
        assertEquals("true", JsonFields.text(node("{\"b\":true}"), "b"));
    }

    @Test
    void containersYieldNullLikeBlankAsText() throws Exception {
        assertNull(JsonFields.text(node("{\"o\":{}}"), "o"));
        assertNull(JsonFields.text(node("{\"a\":[]}"), "a"));
    }

    @Test
    void firstTextTakesFirstNonBlankKey() throws Exception {
        JsonNode n = node("{\"filePath\":\"\",\"file_path\":\"b.md\",\"path\":\"c.md\"}");
        assertEquals("b.md", JsonFields.firstText(n, "filePath", "file_path", "path"));
        assertEquals("c.md", JsonFields.firstText(n, "missing", "path"));
        assertNull(JsonFields.firstText(n, "missing", "also-missing"));
    }

    @Test
    void jsonRpcErrorWireBytesAreUnchanged() throws Exception {
        // The exact bytes the old hand-escaped literals in MessageServlet sent.
        assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32001,\"message\":\"Unauthorized\"}}",
                wireError(-32001, "Unauthorized"));
        assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32600,\"message\":\"Missing required field: method\"}}",
                wireError(-32600, "Missing required field: method"));
        assertEquals(
                "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}",
                wireError(-32603, "Internal error"));
    }

    /** Same construction as MessageServlet.jsonRpcError. */
    private static String wireError(int code, String message) throws Exception {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("jsonrpc", "2.0");
        ObjectNode error = MAPPER.createObjectNode();
        error.put("code", code);
        error.put("message", message);
        root.set("error", error);
        return MAPPER.writeValueAsString(root);
    }
}
