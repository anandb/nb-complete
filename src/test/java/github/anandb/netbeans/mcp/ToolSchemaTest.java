package github.anandb.netbeans.mcp;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.toJsonString;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.json.Json;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolSchemaTest {

    private static JsonNode toTree(Json schema) {
        return toJsonNode(schema);
    }

    @Test
    void emptySchemaIsBareObject() {
        // ProjectToolProvider's list_projects schema has no properties and no
        // required array — the builder must reproduce that exactly.
        assertEquals("{\"type\":\"object\"}", Json.toJsonString(ToolSchema.object().build()));
    }

    @Test
    void propertiesAndRequiredAreEmitted() {
        Json schema = ToolSchema.object()
                .str("filePath", "Absolute path to file")
                .integer("startLine", "Start line (1-indexed, inclusive)")
                .require("filePath")
                .build();

        assertEquals(
                "{\"type\":\"object\",\"properties\":{"
                        + "\"filePath\":{\"type\":\"string\",\"description\":\"Absolute path to file\"},"
                        + "\"startLine\":{\"type\":\"integer\",\"description\":\"Start line (1-indexed, inclusive)\"}},"
                        + "\"required\":[\"filePath\"]}",
                Json.toJsonString(schema));
    }

    @Test
    void allScalarTypesAndDefaults() {
        JsonNode schema = toTree(ToolSchema.object()
                .str("a", "s")
                .integer("b", "i")
                .integer("c", "i", 120)
                .number("d", "n")
                .bool("e", "b")
                .bool("f", "b", false)
                .build());

        assertEquals("string", schema.at("/properties/a/type").asText());
        assertEquals("integer", schema.at("/properties/b/type").asText());
        assertEquals("integer", schema.at("/properties/c/type").asText());
        assertEquals(120, schema.at("/properties/c/default").asInt());
        assertEquals("number", schema.at("/properties/d/type").asText());
        assertEquals("boolean", schema.at("/properties/e/type").asText());
        assertEquals("boolean", schema.at("/properties/f/type").asText());
        assertTrue(schema.at("/properties/f/default").isBoolean());
        assertFalse(schema.at("/properties/f/default").asBoolean());
    }

    @Test
    void noRequiredKeyWhenNothingRequired() {
        JsonNode schema = toTree(ToolSchema.object().str("repoDir", "Repository directory").build());
        assertFalse(schema.has("required"));
    }

    @Test
    void requiredIsOmittedButPropertiesKeptWhenEmpty() {
        JsonNode schema = toTree(ToolSchema.object().str("only", "d").build());
        assertTrue(schema.has("properties"));
        assertFalse(schema.has("required"));
    }

    @Test
    void matchesHandWrittenCloseTaskSchema() {
        // The exact schema TaskToolProvider.registerCloseTask used to hand-build.
        Json expected = obj("type", "object")
                .put("properties", obj()
                        .put("repoId", obj("type", "string")
                                .put("description", "Id of the repository holding the task. "
                                        + "Optional if only one repository exists."))
                        .put("taskId", obj("type", "string")
                                .put("description", "Id of the task to close (as returned by add_task).")))
                .put("required", arr("taskId"));

        Json now = ToolSchema.object()
                .str("repoId", "Id of the repository holding the task. "
                        + "Optional if only one repository exists.")
                .str("taskId", "Id of the task to close (as returned by add_task).")
                .require("taskId")
                .build();

        assertEquals(toJsonString(expected), toJsonString(now));
    }

    @Test
    void matchesHandWrittenListDirectorySchemaWithDefault() {
        Json expected = obj("type", "object")
                .put("properties", obj()
                        .put("dirPath", obj("type", "string")
                                .put("description", "Absolute path to directory"))
                        .put("recursive", obj("type", "boolean")
                                .put("description", "Whether to list recursively")
                                .put("default", false)))
                .put("required", arr("dirPath"));

        Json now = ToolSchema.object()
                .str("dirPath", "Absolute path to directory")
                .bool("recursive", "Whether to list recursively", false)
                .require("dirPath")
                .build();

        assertEquals(toJsonString(expected), toJsonString(now));
    }
}
