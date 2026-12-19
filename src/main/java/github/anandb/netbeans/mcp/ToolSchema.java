package github.anandb.netbeans.mcp;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.val;

import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.json.ObjectBuilder;
import github.anandb.netbeans.json.TypedArrayBuilder;

/**
 * Fluent builder for MCP tool input schemas. Replaces the repeated
 * {@code createObjectNode()} / {@code putObject("properties")} /
 * {@code put("type", ...)} / {@code putArray("required")} dance with one line
 * per property.
 *
 * <pre>{@code
 * Json schema = ToolSchema.object()
 *         .str("filePath", "Absolute path to file")
 *         .integer("startLine", "Start line (1-indexed, inclusive)")
 *         .bool("recursive", "Whether to list recursively", false)
 *         .require("filePath")
 *         .build();
 * }</pre>
 *
 * <p>Property types are limited to the scalars the tool set actually uses:
 * {@code string}, {@code integer}, {@code number} and {@code boolean}.
 */
public final class ToolSchema {

    private final ObjectBuilder properties = obj();
    private final TypedArrayBuilder<Json> required = arr();

    /** The property most recently added, for default-value chaining. */
    private ObjectBuilder lastProperty;

    private ToolSchema() {
    }

    /** Starts a new {@code {"type":"object"}} schema. */
    public static ToolSchema object() {
        return new ToolSchema();
    }

    /** Adds a {@code string} property. */
    public ToolSchema str(String name, String description) {
        return property(name, "string", description);
    }

    /** Adds an {@code integer} property. */
    public ToolSchema integer(String name, String description) {
        return property(name, "integer", description);
    }

    /** Adds an {@code integer} property carrying a default value. */
    public ToolSchema integer(String name, String description, int defaultValue) {
        return property(name, "integer", description).defaulted(defaultValue);
    }

    /** Adds a {@code number} property. */
    public ToolSchema number(String name, String description) {
        return property(name, "number", description);
    }

    /** Adds a {@code boolean} property. */
    public ToolSchema bool(String name, String description) {
        return property(name, "boolean", description);
    }

    /** Adds a {@code boolean} property carrying a default value. */
    public ToolSchema bool(String name, String description, boolean defaultValue) {
        return property(name, "boolean", description).defaulted(defaultValue);
    }

    /** Marks one or more properties as required. */
    public ToolSchema require(String... names) {
        for (String name : names) {
            required.add(val(name));
        }
        return this;
    }

    /**
     * Finishes the schema. An empty schema serializes as {@code {"type":"object"}}
     * (the {@code properties} key is dropped when no property was added), and
     * {@code required} is omitted when nothing was marked required — matching the
     * hand-written schemas this builder replaces.
     */
    public Json build() {
        ObjectBuilder schema = obj("type", "object");
        if (!properties.getFields().isEmpty()) {
            schema.put("properties", properties);
        }
        if (!required.elements().isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    private ToolSchema property(String name, String type, String description) {
        ObjectBuilder node = obj("type", type).put("description", description);
        properties.put(name, node);
        lastProperty = node;
        return this;
    }

    private ToolSchema defaulted(int value) {
        lastProperty.put("default", value);
        return this;
    }

    private ToolSchema defaulted(boolean value) {
        lastProperty.put("default", value);
        return this;
    }
}
