package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.dataformat.toml.TomlMapper;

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

    /** Tolerant read-only mapper so {@code //} comments in the userdir file parse natively. */
    private static final ObjectMapper COMMENT_TOLERANT_MAPPER = JsonMapper.builder()
            .enable(JsonParser.Feature.ALLOW_COMMENTS)
            .build();

    /** TOML mapper for the {@code mcp_over_acp.toml} userdir file ({@code #} comments are native TOML). */
    private static final ObjectMapper TOML_MAPPER = TomlMapper.builder().build();
    private static final TypeReference<List<Map<String, Object>>> SERVER_LIST =
            new TypeReference<>() { };

    public static final String HTTP_EXAMPLE = readExample("mcp-http-example.json");
    public static final String STDIO_EXAMPLE = readExample("mcp-stdio-example.json");

    private static String readExample(String resource) {
        try (InputStream in = ExtraMcpServers.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing MCP example resource: " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read MCP example resource: " + resource, e);
        }
    }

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
     * Parses a complete ACP {@code mcpServers} array. {@code //} and block comments are
     * tolerated (Jackson comment support), so the seeded examples in
     * {@code mcp_over_acp.json} parse as the servers below them.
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
            root = COMMENT_TOLERANT_MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON: " + rootMessage(e), e);
        }
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("The configuration must be a JSON array of MCP servers.");
        }
        return validatedServers(root);
    }

    private static List<Map<String, Object>> validatedServers(JsonNode root) {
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

    /**
     * Parses the TOML form ({@code [[server]]} array of tables) into the same validated
     * server maps as {@link #parse(String)}.
     *
     * @param toml user-edited TOML, may be blank
     * @return the server maps in the order supplied; empty for blank input
     * @throws IllegalArgumentException when the text is not a valid server list
     */
    public static List<Map<String, Object>> parseToml(String toml) {
        if (toml == null || toml.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = TOML_MAPPER.readTree(toml);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid TOML: " + rootMessage(e), e);
        }
        if (root == null || root.isNull()) {
            return List.of();
        }
        if (!root.isObject()) {
            throw new IllegalArgumentException("The configuration must be a TOML table of MCP servers.");
        }
        JsonNode servers = root.get("server");
        if (servers == null) {
            return List.of();
        }
        if (!servers.isArray()) {
            throw new IllegalArgumentException("server must be an array of tables ([[server]]).");
        }
        return validatedServers(servers);
    }

    /**
     * Formats a server list as TOML: one {@code [[server]]} block per server, with
     * {@code headers}/{@code env} as nested array-of-table blocks. Written manually
     * because Jackson's TOML generator emits inline arrays instead of blocks.
     */
    public static String toToml(List<Map<String, Object>> servers) {
        if (servers == null || servers.isEmpty()) {
            return "server = []\n";
        }
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> server : servers) {
            sb.append("[[server]]\n");
            appendTomlString(sb, "name", server.get("name"));
            appendTomlString(sb, "type", server.get("type"));
            appendTomlString(sb, "url", server.get("url"));
            appendTomlString(sb, "command", server.get("command"));
            appendTomlStringArray(sb, "args", server.get("args"));
            appendTomlPairTables(sb, "headers", server.get("headers"));
            appendTomlPairTables(sb, "env", server.get("env"));
            sb.append("\n");
        }
        return sb.toString();
    }

    private static void appendTomlString(StringBuilder sb, String key, Object value) {
        if (value != null) {
            sb.append(key).append(" = ").append(quotedTomlString(String.valueOf(value))).append("\n");
        }
    }

    private static void appendTomlStringArray(StringBuilder sb, String key, Object value) {
        if (!(value instanceof List<?> list)) {
            return;
        }
        sb.append(key).append(" = [");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quotedTomlString(String.valueOf(list.get(i))));
        }
        sb.append("]\n");
    }

    private static void appendTomlPairTables(StringBuilder sb, String key, Object value) {
        if (!(value instanceof List<?> list)) {
            return;
        }
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> pair)) {
                continue;
            }
            sb.append("[[server.").append(key).append("]]\n");
            appendTomlString(sb, "name", pair.get("name"));
            appendTomlString(sb, "value", pair.get("value"));
        }
    }

    private static String quotedTomlString(String value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot format MCP servers as TOML: " + rootMessage(e), e);
        }
    }

    /** Parses stored JSON text, returning an empty list for blank or invalid content. */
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
