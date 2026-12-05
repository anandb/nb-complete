package github.anandb.netbeans.mcp;

import org.apache.commons.lang3.exception.ExceptionUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Level;

import github.anandb.netbeans.model.McpAuthMode;
import github.anandb.netbeans.support.MapperSupplier;
import github.anandb.netbeans.support.PluginSettings;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Logger;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

class MessageServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    private static final Logger LOG = Logger.from(MessageServlet.class);
    private static final String MCP_PROTOCOL_VERSION = "2025-03-26";
    private static final String SERVER_NAME = "nb-mcp";
    private static final String SERVER_VERSION = "1.0.0";
    /** The advertised MCP endpoint. Other paths are also served (see
     *  {@link McpServer}) to tolerate clients configured with a bare origin. */
    private static final String CANONICAL_PATH = "/mcp";

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private final transient RequestProcessor asyncExecutor;
    private final transient McpTools mcpTools;
    private final transient String token;
    /** Read per-request so a mid-flight mode change takes effect immediately. */
    private final transient Supplier<McpAuthMode> authMode;
    /** Set on the first request served at a non-canonical path, so a
     *  misconfigured client is reported once per server start, not per request. */
    private final transient AtomicBoolean misroutedPathLogged = new AtomicBoolean();

    MessageServlet(RequestProcessor asyncExecutor, McpTools mcpTools,
                   String token, Supplier<McpAuthMode> authMode) {
        this.asyncExecutor = asyncExecutor;
        this.mcpTools = mcpTools;
        this.token = token;
        this.authMode = authMode;
    }

    /** Verifies the credential location the configured mode advertises. */
    private boolean isAuthorized(HttpServletRequest request, McpAuthMode mode) {
        if (mode == null) {
            return false;
        }
        return switch (mode) {
            case NONE -> true;
            case QUERY -> matchesToken(request.getParameter(McpAuthMode.TOKEN_PARAMETER));
            case BEARER -> matchesToken(bearerToken(request.getHeader("Authorization")));
        };
    }

    /** Constant-time comparison of a presented token with this server's token. */
    private boolean matchesToken(String presented) {
        return presented != null && MessageDigest.isEqual(
                presented.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }

    /** Extracts the token from {@code Bearer <token>}; null for any other scheme. */
    private static String bearerToken(String header) {
        if (header == null) {
            return null;
        }
        String value = header.trim();
        int split = 0;
        while (split < value.length() && !Character.isWhitespace(value.charAt(split))) {
            split++;
        }
        if (split != McpAuthMode.BEARER_SCHEME.length()
                || !value.regionMatches(true, 0, McpAuthMode.BEARER_SCHEME, 0, split)) {
            return null;
        }
        String token = value.substring(split).trim();
        return token.isEmpty() ? null : token;
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        // Verify the credential where the configured mode advertises it. The
        // comparison is constant-time so a wrong token cannot be guessed by timing.
        McpAuthMode mode = authMode.get();
        if (!isAuthorized(request, mode)) {
            String expected = mode == null ? "a valid auth mode" : mode.credentialLocation();
            LOG.warn("MCP request rejected: missing or invalid credentials (mode {0}, expected {1})",
                    mode, expected);
            response.setStatus(403);
            response.setContentType("application/json");
            response.getWriter().write(MAPPER.writeValueAsString(jsonRpcError(-32001, "Unauthorized")));
            return;
        }

        long start = System.nanoTime();
        LOG.fine("MCP request received: {0} {1}", request.getMethod(), request.getRequestURI());

        // A client pointed at the bare origin (or any other path) is still
        // served, but it is misconfigured. Report that once per server start so
        // the wrong URL is diagnosable without repeating on every request.
        String path = request.getRequestURI();
        if (!CANONICAL_PATH.equals(path) && misroutedPathLogged.compareAndSet(false, true)) {
            LOG.info("MCP request served at {0}; the client is likely configured with the wrong URL — "
                    + "the advertised endpoint is {1}", path, CANONICAL_PATH);
        }

        AsyncContext asyncContext = request.startAsync();
        asyncContext.setTimeout(PluginSettings.getSessionIdleTimeout() * 1000L);

        asyncExecutor.post(() -> {
            boolean isToolsCall = false;
            try {
                StringBuilder body = new StringBuilder();
                String line;
                while ((line = request.getReader().readLine()) != null) {
                    body.append(line);
                }

                JsonNode req = MAPPER.readTree(body.toString());
                if (!req.has("method")) {
                    HttpServletResponse httpResp = (HttpServletResponse) asyncContext.getResponse();
                    httpResp.setContentType("application/json");
                    httpResp.setStatus(400);
                    httpResp.getWriter().write(MAPPER.writeValueAsString(
                            jsonRpcError(-32600, "Missing required field: method")));
                    return;
                }
                String method = req.get("method").asText();
                JsonNode params = req.get("params");
                boolean isNotification = !req.has("id");
                // Preserve the original id node (may be string or number per
                // JSON-RPC spec). Converting to long would silently turn string
                // ids into 0, breaking client response correlation.
                JsonNode idNode = isNotification ? null : req.get("id");

                LOG.fine("MCP method: {0} (id={1})", method, idNode);

                isToolsCall = !isNotification && "tools/call".equals(method);

                if (!isNotification) {
                    ObjectNode resp = MAPPER.createObjectNode();
                    resp.put("jsonrpc", "2.0");
                    resp.set("id", idNode);

                    if ("tools/call".equals(method)) {
                        // tools/call handles response asynchronously with minimum delay
                        handleToolsCallAsync(params, resp, asyncContext, start);
                        return; // response will be sent by handleToolsCallAsync, which must complete the context
                    }

                    try {
                        handleRequest(method, params, resp);
                    } catch (Exception e) {
                        LOG.log(Level.SEVERE, "Error handling MCP method: {0}: {1}", new Object[]{method, ExceptionUtils.getMessage(e)});
                        LOG.log(Level.FINE, "Exception details", e);
                        ObjectNode error = MAPPER.createObjectNode();
                        error.put("code", -32603);
                        error.put("message", "Internal error");
                        resp.set("error", error);
                    }

                    writeResponse(asyncContext, resp);
                    long durationMs = (System.nanoTime() - start) / 1_000_000;
                    LOG.fine("MCP response sent: {0} in {1}ms", method, durationMs);
                } else {
                    handleNotification(method, params);
                    HttpServletResponse httpResp = (HttpServletResponse) asyncContext.getResponse();
                    httpResp.setStatus(HttpServletResponse.SC_ACCEPTED);
                }

            } catch (Exception e) {
                LOG.log(Level.SEVERE, "Error handling MCP message", e);
                try {
                    HttpServletResponse httpResp = (HttpServletResponse) asyncContext.getResponse();
                    httpResp.setContentType("application/json");
                    httpResp.setStatus(500);
                    httpResp.getWriter().write(MAPPER.writeValueAsString(
                            jsonRpcError(-32603, "Internal error")));
                } catch (IOException ex) {
                    LOG.log(Level.WARNING, "Failed to write error response", ex);
                }
                // If the tools/call path threw before scheduling its own response,
                // handleToolsCallAsync will never complete the context. Complete it
                // here so the request does not hang until the async timeout. The
                // finally block below skips complete() when isToolsCall is true, so
                // there is no double completion.
                if (isToolsCall) {
                    asyncContext.complete();
                }
            } finally {
                long durationMs = (System.nanoTime() - start) / 1_000_000;
                LOG.fine("MCP request completed in {0}ms", durationMs);
                if (!isToolsCall) {
                    asyncContext.complete();
                }
            }
        });
    }

    /**
     * Handles tools/call asynchronously on the RequestProcessor thread.
     * The response is sent immediately after tool execution completes.
     */
    private void handleToolsCallAsync(JsonNode params, ObjectNode resp, AsyncContext asyncContext, long requestStart) {
        if (params == null || !params.has("name")) {
            try {
                writeError(asyncContext, resp, -32602, "Missing required parameter: name");
            } catch (IOException e) {
                LOG.log(Level.SEVERE, "Failed to write error response", e);
            }
            return;
        }

        String name = params.get("name").asText();
        JsonNode arguments = params.has("arguments") ? params.get("arguments") : MAPPER.createObjectNode();

        asyncExecutor.post(() -> {
            try {
                long toolStart = System.nanoTime();
                JsonNode toolResponse = mcpTools.callTool(name, arguments);
                long toolElapsed = (System.nanoTime() - toolStart) / 1_000_000;
                long totalElapsed = (System.nanoTime() - requestStart) / 1_000_000;

                // Build result (cheap, no blocking)
                ObjectNode result = MAPPER.createObjectNode();
                // structuredContent expects a record (object), not an array.
                // Wrap array-type tool responses so the content is always an object.
                if (toolResponse.isArray()) {
                    ObjectNode wrapped = MAPPER.createObjectNode();
                    wrapped.set("items", toolResponse);
                    result.set("structuredContent", wrapped);
                } else {
                    result.set("structuredContent", toolResponse);
                    // A tool reports {"status":"error"} for expected validation failures too.
                    // Only a tool that marks the failure "fatal": true maps to isError, so the
                    // harness shows a failed call for real breakage without painting every
                    // "file not found" red.
                    if ("error".equals(toolResponse.path("status").asText(""))
                            && toolResponse.path("fatal").asBoolean(false)) {
                        result.put("isError", true);
                    }
                }
                ArrayNode contentNode = MAPPER.createArrayNode();
                ObjectNode contentElement = MAPPER.createObjectNode();
                contentElement.put("type", "text");
                contentElement.put("text", MAPPER.writeValueAsString(toolResponse));
                contentNode.add(contentElement);
                result.set("content", contentNode);
                resp.set("result", result);

                try {
                    writeResponse(asyncContext, resp);
                    LOG.fine("MCP tools/call completed: {0} (tool={1}ms, total={2}ms)", name, toolElapsed, totalElapsed);
                } catch (IOException e) {
                    LOG.log(Level.SEVERE, "Failed to write tools/call response", e);
                } finally {
                    asyncContext.complete();
                }
            } catch (IllegalArgumentException e) {
                LOG.log(Level.WARNING, "Tool call invalid params: {0}", ExceptionUtils.getMessage(e));
                scheduleErrorResponse(resp, asyncContext, -32602, "Invalid parameters");
            } catch (Exception e) {
                LOG.log(Level.SEVERE, "Tool execution failed: {0}", ExceptionUtils.getMessage(e));
                LOG.log(Level.FINE, "Tool exception details", e);
                scheduleErrorResponse(resp, asyncContext, -32603, "Tool execution failed");
            }
        });
    }

    private void scheduleErrorResponse(ObjectNode resp, AsyncContext ctx, int code, String message) {
        asyncExecutor.post(() -> {
            try {
                writeError(ctx, resp, code, message);
            } catch (IOException e) {
                LOG.log(Level.SEVERE, "Failed to write error response", e);
            }
        });
    }

    private void writeError(AsyncContext ctx, ObjectNode resp, int code, String message) throws IOException {
        ObjectNode error = MAPPER.createObjectNode();
        error.put("code", code);
        error.put("message", message);
        resp.set("error", error);
        writeResponse(ctx, resp);
        ctx.complete();
    }

    private void handleRequest(String method, JsonNode params, ObjectNode resp) {
        switch (method) {
            case "initialize" -> handleInitialize(params, resp);
            case "tools/list" -> handleToolsList(resp);
            case "ping" -> resp.set("result", MAPPER.createObjectNode());
            case "resources/list" -> handleResourcesList(resp);
            case "resources/read" -> handleResourcesRead(params, resp);
            case "resources/subscribe" -> resp.set("result", MAPPER.createObjectNode());
            case "resources/unsubscribe" -> resp.set("result", MAPPER.createObjectNode());
            default -> {
                ObjectNode error = MAPPER.createObjectNode();
                error.put("code", -32601);
                error.put("message", NbBundle.getMessage(MessageServlet.class, "MSG_MethodNotFound", method));
                resp.set("error", error);
            }
        }
    }

    private void handleNotification(String method, JsonNode params) {
        switch (method) {
            case "notifications/initialized" ->
                LOG.fine("MCP client initialized");
            case "notifications/cancelled" ->
                LOG.fine("MCP client cancelled: {0}", params);
            case "notifications/tools/list_changed" ->
                LOG.fine("MCP client notified tool list changed");
            default ->
                LOG.fine("MCP unhandled notification: {0}", method);
        }
    }

    private void handleInitialize(JsonNode params, ObjectNode resp) {
        String clientName = "unknown";
        String clientVersion = "unknown";
        if (params != null && params.has("clientInfo")) {
            JsonNode info = params.get("clientInfo");
            clientName = info.has("name") ? info.get("name").asText() : clientName;
            clientVersion = info.has("version") ? info.get("version").asText() : clientVersion;
        }
        LOG.info("MCP initialize from {0} v{1}", clientName, clientVersion);

        ObjectNode result = MAPPER.createObjectNode();
        result.put("protocolVersion", MCP_PROTOCOL_VERSION);

        ObjectNode capabilities = MAPPER.createObjectNode();
        ObjectNode tools = MAPPER.createObjectNode();
        tools.put("listChanged", true);
        capabilities.set("tools", tools);
        ObjectNode resources = MAPPER.createObjectNode();
        resources.put("listChanged", false);
        capabilities.set("resources", resources);
        result.set("capabilities", capabilities);

        ObjectNode serverInfo = MAPPER.createObjectNode();
        serverInfo.put("name", SERVER_NAME);
        serverInfo.put("version", SERVER_VERSION);
        result.set("serverInfo", serverInfo);

        resp.set("result", result);
    }

    private void handleToolsList(ObjectNode resp) {
        long start = System.nanoTime();
        LOG.fine("MCP tools/list request");
        ObjectNode result = MAPPER.createObjectNode();
        result.set("tools", mcpTools.getToolList());
        resp.set("result", result);
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        LOG.fine("MCP tools/list completed in {0}ms, tools={1}", durationMs, mcpTools.toolCount());
    }

    private void handleResourcesList(ObjectNode resp) {
        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode resources = MAPPER.createArrayNode();

        result.set("resources", resources);
        resp.set("result", result);
    }

    private void handleResourcesRead(JsonNode params, ObjectNode resp) {
        if (params == null || !params.has("uri")) {
            ObjectNode error = MAPPER.createObjectNode();
            error.put("code", -32602);
            error.put("message", "Missing required parameter: uri");
            resp.set("error", error);
            return;
        }

        String uri = params.get("uri").asText();
        ObjectNode error = MAPPER.createObjectNode();
        error.put("code", -32602);
        error.put("message", "Unknown resource: " + uri);
        resp.set("error", error);
    }

    private static ObjectNode jsonRpcError(int code, String message) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("jsonrpc", "2.0");
        ObjectNode error = MAPPER.createObjectNode();
        error.put("code", code);
        error.put("message", message);
        root.set("error", error);
        return root;
    }

    private void writeResponse(AsyncContext asyncContext, ObjectNode resp) throws IOException {
        HttpServletResponse httpResp = (HttpServletResponse) asyncContext.getResponse();
        httpResp.setContentType("application/json");
        httpResp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        applyCorsHeaders((HttpServletRequest) asyncContext.getRequest(), httpResp);
        httpResp.getWriter().write(MAPPER.writeValueAsString(resp));
    }

    @Override
    protected void doOptions(HttpServletRequest request, HttpServletResponse response) {
        applyCorsHeaders(request, response);
        response.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
        response.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
    }

    /** Applies CORS headers restricted to localhost origins. The MCP server
     *  only serves the local IDE plugin, so cross-origin requests from remote
     *  sites must be rejected. Requests without an Origin header (same-origin
     *  or non-browser clients) are always allowed. */
    private void applyCorsHeaders(HttpServletRequest request, HttpServletResponse response) {
        String origin = request.getHeader("Origin");
        if (origin == null) {
            // Same-origin or non-browser client (e.g. the IDE plugin) — allow.
            response.setHeader("Access-Control-Allow-Origin", "*");
        } else if (origin.startsWith("http://localhost:") || origin.startsWith("http://127.0.0.1:")
                || origin.startsWith("https://localhost:") || origin.startsWith("https://127.0.0.1:")) {
            response.setHeader("Access-Control-Allow-Origin", origin);
        }
        // Otherwise: no CORS header → browser blocks the response.
    }
}
