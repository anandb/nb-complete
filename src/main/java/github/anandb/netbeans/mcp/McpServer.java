package github.anandb.netbeans.mcp;

import static org.openide.util.NbBundle.getMessage;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.logging.Level;

import github.anandb.netbeans.model.McpAuthMode;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.stereotype.Boundary;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Logger;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;

@Boundary
public class McpServer {

    private static final Logger LOG = Logger.from(McpServer.class);
    private static final int MAX_THREADS = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final McpTools mcpTools = new McpTools();

    /** Per-instance random token; enforced by the servlet according to {@link #authMode}. */
    private final String token;

    /** Configured connector port; 0 lets the OS pick a free loopback port. */
    private final int port;
    private Server server;
    private ServerConnector connector;
    private RequestProcessor asyncExecutor;

    /** How clients present {@link #token}; fails closed until the manager sets
     *  the configured harness's mode before start. */
    private volatile McpAuthMode authMode = McpAuthMode.BEARER;

    /** Binds {@code port} on 127.0.0.1; 0 lets the OS pick a free port. */
    public McpServer(int port) {
        this.port = port;
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        token = sb.toString();
    }

    /** Sets how the servlet authenticates requests; {@link McpAuthMode#NONE} disables the check. */
    public void setAuthMode(McpAuthMode mode) {
        this.authMode = mode != null ? mode : McpAuthMode.BEARER;
    }

    public synchronized void start() throws IOException {
        if (server != null) {
            return;
        }

        asyncExecutor = new RequestProcessor("MCP-Async", MAX_THREADS, true);

        EditorToolProvider editorTools = new EditorToolProvider();
        editorTools.registerTools(mcpTools);

        FindTypeToolProvider findTypeTools = new FindTypeToolProvider();
        findTypeTools.registerTools(mcpTools);

        FindFileToolProvider findFileTools = new FindFileToolProvider();
        findFileTools.registerTools(mcpTools);

        StashDiffToolProvider stashDiffTool = new StashDiffToolProvider();
        stashDiffTool.registerTools(mcpTools);

        DiffRangeToolProvider diffRangeTool = new DiffRangeToolProvider();
        diffRangeTool.registerTools(mcpTools);

        ProjectToolProvider projectTools = new ProjectToolProvider();
        projectTools.registerTools(mcpTools);

        ComposerToolProvider composerTools = new ComposerToolProvider();
        composerTools.registerTools(mcpTools);

        PhpTestReportToolProvider phpTestReport = new PhpTestReportToolProvider();
        phpTestReport.registerTools(mcpTools);

        CoverageReportToolProvider coverageReportTools = new CoverageReportToolProvider();
        coverageReportTools.registerTools(mcpTools);

        FindPhpTypeToolProvider findPhpType = new FindPhpTypeToolProvider();
        findPhpType.registerTools(mcpTools);

        TaskToolProvider taskTools = new TaskToolProvider();
        taskTools.registerTools(mcpTools);

        FileSystemToolProvider fileSystemTools = new FileSystemToolProvider();
        fileSystemTools.registerTools(mcpTools);

        GitToolProvider gitTools = new GitToolProvider();
        gitTools.registerTools(mcpTools);

        HgToolProvider hgTools = new HgToolProvider();
        hgTools.registerTools(mcpTools);

        server = new Server(0);

        connector = new ServerConnector(server);
        connector.setHost("127.0.0.1");
        connector.setPort(port);
        // Clamp idle timeout: 0 or negative disables idle detection, which
        // leaks connections under load.  Minimum 30 s avoids undefined behaviour.
        int idleSec = PluginSettings.getSessionIdleTimeout();
        connector.setIdleTimeout(1000 * Math.max(30, idleSec));
        connector.setAcceptQueueSize(100);
        server.addConnector(connector);

        ServletContextHandler context = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
        context.setContextPath("/");

        // Serve the MCP endpoint at both /mcp and / to tolerate misconfigured
        // clients — many are configured with the bare origin (no path) or a
        // truncated URL. The same holder is mapped twice (verified: Jetty routes
        // "/mcp", "/", and every unmatched path to this servlet); MessageServlet
        // logs the wrong path once per start.
        ServletHolder mcpServlet = new ServletHolder(
                new MessageServlet(asyncExecutor, mcpTools, token, () -> authMode));
        context.addServlet(mcpServlet, "/mcp");
        context.addServlet(mcpServlet, "/");

        server.setHandler(context);
        try {
            server.start();
        } catch (Exception e) {
            throw new IOException(getMessage(McpServer.class, "ERR_StartJettyFailed"), e);
        }
        int actualPort = connector.getLocalPort();
        LOG.info("MCP server started on port {0}", actualPort);
    }

    public synchronized void stop() {
        if (server != null) {
            try {
                server.stop();
            } catch (Exception e) {
                LOG.log(Level.SEVERE, "Error stopping MCP server", e);
            }
            server = null;
            connector = null;
        }
        if (asyncExecutor != null) {
            asyncExecutor.stop();
            asyncExecutor = null;
        }
        LOG.info("MCP server stopped");
    }

    public synchronized boolean isRunning() {
        return server != null && server.isRunning();
    }

    public synchronized String getUrl() {
        if (connector == null) {
            return null;
        }
        return "http://127.0.0.1:" + connector.getLocalPort() + "/mcp";
    }

    /** Returns the per-instance token a client must present in its configured mode. */
    public String getAuthToken() {
        return token;
    }

    public McpTools getMcpTools() {
        return mcpTools;
    }
}
