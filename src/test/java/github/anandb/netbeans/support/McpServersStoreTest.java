package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.util.NbPreferences;

class McpServersStoreTest {

    @TempDir
    private Path tempDir;

    private Path beanbotDir() {
        return tempDir.resolve("beanbot");
    }

    private Path storeFile() {
        return beanbotDir().resolve("mcp_over_acp.toml");
    }

    private Path legacyJsonFile() {
        return beanbotDir().resolve("mcp_over_acp.json");
    }

    private static void setLegacyPreference(String value) {
        NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).put(PreferenceKeys.MCP_SERVER_EXTRA, value);
    }

    private static String tomlServer(String name) {
        return """
                [[server]]
                name = "%s"
                command = "/bin/x"
                args = []
                env = []
                """.formatted(name);
    }

    @AfterEach
    void clearLegacy() {
        PluginSettings.clearLegacyExtraMcpServersPreference();
    }

    @Test
    void absentFileWithoutLegacyDoesNothing() throws Exception {
        assertEquals("", McpServersStore.loadFrom(beanbotDir()));
        assertFalse(Files.exists(storeFile()), "an absent file with no legacy preference is never created");
        assertFalse(Files.exists(legacyJsonFile()));
    }

    @Test
    void absentFileWithLegacyMigratesToTomlAndClearsPreference() throws Exception {
        setLegacyPreference("[{\"name\":\"x\",\"command\":\"/bin/x\"}]");

        String loaded = McpServersStore.loadFrom(beanbotDir());

        assertEquals(1, ExtraMcpServers.parse(loaded).size());
        assertEquals("x", ExtraMcpServers.parse(loaded).get(0).get("name"));
        assertTrue(Files.readString(storeFile()).startsWith("# Extra MCP servers"));
        assertEquals(1, ExtraMcpServers.parseToml(Files.readString(storeFile())).size());
        assertNull(PluginSettings.getLegacyExtraMcpServersPreference());
    }

    @Test
    void legacyJsonFileIsMigratedToTomlAndMovedAside() throws Exception {
        Files.createDirectories(beanbotDir());
        Files.writeString(legacyJsonFile(), ExtraMcpServers.HTTP_EXAMPLE);

        String loaded = McpServersStore.loadFrom(beanbotDir());

        assertEquals(1, ExtraMcpServers.parse(loaded).size());
        assertEquals("example-http", ExtraMcpServers.parseToml(Files.readString(storeFile())).get(0).get("name"));
        assertFalse(Files.exists(legacyJsonFile()), "the JSON file is replaced by the TOML file");
        assertEquals(ExtraMcpServers.HTTP_EXAMPLE,
                Files.readString(beanbotDir().resolve("mcp_over_acp.json.orig")));
    }

    @Test
    void existingTomlIsUsedAsIsWithoutLegacy() throws Exception {
        Files.createDirectories(beanbotDir());
        Files.writeString(storeFile(), tomlServer("user"));

        String loaded = McpServersStore.loadFrom(beanbotDir());

        assertEquals("user", ExtraMcpServers.parse(loaded).get(0).get("name"));
        assertFalse(Files.exists(beanbotDir().resolve("mcp_over_acp.toml.orig")));
    }

    @Test
    void conflictingLegacyBacksUpTomlAndReplacesIt() throws Exception {
        Files.createDirectories(beanbotDir());
        Files.writeString(storeFile(), tomlServer("user-file"));
        setLegacyPreference("[{\"name\":\"legacy\",\"command\":\"/bin/y\"}]");

        String loaded = McpServersStore.loadFrom(beanbotDir());

        assertEquals("legacy", ExtraMcpServers.parse(loaded).get(0).get("name"));
        assertEquals("legacy", ExtraMcpServers.parseToml(Files.readString(storeFile())).get(0).get("name"));
        assertTrue(Files.readString(beanbotDir().resolve("mcp_over_acp.toml.orig")).contains("user-file"),
                "the previous TOML file is backed up before replacement");
        assertNull(PluginSettings.getLegacyExtraMcpServersPreference());
    }

    @Test
    void matchingLegacyClearsPreferenceWithoutBackup() throws Exception {
        Files.createDirectories(beanbotDir());
        Files.writeString(storeFile(), tomlServer("same"));
        setLegacyPreference("[{\"name\":\"same\",\"command\":\"/bin/x\",\"args\":[],\"env\":[]}]");

        String loaded = McpServersStore.loadFrom(beanbotDir());

        assertEquals("same", ExtraMcpServers.parse(loaded).get(0).get("name"));
        assertFalse(Files.exists(beanbotDir().resolve("mcp_over_acp.toml.orig")));
        assertNull(PluginSettings.getLegacyExtraMcpServersPreference());
    }

    @Test
    void ensureFileForEditorSeedsTomlCommentsOnlyWhenAbsent() throws Exception {
        Path file = McpServersStore.ensureFileForEditorIn(beanbotDir());

        String content = Files.readString(file);
        assertTrue(content.startsWith("# Extra MCP servers"), content);
        assertTrue(content.contains("# HTTP example:"), content);
        assertTrue(content.contains("# STDIO example:"), content);
        assertEquals(List.of(), ExtraMcpServers.parseToml(content),
                "seeded comments parse as an empty server list");
        assertTrue(content.contains("# GitHub (github)"), content);
        assertTrue(content.contains("# [[server]]"), content);

        Files.writeString(file, "custom");
        assertEquals(file, McpServersStore.ensureFileForEditorIn(beanbotDir()));
        assertEquals("custom", Files.readString(file), "an existing file is never re-seeded");
    }

    @Test
    void saveToConvertsJsonToTomlAndClearsLegacy() throws Exception {
        setLegacyPreference("stale-legacy");

        McpServersStore.saveTo(beanbotDir(), "[{\"name\":\"y\",\"command\":\"/bin/y\"}]");

        String toml = Files.readString(storeFile());
        assertTrue(toml.startsWith("# Extra MCP servers"), toml);
        assertEquals(ExtraMcpServers.parse("[{\"name\":\"y\",\"command\":\"/bin/y\"}]"),
                ExtraMcpServers.parseToml(toml));
        assertEquals(ExtraMcpServers.parse("[{\"name\":\"y\",\"command\":\"/bin/y\"}]"),
                ExtraMcpServers.parse(McpServersStore.loadFrom(beanbotDir())));
        assertNull(PluginSettings.getLegacyExtraMcpServersPreference());
        assertTrue(Files.isDirectory(beanbotDir()));
    }
}
