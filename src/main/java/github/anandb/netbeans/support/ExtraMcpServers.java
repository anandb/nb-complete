package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Parses and validates the user-supplied extra MCP servers sent with {@code session/new} and
 * {@code session/load}. The wire format is strictly the ACP {@code mcpServers} array:
 * {@code http}/{@code sse} entries carry {@code type}, {@code name}, {@code url} and optional
 * {@code headers}; {@code stdio} entries carry {@code name}, {@code command}, and optional
 * {@code args} and {@code env} (no {@code type} discriminator, as the ACP schema defines it).
 * Missing {@code headers}, {@code args} and {@code env} become empty lists.
 */
public final class ExtraMcpServers {

    /** Name of the embedded Beanbot server; extra entries must not reuse it. */
    public static final String INTERNAL_SERVER_NAME = "nb";

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private static final TypeReference<List<Map<String, Object>>> SERVER_LIST =
            new TypeReference<>() { };

    public static final String HTTP_EXAMPLE = """
            [
              {
                "type": "http",
                "name": "example-http",
                "url": "https://mcp.example.com/mcp",
                "headers": [
                  { "name": "Authorization", "value": "Bearer YOUR_TOKEN" },
                  { "name": "X-API-Key", "value": "YOUR_API_KEY" }
                ]
              }
            ]""";

    public static final String STDIO_EXAMPLE = """
            [
              {
                "name": "example-stdio",
                "command": "/absolute/path/to/mcp-server",
                "args": ["--option", "value"],
                "env": [
                  { "name": "API_KEY", "value": "YOUR_API_KEY" },
                  { "name": "LOG_LEVEL", "value": "info" }
                ]
              }
            ]""";

    /** One built-in server template read from {@code mcp-templates.json}. */
    public record Template(String id, String label, String description, String json) { }

    private static final String TEMPLATES_RESOURCE = "mcp-templates.json";

    /** Built-in templates, in file order; empty when the resource is missing or broken. */
    public static final List<Template> TEMPLATES = loadTemplates();

    private static List<Template> loadTemplates() {
        try (InputStream in = ExtraMcpServers.class.getResourceAsStream(TEMPLATES_RESOURCE)) {
            if (in == null) {
                Logger.from(ExtraMcpServers.class).warn(
                        "MCP templates resource not found: {0}", TEMPLATES_RESOURCE);
                return List.of();
            }
            JsonNode root = MAPPER.readTree(in);
            JsonNode templates = root == null ? null : root.get("templates");
            if (templates == null || !templates.isArray()) {
                throw new IllegalArgumentException("mcp-templates.json needs a templates array.");
            }
            List<Template> loaded = new ArrayList<>();
            for (JsonNode node : templates) {
                try {
                    loaded.add(readTemplate(node));
                } catch (IllegalArgumentException e) {
                    Logger.from(ExtraMcpServers.class).warn(
                            "Ignoring invalid MCP template: {0}", e.getMessage());
                }
            }
            return List.copyOf(loaded);
        } catch (Exception e) {
            Logger.from(ExtraMcpServers.class).warn(
                    "Cannot load MCP templates: {0}", rootMessage(e));
            return List.of();
        }
    }

    private static Template readTemplate(JsonNode node) {
        String id = requireText(node, "id", "Template");
        String where = "Template \"" + id + "\"";
        String label = requireText(node, "label", where);
        String description = requireText(node, "description", where);
        JsonNode servers = node.get("servers");
        if (servers == null || !servers.isArray() || servers.isEmpty()) {
            throw new IllegalArgumentException(where + ": \"servers\" must be a non-empty array.");
        }
        String json;
        try {
            json = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(servers);
        } catch (Exception e) {
            throw new IllegalArgumentException(where + ": " + rootMessage(e), e);
        }
        parse(json);
        return new Template(id, label, description, json);
    }

    private ExtraMcpServers() {
    }

    /**
     * Parses a complete ACP {@code mcpServers} array.
     *
     * @param json user-edited JSON, may be blank
     * @return the server maps in the order supplied; empty for blank input
     * @throws IllegalArgumentException when the text is not a valid ACP server list
     */
    public static List<Map<String, Object>> parse(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON: " + rootMessage(e), e);
        }
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("The configuration must be a JSON array of MCP servers.");
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < root.size(); i++) {
            JsonNode node = root.get(i);
            String where = "Server #" + (i + 1);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException(where + " must be a JSON object.");
            }
            String name = requireText(node, "name", where);
            if (INTERNAL_SERVER_NAME.equals(name)) {
                throw new IllegalArgumentException(
                        where + ": \"" + INTERNAL_SERVER_NAME + "\" is reserved for the internal Beanbot server.");
            }
            if (!names.add(name)) {
                throw new IllegalArgumentException("Duplicate MCP server name \"" + name + "\".");
            }
            validateServer(node, where);
        }
        List<Map<String, Object>> servers = MAPPER.convertValue(root, SERVER_LIST);
        for (Map<String, Object> server : servers) {
            Object type = server.get("type");
            boolean http = "http".equals(type) || "sse".equals(type);
            if (http) {
                server.putIfAbsent("headers", new ArrayList<>());
            } else {
                server.putIfAbsent("args", new ArrayList<>());
                server.putIfAbsent("env", new ArrayList<>());
            }
        }
        return servers;
    }

    /** Parses stored text, returning an empty list for blank or invalid content. */
    public static List<Map<String, Object>> parseStored(String json) {
        try {
            return parse(json);
        } catch (IllegalArgumentException e) {
            Logger.from(ExtraMcpServers.class).warn(
                    "Ignoring invalid stored extra MCP servers: {0}", e.getMessage());
            return List.of();
        }
    }

    /** Formats a server list as the pretty-printed ACP array. */
    public static String pretty(List<Map<String, Object>> servers) {
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(servers);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot format MCP servers: " + rootMessage(e), e);
        }
    }

    /**
     * Appends every template entry to a valid current array and returns formatted,
     * valid JSON. A name already in use gets a numeric suffix ({@code github-2}),
     * so nothing is overwritten and the duplicate-name rule still holds.
     *
     * @throws IllegalArgumentException when the current text or the template is
     *                                  not a valid ACP server array
     */
    public static String appendTemplate(String currentJson, String templateJson) {
        List<Map<String, Object>> combined = new ArrayList<>(parse(currentJson));
        Set<String> names = new HashSet<>();
        for (Map<String, Object> server : combined) {
            names.add((String) server.get("name"));
        }
        for (Map<String, Object> server : parse(templateJson)) {
            Map<String, Object> copy = new LinkedHashMap<>(server);
            String requested = (String) copy.get("name");
            String unique = requested;
            for (int suffix = 2; names.contains(unique); suffix++) {
                unique = requested + "-" + suffix;
            }
            copy.put("name", unique);
            names.add(unique);
            combined.add(copy);
        }
        return pretty(combined);
    }

    private static void validateServer(JsonNode node, String where) {
        String type = node.hasNonNull("type") ? requireText(node, "type", where) : "stdio";
        switch (type) {
            case "stdio" -> validateStdio(node, where);
            case "http", "sse" -> validateHttp(node, where);
            default -> throw new IllegalArgumentException(
                    where + ": \"type\" must be \"http\", \"sse\" or \"stdio\".");
        }
    }

    private static void validateStdio(JsonNode node, String where) {
        requireText(node, "command", where);
        validateStringArray(node, "args", where);
        validatePairs(node, "env", where);
    }

    private static void validateHttp(JsonNode node, String where) {
        requireText(node, "url", where);
        validatePairs(node, "headers", where);
    }

    private static String requireText(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(
                    where + ": \"" + field + "\" must be a non-empty string.");
        }
        return value.asText();
    }

    private static void validateStringArray(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null) {
            return; // optional; defaults to an empty list
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException(where + ": \"" + field + "\" must be an array of strings.");
        }
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                throw new IllegalArgumentException(
                        where + ": \"" + field + "\" must be an array of strings.");
            }
        }
    }

    private static void validatePairs(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null) {
            return; // optional; defaults to an empty list
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException(
                    where + ": \"" + field + "\" must be an array of {name, value} objects.");
        }
        for (JsonNode item : value) {
            if (!item.isObject()) {
                throw new IllegalArgumentException(
                        where + ": \"" + field + "\" must be an array of {name, value} objects.");
            }
            requireText(item, "name", where + " \"" + field + "\"");
            // A value may be empty (set-but-empty env var); it must only be a string.
            JsonNode pairValue = item.get("value");
            if (pairValue == null || !pairValue.isTextual()) {
                throw new IllegalArgumentException(
                        where + " \"" + field + "\": \"value\" must be a string.");
            }
        }
    }

    private static String rootMessage(Throwable e) {
        String message = e.getMessage();
        return message != null && !message.isBlank() ? message : e.getClass().getSimpleName();
    }
}
