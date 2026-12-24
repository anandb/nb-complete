package github.anandb.netbeans.mcp;

import org.apache.commons.lang3.exception.ExceptionUtils;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.PluginSettings;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;
import java.util.prefs.Preferences;
import org.openide.util.NbPreferences;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.McpAuthMode;
import github.anandb.netbeans.model.McpServerStatus;

public class McpManager {
    private static final Logger LOG = Logger.from(McpManager.class);

    private final ExecutorService mcpStartExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "McpStart");
        t.setDaemon(true);
        return t;
    });

    private McpServer mcpServer;
    private final AtomicBoolean mcpDisabled = new AtomicBoolean(false);

    /** How session configs authenticate to the embedded server: none, URL
     *  query token, or Authorization Bearer. Set by the manager before the
     *  server starts, from the configured harness. */
    private volatile McpAuthMode mcpAuthMode = McpAuthMode.BEARER;
    private CompletableFuture<Void> serverStartFuture;
    private volatile CompletableFuture<Void> readyFuture = new CompletableFuture<>();

    /** Why the last start attempt failed, for the session-start receipt; null when none. */
    private volatile String startFailure;

    /** Thread running the server start task — used for explicit interruption
     *  on stop(), since CompletableFuture.cancel(true) only completes the
     *  future exceptionally without interrupting the running task. */
    private volatile Thread startThread;

    /** Listens for the MCP server preference toggle and tears down the
     *  embedded MCP server when the user disables it. */
    private final PreferenceChangeListener prefListener = this::onPreferenceChanged;

    public McpManager() {
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        prefs.addPreferenceChangeListener(prefListener);
    }

    private void onPreferenceChanged(PreferenceChangeEvent evt) {
        if (!PreferenceKeys.MCP_SERVER_ENABLED.equals(evt.getKey())) {
            return;
        }
        boolean enabled = evt.getNewValue() == null || Boolean.parseBoolean(evt.getNewValue());
        if (!enabled) {
            LOG.info("MCP server preference disabled — stopping embedded MCP server");
            stop();
        }
    }

    public void start() {
        LOG.info("McpManager.start() called, disabled={0}, preferenceEnabled={1}",
                mcpDisabled.get(), PluginSettings.isMcpServerEnabled());
        if (mcpDisabled.get() || !PluginSettings.isMcpServerEnabled()) {
            LOG.info("MCP disabled, completing ready future immediately");
            readyFuture.complete(null);
            return;
        }
        synchronized (this) {
            if (mcpServer != null || serverStartFuture != null) {
                LOG.info("MCP server already starting or started");
                return;
            }
            readyFuture = new CompletableFuture<>();
            // Resolve the configured port on the caller's thread: the start task runs on
            // another thread, where a test's static mock of PluginSettings is invisible.
            int port = PluginSettings.getMcpServerPort();
            LOG.info("Starting MCP server asynchronously on port {0}...", port);
            serverStartFuture = CompletableFuture.runAsync(() -> {
                startThread = Thread.currentThread();
                try {
                    McpServer server = null;
                    try {
                        LOG.info("Creating new McpServer instance...");
                        server = new McpServer(port);
                        server.setAuthMode(mcpAuthMode);
                        LOG.info("Starting MCP server...");
                        server.start();
                        synchronized (McpManager.this) {
                            mcpServer = server;
                            serverStartFuture = null;
                            startFailure = null;
                            LOG.info("MCP Server running at {0} (auth mode: {1})",
                                    server.getUrl(), mcpAuthMode);
                            // Complete inside the synchronized block to prevent a
                            // race where a concurrent start() replaces readyFuture
                            // between our null-out and the complete, which would
                            // prematurely complete the NEW future.
                            readyFuture.complete(null);
                        }
                    } catch (IOException e) {
                        LOG.warn("Failed to start MCP server: {0}", ExceptionUtils.getMessage(e));
                        startFailure = ExceptionUtils.getMessage(e);
                        if (server != null) {
                            server.stop();
                        }
                        synchronized (McpManager.this) {
                            serverStartFuture = null;
                            // Complete inside the synchronized block to prevent a
                            // race where a concurrent start() replaces readyFuture
                            // between our null-out and the complete, which would
                            // prematurely complete the NEW future.
                            readyFuture.complete(null);
                        }
                    }
                } finally {
                    startThread = null;
                }
            }, mcpStartExecutor);
            LOG.info("MCP server start task submitted to async executor");
        }
    }

    public CompletableFuture<Void> waitForReady() {
        return readyFuture;
    }

    /** Selects how MCP clients present the per-instance token. The live server
     *  (if any) is updated immediately so enforcement and the config handed out
     *  in session configs always switch together. */
    public synchronized void setMcpAuthMode(McpAuthMode mode) {
        McpAuthMode next = mode != null ? mode : McpAuthMode.BEARER;
        boolean changed = next != this.mcpAuthMode;
        this.mcpAuthMode = next;
        McpServer server = this.mcpServer;
        if (server != null) {
            server.setAuthMode(next);
        }
        if (changed) {
            LOG.info("MCP auth mode set to {0}", next);
        }
    }

    public void stop() {
        synchronized (this) {
            if (serverStartFuture != null) {
                // Interrupt the running start thread — CompletableFuture.cancel(true)
                // only completes the future exceptionally without interrupting.
                Thread t = startThread;
                if (t != null) {
                    t.interrupt();
                }
                serverStartFuture.cancel(true);
                serverStartFuture = null;
            }
            if (mcpServer != null) {
                try {
                    mcpServer.stop();
                } catch (Exception e) {
                    LOG.warn("Error stopping MCP server: {0}", ExceptionUtils.getMessage(e));
                } finally {
                    mcpServer = null;
                }
            }
        }
        // Do NOT shut down mcpStartExecutor — it uses daemon threads and
        // must remain alive for restartServer() to submit new tasks.
    }

    public void disable() {
        if (mcpDisabled.compareAndSet(false, true)) {
            LOG.warn("Disabling MCP servers for remainder of this process");
            stop();
            readyFuture.complete(null);
        }
    }

    public boolean isDisabled() {
        return mcpDisabled.get();
    }

    public List<Map<String, Object>> getServerConfig() {
        List<Map<String, Object>> mcpServerList = new ArrayList<>();
        // The latch (a harness that rejected the MCP config) drops every server:
        // the no-MCP retry must be clean. The preference toggle governs only the
        // internal Beanbot server — the user's own servers still go out.
        if (mcpDisabled.get()) {
            return mcpServerList;
        }
        if (PluginSettings.isMcpServerEnabled()) {
            synchronized (this) {
                if (mcpServer != null && mcpServer.isRunning()) {
                    String url = mcpServer.getUrl();
                    List<Map<String, Object>> headers = List.of();
                    switch (mcpAuthMode) {
                        case QUERY -> url = url + "?" + McpAuthMode.TOKEN_PARAMETER + "="
                                + mcpServer.getAuthToken();
                        case BEARER -> headers = List.of(Map.of(
                                "name", "Authorization",
                                "value", McpAuthMode.BEARER_SCHEME + " " + mcpServer.getAuthToken()));
                        case NONE -> { }
                    }
                    mcpServerList.add(Map.of(
                            "headers", headers,
                            "type", "http",
                            "name", "nb",
                            "url", url
                    ));
                }
            }
        }
        // User-supplied servers follow the internal entry and are sent even when the
        // embedded server is disabled or failed to start, so an extra server does
        // not depend on it.
        mcpServerList.addAll(ExtraMcpServers.parseStored(PluginSettings.getExtraMcpServers()));
        return mcpServerList;
    }

    /**
     * Read-only state of the embedded server for the session-start receipt. The detail is a
     * bound host and port with any query string, fragment and userinfo stripped (auth modes
     * can carry the token in any of them) or the start failure reason, truncated for one chat line.
     */
    public McpServerStatus embeddedServerStatus() {
        if (!PluginSettings.isMcpServerEnabled()) {
            return new McpServerStatus("nb", "http", McpServerStatus.State.OFF, "");
        }
        McpServer server;
        synchronized (this) {
            server = mcpServer;
        }
        if (server != null && server.isRunning()) {
            return new McpServerStatus("nb", "http", McpServerStatus.State.READY, hostAndPort(server.getUrl()));
        }
        String failure = startFailure;
        if (failure != null) {
            return new McpServerStatus("nb", "http", McpServerStatus.State.FAILED, truncate(failure));
        }
        return new McpServerStatus("nb", "http", McpServerStatus.State.STARTING, "");
    }

    private static String hostAndPort(String url) {
        if (url == null) {
            return "";
        }
        // Cut the query (QUERY auth mode puts the token there) and any fragment.
        int end = url.length();
        int query = url.indexOf('?');
        int fragment = url.indexOf('#');
        if (query >= 0) {
            end = query;
        }
        if (fragment >= 0 && fragment < end) {
            end = fragment;
        }
        String base = url.substring(0, end);
        // Strip credentials: userinfo survives the query cut and would leak a token.
        int scheme = base.indexOf("://");
        if (scheme >= 0) {
            int slash = base.indexOf('/', scheme + 3);
            int at = base.indexOf('@');
            if (at > scheme + 3 && (slash < 0 || at < slash)) {
                base = base.substring(0, scheme + 3) + base.substring(at + 1);
            }
        }
        return base;
    }

    private static String truncate(String message) {
        String single = message == null ? "" : message.replace('\n', ' ').strip();
        return single.length() <= 160 ? single : single.substring(0, 160) + "…";
    }

    public synchronized McpTools getMcpTools() {
        if (mcpServer == null) {
            return null;
        }

        return mcpServer.getMcpTools();
    }

    public synchronized void checkServerSupport(Harness caps) {
        if (caps == null || !caps.supportsMcpServer()) {
            return;
        }

        if (!mcpDisabled.get() && PluginSettings.isMcpServerEnabled() && mcpServer == null && serverStartFuture == null) {
            LOG.info("Starting MCP server");
            start();
        }
    }
}
