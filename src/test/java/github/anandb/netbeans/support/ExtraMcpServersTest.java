package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class ExtraMcpServersTest {

    @Test
    void httpExampleIsStrictAcpShape() {
        List<Map<String, Object>> servers = ExtraMcpServers.parse(ExtraMcpServers.HTTP_EXAMPLE);

        assertEquals(1, servers.size());
        Map<String, Object> server = servers.get(0);
        assertEquals("http", server.get("type"));
        assertEquals("example-http", server.get("name"));
        assertEquals("https://mcp.example.com/mcp", server.get("url"));
        assertEquals(2, ((List<?>) server.get("headers")).size());
    }

    @Test
    void stdioExampleOmitsTheTypeDiscriminatorAndCarriesEnv() {
        List<Map<String, Object>> servers = ExtraMcpServers.parse(ExtraMcpServers.STDIO_EXAMPLE);

        assertEquals(1, servers.size());
        Map<String, Object> server = servers.get(0);
        assertFalse(server.containsKey("type"));
        assertEquals("/absolute/path/to/mcp-server", server.get("command"));
        assertEquals(List.of("--option", "value"), server.get("args"));
        assertEquals(2, ((List<?>) server.get("env")).size());
    }

    @Test
    void rejectsNonArrayAndUnknownType() {
        assertThrows(IllegalArgumentException.class, () -> ExtraMcpServers.parse("{}"));
        assertThrows(IllegalArgumentException.class,
                () -> ExtraMcpServers.parse("[{\"type\":\"websocket\",\"name\":\"x\"}]"));
    }

    @Test
    void rejectsMissingCommand() {
        assertThrows(IllegalArgumentException.class,
                () -> ExtraMcpServers.parse("[{\"name\":\"x\",\"args\":[]}]"));
        assertThrows(IllegalArgumentException.class,
                () -> ExtraMcpServers.parse("[{\"name\":\"x\",\"command\":\"\",\"args\":[]}]"));
    }

    @Test
    void defaultsHeadersArgsAndEnvToEmptyLists() {
        List<Map<String, Object>> servers = ExtraMcpServers.parse(
                "[{\"type\":\"http\",\"name\":\"h\",\"url\":\"https://x\"},"
                        + "{\"type\":\"sse\",\"name\":\"s\",\"url\":\"https://y\"},"
                        + "{\"name\":\"c\",\"command\":\"/bin/x\"},"
                        + "{\"type\":\"stdio\",\"name\":\"e\",\"command\":\"/bin/y\",\"args\":[\"--x\"],"
                        + "\"env\":[{\"name\":\"K\",\"value\":\"v\"}]}]");

        assertEquals(4, servers.size());
        assertEquals(List.of(), servers.get(0).get("headers"));
        assertEquals(List.of(), servers.get(1).get("headers"));
        assertEquals(List.of(), servers.get(2).get("args"));
        assertEquals(List.of(), servers.get(2).get("env"));
        assertEquals(List.of("--x"), servers.get(3).get("args"));
        assertEquals(1, ((List<?>) servers.get(3).get("env")).size());
        assertFalse(servers.get(0).containsKey("env"));
        assertFalse(servers.get(2).containsKey("headers"));
    }

    @Test
    void rejectsReservedAndDuplicateNames() {
        assertThrows(IllegalArgumentException.class, () -> ExtraMcpServers.parse(
                "[{\"name\":\"nb\",\"command\":\"/bin/x\",\"args\":[],\"env\":[]}]"));
        assertThrows(IllegalArgumentException.class, () -> ExtraMcpServers.parse(
                "[{\"name\":\"same\",\"command\":\"/bin/x\",\"args\":[],\"env\":[]},"
                        + "{\"name\":\"same\",\"command\":\"/bin/y\",\"args\":[],\"env\":[]}]"));
    }

    @Test
    void acceptsEmptyPairValues() {
        // A set-but-empty env value is legitimate; only the name must be non-empty.
        List<Map<String, Object>> servers = ExtraMcpServers.parse(
                "[{\"name\":\"x\",\"command\":\"/bin/x\",\"args\":[],"
                        + "\"env\":[{\"name\":\"EMPTY\",\"value\":\"\"}]}]");

        assertEquals(1, servers.size());
        assertThrows(IllegalArgumentException.class, () -> ExtraMcpServers.parse(
                "[{\"name\":\"x\",\"command\":\"/bin/x\",\"args\":[],"
                        + "\"env\":[{\"name\":\"\",\"value\":\"v\"}]}]"));
        assertThrows(IllegalArgumentException.class, () -> ExtraMcpServers.parse(
                "[{\"name\":\"x\",\"command\":\"/bin/x\",\"args\":[],"
                        + "\"env\":[{\"name\":\"N\",\"value\":1}]}]"));
    }

    @Test
    void acceptsExplicitStdioType() {
        List<Map<String, Object>> servers = ExtraMcpServers.parse(
                "[{\"type\":\"stdio\",\"name\":\"x\",\"command\":\"/bin/x\",\"args\":[],\"env\":[]}]");

        assertEquals("stdio", servers.get(0).get("type"));
    }

    @Test
    void appendTemplateAlwaysAppendsAndRenamesACollision() {
        List<Map<String, Object>> servers = ExtraMcpServers.parse(
                ExtraMcpServers.appendTemplate(ExtraMcpServers.HTTP_EXAMPLE, ExtraMcpServers.HTTP_EXAMPLE));

        assertEquals(2, servers.size());
        assertEquals("example-http", servers.get(0).get("name"));
        assertEquals("example-http-2", servers.get(1).get("name"));
        assertEquals("https://mcp.example.com/mcp", servers.get(1).get("url"));
    }

    @Test
    void appendTemplateKeepsExistingEntriesAndAcceptsAnEmptyDraft() {
        List<Map<String, Object>> fresh = ExtraMcpServers.parse(
                ExtraMcpServers.appendTemplate("", ExtraMcpServers.STDIO_EXAMPLE));
        assertEquals(1, fresh.size());
        assertEquals("example-stdio", fresh.get(0).get("name"));

        String current = "[{\"name\":\"mine\",\"type\":\"http\","
                + "\"url\":\"https://my.example/mcp\",\"headers\":[]}]";
        List<Map<String, Object>> merged = ExtraMcpServers.parse(
                ExtraMcpServers.appendTemplate(current, ExtraMcpServers.STDIO_EXAMPLE));
        assertEquals(2, merged.size());
        assertEquals("mine", merged.get(0).get("name"));
        assertEquals("example-stdio", merged.get(1).get("name"));
    }

    @Test
    void appendTemplateRejectsAnInvalidDraft() {
        assertThrows(IllegalArgumentException.class,
                () -> ExtraMcpServers.appendTemplate("not json", ExtraMcpServers.HTTP_EXAMPLE));
    }

    @Test
    void everyCommonServiceTemplateIsValidAndUniquelyIdentified() {
        Set<String> ids = new HashSet<>();
        for (ExtraMcpServers.Template template : ExtraMcpServers.TEMPLATES) {
            assertTrue(ids.add(template.id()), "duplicate template id " + template.id());
            assertFalse(template.label().isBlank(), template.id());
            assertFalse(template.description().isBlank(), template.id());
            assertTrue(template.description().contains("<a href="),
                    "each description links to its documentation: " + template.id());
            assertEquals(1, ExtraMcpServers.parse(template.json()).size(), template.id());
        }
        assertEquals(26, ExtraMcpServers.TEMPLATES.size());
    }

    @Test
    void obsidianTemplateUsesLocalHttpEndpointWithBearerHeader() {
        ExtraMcpServers.Template obsidian = ExtraMcpServers.TEMPLATES.stream()
                .filter(t -> "obsidian".equals(t.id()))
                .findFirst()
                .orElseThrow();

        assertEquals("Obsidian", obsidian.label());
        List<Map<String, Object>> servers = ExtraMcpServers.parse(obsidian.json());
        assertEquals(1, servers.size());
        Map<String, Object> server = servers.get(0);
        assertEquals("http", server.get("type"));
        assertEquals("obsidian", server.get("name"));
        assertEquals("http://127.0.0.1:27123/mcp", server.get("url"));
        assertEquals(
                List.of(Map.of(
                        "name", "Authorization",
                        "value", "Bearer COPY_TOKEN_FROM_OBSIDIAN_MCP_SERVER_SETTINGS")),
                server.get("headers"));
    }

    @Test
    void prettyOutputRoundTrips() {
        List<Map<String, Object>> servers = ExtraMcpServers.parse(ExtraMcpServers.HTTP_EXAMPLE);
        String pretty = ExtraMcpServers.pretty(servers);

        assertTrue(pretty.contains("\"type\" : \"http\""));
        assertEquals(servers, ExtraMcpServers.parse(pretty));
    }

    @Test
    void parseStoredIgnoresInvalidContent() {
        assertTrue(ExtraMcpServers.parseStored("not json").isEmpty());
        assertTrue(ExtraMcpServers.parseStored("  ").isEmpty());
        assertEquals(1, ExtraMcpServers.parseStored(ExtraMcpServers.HTTP_EXAMPLE).size());
    }
}
