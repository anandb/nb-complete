package github.anandb.netbeans.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.mcp.input.AddTaskInput;
import github.anandb.netbeans.model.McpAuthMode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openide.util.RequestProcessor;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Unit tests for {@link MessageServlet}: the token-auth gate (constant-time
 * compare, 403 on missing/invalid token) and the localhost-only CORS policy.
 * The authorized request path is covered end-to-end by
 * {@link McpServerHttpTest}.
 */
class MessageServletTest {

    private static final String TOKEN = "test-secret-token";

    private RequestProcessor asyncExecutor;
    private McpTools mcpTools;

    @BeforeEach
    void setUp() {
        asyncExecutor = new RequestProcessor(MessageServletTest.class);
        mcpTools = new McpTools();
    }

    @AfterEach
    void tearDown() {
        asyncExecutor.stop();
    }

    private MessageServlet servlet(McpAuthMode mode) {
        return new MessageServlet(asyncExecutor, mcpTools, TOKEN, () -> mode);
    }

    private static class Captured {
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final StringWriter body = new StringWriter();

        Captured() throws Exception {
            when(response.getWriter()).thenReturn(new PrintWriter(body, true));
            when(request.getRequestURI()).thenReturn("/mcp");
        }
    }

    // ---- token auth ---------------------------------------------------------

    @Test
    void rejectsBearerRequestWithWrongScheme() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Authorization")).thenReturn("Basic " + TOKEN);

        servlet(McpAuthMode.BEARER).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        assertTrue(c.body.toString().contains("Unauthorized"));
    }

    @Test
    void rejectsBearerRequestWithBareToken() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Authorization")).thenReturn(TOKEN);

        servlet(McpAuthMode.BEARER).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        assertTrue(c.body.toString().contains("Unauthorized"));
    }

    @Test
    void rejectsWhenAuthModeSupplierReturnsNull() throws Exception {
        Captured c = new Captured();

        new MessageServlet(asyncExecutor, mcpTools, TOKEN, () -> null).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        assertTrue(c.body.toString().contains("Unauthorized"));
    }

    @Test
    void rejectsQueryRequestWithoutToken() throws Exception {
        Captured c = new Captured();
        when(c.request.getParameter("token")).thenReturn(null);

        servlet(McpAuthMode.QUERY).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        verify(c.response).setContentType("application/json");
        assertTrue(c.body.toString().contains("\"code\":-32001"),
                "403 body should carry the JSON-RPC unauthorized code: " + c.body);
        assertTrue(c.body.toString().contains("Unauthorized"),
                "403 body should say Unauthorized: " + c.body);
    }

    @Test
    void rejectsQueryRequestWithWrongToken() throws Exception {
        Captured c = new Captured();
        when(c.request.getParameter("token")).thenReturn("wrong-token");

        servlet(McpAuthMode.QUERY).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        assertTrue(c.body.toString().contains("Unauthorized"));
    }

    @Test
    void rejectsBearerRequestWithoutHeader() throws Exception {
        Captured c = new Captured();
        when(c.request.getParameter("token")).thenReturn(TOKEN);

        servlet(McpAuthMode.BEARER).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        assertTrue(c.body.toString().contains("Unauthorized"));
    }

    @Test
    void rejectsBearerRequestWithWrongToken() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Authorization")).thenReturn("Bearer wrong-token");

        servlet(McpAuthMode.BEARER).doPost(c.request, c.response);

        verify(c.response).setStatus(403);
        assertTrue(c.body.toString().contains("Unauthorized"));
    }

    @Test
    void noneModeSkipsAuth() throws Exception {
        Captured c = new Captured();
        when(c.request.getParameter("token")).thenReturn(null);
        when(c.request.getHeader("Authorization")).thenReturn("Bearer wrong-token");
        // The authorized path continues into the async pipeline; we only need
        // to prove the 403 gate was NOT taken. startAsync must be reached.
        AsyncContext ctx = mock(AsyncContext.class);
        when(c.request.startAsync()).thenReturn(ctx);
        when(ctx.getResponse()).thenReturn(c.response);
        when(c.request.getReader()).thenReturn(
                new BufferedReader(new StringReader("{}")));

        servlet(McpAuthMode.NONE).doPost(c.request, c.response);

        verify(c.request).startAsync();
        verify(c.response, never()).setStatus(403);
        verify(ctx, timeout(5000)).complete();
        verify(c.response, timeout(5000)).setStatus(400);
    }

    // ---- tool errors --------------------------------------------------------

    @Test
    void marksFatalToolErrorsAsMcpErrors() throws Exception {
        mcpTools.registerTool("boom", "always fails", ToolSchema.object().build(),
                new ToolExecutor<AddTaskInput, Map<String, Object>>(AddTaskInput.class) {
                    @Override
                    Map<String, Object> execute(AddTaskInput args) {
                        return Map.of("status", "error", "message", "no repository", "fatal", true);
                    }
                });

        String body = callTool("boom");

        assertTrue(body.contains("\"isError\":true"), body);
        assertTrue(body.contains("no repository"), body);
    }

    @Test
    void leavesValidationErrorsWithoutTheErrorFlag() throws Exception {
        mcpTools.registerTool("validate", "rejects input", ToolSchema.object().build(),
                new ToolExecutor<AddTaskInput, Map<String, Object>>(AddTaskInput.class) {
                    @Override
                    Map<String, Object> execute(AddTaskInput args) {
                        return Map.of("status", "error", "message", "summary is required");
                    }
                });

        String body = callTool("validate");

        assertTrue(body.contains("summary is required"), body);
        assertFalse(body.contains("isError"), body);
    }

    @Test
    void leavesSuccessfulToolResultsWithoutTheErrorFlag() throws Exception {
        mcpTools.registerTool("fine", "works", ToolSchema.object().build(),
                new ToolExecutor<AddTaskInput, Map<String, Object>>(AddTaskInput.class) {
                    @Override
                    Map<String, Object> execute(AddTaskInput args) {
                        return Map.of("status", "ok");
                    }
                });

        String body = callTool("fine");

        assertTrue(body.contains("\"status\":\"ok\""), body);
        assertFalse(body.contains("isError"), body);
    }

    @Test
    void wrapsArrayToolResponseUnderStructuredContentItems() throws Exception {
        mcpTools.registerTool("list_items", "returns a list", ToolSchema.object().build(),
                new ToolExecutor<AddTaskInput, List<String>>(AddTaskInput.class) {
                    @Override
                    List<String> execute(AddTaskInput args) {
                        return List.of("one", "two");
                    }
                });

        JsonNode root = MapperSupplier.get().readTree(callTool("list_items"));

        assertEquals(2, root.at("/result/structuredContent/items").size());
        assertEquals("one", root.at("/result/structuredContent/items/0").asText());
        assertEquals("[\"one\",\"two\"]", root.at("/result/content/0/text").asText());
    }

    @Test
    void allowsToolResponseBetweenOneAndTwoMegabytes() throws Exception {
        String payload = "x".repeat(1_200_000);
        mcpTools.registerTool("large_ok", "returns 1.2 MB", ToolSchema.object().build(),
                new ToolExecutor<AddTaskInput, Map<String, Object>>(AddTaskInput.class) {
                    @Override
                    Map<String, Object> execute(AddTaskInput args) {
                        return Map.of("data", payload);
                    }
                });

        JsonNode root = MapperSupplier.get().readTree(callTool("large_ok"));

        assertEquals(payload, root.at("/result/structuredContent/data").asText());
        assertTrue(root.at("/error").isMissingNode(), "expected success response");
    }

    @Test
    void rejectsToolResponseExceedingTwoMegabytesAsExecutionFailure() throws Exception {
        String payload = "x".repeat(2_097_153);
        mcpTools.registerTool("too_big", "exceeds 2 MB", ToolSchema.object().build(),
                new ToolExecutor<AddTaskInput, Map<String, Object>>(AddTaskInput.class) {
                    @Override
                    Map<String, Object> execute(AddTaskInput args) {
                        return Map.of("data", payload);
                    }
                });

        JsonNode root = MapperSupplier.get().readTree(callTool("too_big"));

        assertEquals(-32603, root.at("/error/code").asInt());
        assertEquals("Tool execution failed", root.at("/error/message").asText());
    }

    @Test
    void resourcesListAndReadReturnExpectedJsonRpcPayloads() throws Exception {
        JsonNode listRoot = MapperSupplier.get().readTree(postRaw(
                "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"resources/list\"}"));
        assertTrue(listRoot.at("/result/resources").isArray());
        assertEquals(0, listRoot.at("/result/resources").size());

        JsonNode missingUri = MapperSupplier.get().readTree(postRaw(
                "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"resources/read\",\"params\":{}}"));
        assertEquals(-32602, missingUri.at("/error/code").asInt());

        JsonNode unknownUri = MapperSupplier.get().readTree(postRaw(
                "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"resources/read\",\"params\":{\"uri\":\"file:///nope\"}}"));
        assertEquals(-32602, unknownUri.at("/error/code").asInt());
        assertTrue(unknownUri.at("/error/message").asText().contains("file:///nope"));
    }

    /** Runs one JSON-RPC tools/call through the servlet and returns the written body. */
    private String callTool(String name) throws Exception {
        return postRaw("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"" + name + "\",\"arguments\":{}}}");
    }

    private String postRaw(String jsonBody) throws Exception {
        Captured c = new Captured();
        AsyncContext ctx = mock(AsyncContext.class);
        when(c.request.startAsync()).thenReturn(ctx);
        when(ctx.getResponse()).thenReturn(c.response);
        when(ctx.getRequest()).thenReturn(c.request);
        when(c.request.getReader()).thenReturn(new BufferedReader(new StringReader(jsonBody)));

        servlet(McpAuthMode.NONE).doPost(c.request, c.response);

        verify(ctx, timeout(5000)).complete();
        return c.body.toString();
    }

    // ---- CORS ---------------------------------------------------------------

    @Test
    void doOptionsAllowsLocalhostOrigin() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Origin")).thenReturn("http://localhost:4200");

        servlet(McpAuthMode.NONE).doOptions(c.request, c.response);

        verify(c.response).setHeader("Access-Control-Allow-Origin", "http://localhost:4200");
        verify(c.response).setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
        verify(c.response).setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
    }

    @Test
    void doOptionsAllowsLoopbackOrigin() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Origin")).thenReturn("http://127.0.0.1:8080");

        servlet(McpAuthMode.NONE).doOptions(c.request, c.response);

        verify(c.response).setHeader("Access-Control-Allow-Origin", "http://127.0.0.1:8080");
    }

    @Test
    void doOptionsOmitsCorsHeaderForRemoteOrigin() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Origin")).thenReturn("https://evil.example.com");

        servlet(McpAuthMode.NONE).doOptions(c.request, c.response);

        verify(c.response, never())
                .setHeader(eq("Access-Control-Allow-Origin"), any());
    }

    @Test
    void doOptionsAllowsMissingOriginHeader() throws Exception {
        Captured c = new Captured();
        when(c.request.getHeader("Origin")).thenReturn(null);

        servlet(McpAuthMode.NONE).doOptions(c.request, c.response);

        verify(c.response).setHeader("Access-Control-Allow-Origin", "*");
    }
}
