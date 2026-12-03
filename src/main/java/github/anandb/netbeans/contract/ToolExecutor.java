package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.McpAuthMode;
import github.anandb.netbeans.model.McpServerStatus;

/**
 * Port for MCP tool execution capabilities.
 * Replaces the upward dependency from manager/ to mcp/McpManager.
 */
@HexagonalPort
public interface ToolExecutor {

    /** Starts the MCP tool server. */
    void start();

    /**
     * Selects how the embedded MCP server authenticates clients: no token, the
     * token in the URL query, or an {@code Authorization: Bearer} header. The
     * mode comes from the configured harness and must be set before
     * {@link #start()}.
     *
     * @param mode auth mode the server advertises and enforces
     */
    void setMcpAuthMode(McpAuthMode mode);

    /** Stops the MCP tool server. */
    void stop();

    /**
     * Returns a CompletableFuture that completes when the server is ready.
     */
    CompletableFuture<Void> waitForReady();

    /**
     * Permanently disables MCP for the process lifetime.
     */
    void disable();

    /**
     * Returns true if MCP has been disabled.
     */
    boolean isDisabled();

    /**
     * Ensures the embedded MCP server is started when the agent supports it.
     * @param capabilities agent capabilities derived from the handshake
     */
    void checkServerSupport(Harness capabilities);

    /**
     * Returns the MCP server configuration to include in session prompts.
     * @return server configuration list
     */
    List<Map<String, Object>> getServerConfig();

    /**
     * Read-only state of the embedded Beanbot server, for the session-start receipt. The detail
     * carries a bound host and port (never a token) or the start failure reason.
     */
    McpServerStatus embeddedServerStatus();
}
