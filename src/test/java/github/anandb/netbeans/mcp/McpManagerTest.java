package github.anandb.netbeans.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.McpAuthMode;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.PluginSettings;

/**
 * Tests {@link McpManager}: server-config gating (disabled manager, disabled
 * preference, no running server), the auth-URL flip that must keep the token
 * out of PI-harness configs, and {@code checkServerSupport} start decisions.
 * A real embedded server is started on a random loopback port for the config
 * tests — fully headless.
 */
class McpManagerTest {

    private McpManager manager;
    private MockedStatic<PluginSettings> settings;

    @AfterEach
    void tearDown() {
        if (manager != null) {
            manager.stop();
            manager = null;
        }
        if (settings != null) {
            settings.close();
            settings = null;
        }
    }

    /** Mocks the MCP preference knobs: enabled, random port, 30s idle. */
    private void preferencesEnabled() {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(true);
        settings.when(PluginSettings::getMcpServerPort).thenReturn(0);
        settings.when(PluginSettings::getSessionIdleTimeout).thenReturn(30);
        settings.when(PluginSettings::getExtraMcpServers).thenReturn("");
    }

    private static Harness harness(boolean mcpSupported) {
        return Harness.builder("test-harness", "Test Harness", "test")
                .binaryNames("test-harness")
                .sendsMcpServerConfig(false)
                .injectsEditorContext(false)
                .supportsMcpServer(mcpSupported)
                .supportsSessionSetConfigOption(false)
                .supportsModelSelection(false)
                .supportsSessionList(false)
                .supportsAgentList(false)
                .build();
    }

    // ---- config gating ------------------------------------------------------

    @Test
    void serverConfigEmptyWhenNoServerStarted() {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(true);
        settings.when(PluginSettings::getExtraMcpServers).thenReturn("");
        manager = new McpManager();

        assertTrue(manager.getServerConfig().isEmpty());
        assertNull(manager.getMcpTools());
    }

    @Test
    void extraServersAreSentEvenWhenTheEmbeddedServerIsNotRunning() {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(true);
        settings.when(PluginSettings::getExtraMcpServers).thenReturn(ExtraMcpServers.HTTP_EXAMPLE);
        manager = new McpManager();

        List<Map<String, Object>> config = manager.getServerConfig();

        assertEquals(1, config.size());
        assertEquals("example-http", config.get(0).get("name"));
    }

    @Test
    void extraServersSurviveTheInternalServerToggle() {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(false);
        settings.when(PluginSettings::getExtraMcpServers).thenReturn(ExtraMcpServers.HTTP_EXAMPLE);
        manager = new McpManager();

        // The toggle governs only the internal Beanbot server; the user's
        // own servers still reach the harness.
        List<Map<String, Object>> config = manager.getServerConfig();
        assertEquals(1, config.size());
        assertEquals("example-http", config.get(0).get("name"));
    }

    @Test
    void theInvalidParamsLatchDropsEveryServerIncludingExtras() {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(true);
        settings.when(PluginSettings::getExtraMcpServers).thenReturn(ExtraMcpServers.HTTP_EXAMPLE);
        manager = new McpManager();
        manager.disable();

        assertTrue(manager.getServerConfig().isEmpty(),
                "the no-MCP retry must be clean: a latched manager sends nothing");
    }

    @Test
    void disabledManagerNeverStartsAndReturnsEmptyConfig() throws Exception {
        manager = new McpManager();
        manager.disable();

        assertTrue(manager.isDisabled());
        manager.start(); // must be a no-op
        manager.waitForReady().get(5, TimeUnit.SECONDS); // completes immediately
        assertTrue(manager.getServerConfig().isEmpty());
    }

    @Test
    void startSkippedWhenServerPreferenceDisabled() throws Exception {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(false);
        manager = new McpManager();

        manager.start();
        manager.waitForReady().get(5, TimeUnit.SECONDS);

        assertTrue(manager.getServerConfig().isEmpty(),
                "no config entry when the preference disables the server");
    }

    @Test
    void checkServerSupportIgnoresNullAndNonMcpHarness() {
        settings = mockStatic(PluginSettings.class);
        settings.when(PluginSettings::isMcpServerEnabled).thenReturn(true);
        manager = new McpManager();

        manager.checkServerSupport(null);
        manager.checkServerSupport(harness(false));

        assertTrue(manager.getServerConfig().isEmpty(),
                "a harness without MCP support must not start the server");
    }

    // ---- live server config -------------------------------------------------

    @Test
    void bearerModeIsTheDefaultAndSendsTheTokenInTheAuthorizationHeader() throws Exception {
        preferencesEnabled();
        manager = new McpManager();

        manager.start();
        manager.waitForReady().get(15, TimeUnit.SECONDS);

        List<Map<String, Object>> config = manager.getServerConfig();
        assertEquals(1, config.size(), "running server should produce one config entry");
        Map<String, Object> entry = config.get(0);
        assertEquals("http", entry.get("type"));
        assertEquals("nb", entry.get("name"));
        assertFalse(((String) entry.get("url")).contains("?token="),
                "Bearer mode must keep the token out of the URL");
        List<Map<String, Object>> headers = headers(entry);
        assertEquals(1, headers.size(), "Bearer mode needs one Authorization header");
        assertEquals("Authorization", headers.get(0).get("name"));
        String value = (String) headers.get(0).get("value");
        assertTrue(value.startsWith("Bearer "), value);
        assertTrue(value.length() > "Bearer ".length(), "token must follow the scheme: " + value);
    }

    @Test
    void queryModePutsTheTokenInTheUrl() throws Exception {
        preferencesEnabled();
        manager = new McpManager();
        manager.setMcpAuthMode(McpAuthMode.QUERY);

        manager.start();
        manager.waitForReady().get(15, TimeUnit.SECONDS);

        Map<String, Object> entry = manager.getServerConfig().get(0);
        assertTrue(((String) entry.get("url")).contains("?token="),
                "query mode must carry the token in the URL");
        assertEquals(List.of(), entry.get("headers"));
    }

    @Test
    void noneModeSendsNoToken() throws Exception {
        preferencesEnabled();
        manager = new McpManager();
        manager.setMcpAuthMode(McpAuthMode.NONE);

        manager.start();
        manager.waitForReady().get(15, TimeUnit.SECONDS);

        Map<String, Object> entry = manager.getServerConfig().get(0);
        assertFalse(((String) entry.get("url")).contains("?token="),
                "tokenless mode must not put a token in the URL");
        assertEquals(List.of(), entry.get("headers"));
    }

    @Test
    void authModeFlipUpdatesTheLiveServer() throws Exception {
        preferencesEnabled();
        manager = new McpManager();
        manager.start();
        manager.waitForReady().get(15, TimeUnit.SECONDS);

        manager.setMcpAuthMode(McpAuthMode.QUERY);
        Map<String, Object> query = manager.getServerConfig().get(0);
        String queryUrl = (String) query.get("url");
        assertTrue(queryUrl.contains("?token="), "mode flip must reach the URL");
        assertEquals(List.of(), query.get("headers"));
        assertEquals(200, post(queryUrl, null), "the live server must accept the query token");

        manager.setMcpAuthMode(McpAuthMode.BEARER);
        Map<String, Object> bearer = manager.getServerConfig().get(0);
        String bearerUrl = (String) bearer.get("url");
        assertFalse(bearerUrl.contains("?token="), "Bearer must drop the URL token");
        List<Map<String, Object>> bearerHeaders = headers(bearer);
        assertFalse(bearerHeaders.isEmpty(), "Bearer must add the Authorization header");
        assertEquals(200, post(bearerUrl, (String) bearerHeaders.get(0).get("value")),
                "the live server must accept the Bearer header");
        assertEquals(403, post(queryUrl, null),
                "the query token must stop working after the flip");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> headers(Map<String, Object> entry) {
        return (List<Map<String, Object>>) entry.get("headers");
    }

    private static int post(String url, String authorization) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"));
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return HttpClient.newHttpClient()
                .send(builder.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void checkServerSupportStartsServerForMcpHarness() throws Exception {
        preferencesEnabled();
        manager = new McpManager();

        manager.checkServerSupport(harness(true));
        manager.waitForReady().get(15, TimeUnit.SECONDS);

        List<Map<String, Object>> config = manager.getServerConfig();
        assertEquals(1, config.size(), "MCP-capable harness should start the server");
        assertFalse(((String) config.get(0).get("url")).contains("?token="),
                "default Bearer config keeps the token out of the URL");
    }

    @Test
    void catalogBaseHarnessAdvertisesMcpSupport() {
        // OpenCode is the canonical auth-capable harness; PI-family is not.
        // Guard the catalog flag the manager's callers rely on.
        assertTrue(HarnessCatalog.OPENCODE.supportsMcpServer());
    }
}
