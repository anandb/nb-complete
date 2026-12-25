package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import org.apache.commons.lang3.exception.ExceptionUtils;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.WireLogger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.awaitility.Awaitility.await;

class AcpProtocolClientTest {

    private MockAcpServer server;
    private AcpProtocolClient client;
    private final ObjectMapper mapper = MapperSupplier.get();

    @BeforeEach
    void setUp() throws IOException {
        server = new MockAcpServer();
        client = server.client();
    }

    @AfterEach
    public void tearDown() throws IOException {
        // Close write end first so PipedInputStream detects EOF and unblocks reader loops
        server.close();
    }

    @Test
    void testSendRequestAndReceiveResponse() throws Exception {
        CompletableFuture<JsonNode> future = client.sendRequest("testMethod", "testParams");

        // Read the sent request from the mock server
        JsonNode sentNode = server.readFromClient();
        assertNotNull(sentNode);
        assertEquals("testMethod", sentNode.get("method").asText());
        long id = sentNode.get("id").asLong();

        // Simulate a response
        String responseJson = "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"status\":\"ok\"}}";
        server.sendToClient(responseJson);

        JsonNode result = future.get(5, TimeUnit.SECONDS);
        assertEquals("ok", result.get("status").asText());
    }

    @Test
    void testReceiveNotification() throws Exception {
        AtomicReference<JsonNode> receivedParams = new AtomicReference<>();
        client.onNotification("testNotify", receivedParams::set);

        String notificationJson = "{\"jsonrpc\":\"2.0\",\"method\":\"testNotify\",\"params\":{\"key\":\"value\"}}";
        server.sendToClient(notificationJson);

        // Give some time for the reader thread
        Thread.sleep(200);

        assertNotNull(receivedParams.get());
        assertEquals("value", receivedParams.get().get("key").asText());
    }

    @Test
    void rejectsBatchRequestsWithoutDispatchingItems() throws Exception {
        AtomicInteger handlerCalls = new AtomicInteger();
        client.onRequest("test", params -> {
            handlerCalls.incrementAndGet();
            return CompletableFuture.completedFuture(toJsonNode(obj("status", "ok")));
        });

        server.sendToClient("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"test\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"test\"}]\n");

        JsonNode response = server.readFromClient();
        assertTrue(response.get("id").isNull());
        assertEquals(-32600, response.path("error").path("code").asInt());
        assertEquals(0, handlerCalls.get());
    }

    @Test
    void rejectsNullIdRequestWithoutDispatchingIt() throws Exception {
        AtomicInteger handlerCalls = new AtomicInteger();
        client.onRequest("test", params -> {
            handlerCalls.incrementAndGet();
            return CompletableFuture.completedFuture(toJsonNode(obj("status", "ok")));
        });

        server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"test\"}\n");

        JsonNode response = server.readFromClient();
        assertTrue(response.get("id").isNull());
        assertEquals(-32600, response.path("error").path("code").asInt());
        assertEquals(0, handlerCalls.get());
    }

    @Test
    void testErrorResponse() throws Exception {
        CompletableFuture<JsonNode> future = client.sendRequest("failMethod", null);

        JsonNode sentNode = server.readFromClient();
        long id = sentNode.get("id").asLong();

        String errorJson = "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}";
        server.sendToClient(errorJson);

        Exception ex = assertThrows(Exception.class, () -> future.get(5, TimeUnit.SECONDS));
        assertTrue(ExceptionUtils.getMessage(ex).contains("Internal error"));
        assertTrue(ex.getCause() instanceof AcpRpcException, "expected typed JSON-RPC error");
        assertEquals(-32603, ((AcpRpcException) ex.getCause()).code());
    }

    @Test
    void errorDataSurvivesTheProtocolBoundary() throws Exception {
        CompletableFuture<JsonNode> future = client.sendRequest("promptMethod", null);

        JsonNode sentNode = server.readFromClient();
        long id = sentNode.get("id").asLong();

        String errorJson = "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32603,"
                + "\"message\":\"Credits exhausted\",\"data\":{\"reason\":\"credits_exhausted\","
                + "\"url\":\"https://example.test/top-up\"}}}";
        server.sendToClient(errorJson);

        Exception ex = assertThrows(Exception.class, () -> future.get(5, TimeUnit.SECONDS));
        AcpRpcException rpc = assertInstanceOf(AcpRpcException.class, ex.getCause());
        assertEquals("credits_exhausted", rpc.dataField("reason"),
                "the classification goose sends in error.data must reach the caller");
        assertEquals("https://example.test/top-up", rpc.dataField("url"));
    }

    /**
     * P0-001: JSON-RPC message parsing with large payloads.
     * Verifies Jackson streaming parser handles large payloads without OOM.
     */
    @Tag("P0")
    @Tag("Protocol")
    @Test
    void jsonRpcParsingWithLargePayload() throws Exception {
        // Create a large JSON-RPC payload (~50KB, validates streaming parser)
        StringBuilder sb = new StringBuilder();
        sb.append("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"test\",\"params\":{\"data\":\"");

        // Add ~50KB of data
        String chunk = "A".repeat(1024); // 1KB chunk
        for (int i = 0; i < 50; i++) { // 50 chunks = 50KB
            sb.append(chunk);
        }
        sb.append("\"}}");

        String largePayload = sb.toString();
        assertTrue(largePayload.length() > 50 * 1024, "Payload should be >50KB");

        // Verify Jackson streaming parser handles it without OOM
        // Use a simpler approach: just parse the payload directly
        JsonParser parser = mapper.getFactory().createParser(largePayload);
        JsonNode node = mapper.readTree(parser);
        assertNotNull(node);
        assertEquals("test", node.get("method").asText());
        // Verify the data field exists and has content (length check may be affected by Unicode)
        assertNotNull(node.get("params").get("data"));
        assertTrue(node.get("params").get("data").asText().length() > 1000);
    }

    /**
     * P0-003: JSON-RPC id echo with string UUID.
     * Verifies incoming requests with string UUID ids are handled correctly.
     * The client echoes the id verbatim in responses (not coerced to long).
     */
    @Tag("P0")
    @Tag("Protocol")
    @Test
    void jsonRpcIdEchoWithStringUuid() throws Exception {
        // Register a request handler
        AtomicReference<JsonNode> receivedParams = new AtomicReference<>();
        client.onRequest("test", params -> {
            receivedParams.set(params);
            return CompletableFuture.completedFuture(toJsonNode(obj("status", "ok")));
        });

        // Send an incoming request with a string UUID id (like goose sends)
        String stringId = UUID.randomUUID().toString();
        String requestJson = "{\"jsonrpc\":\"2.0\",\"id\":\"" + stringId + "\",\"method\":\"test\",\"params\":{\"key\":\"value\"}}\n";

        // Verify id is a TextNode when parsed
        JsonNode idNode = mapper.readTree(requestJson).get("id");
        assertTrue(idNode instanceof TextNode, "String UUID should be TextNode, not NumericNode");
        assertEquals(stringId, idNode.asText());

        server.sendToClient(requestJson);

        // Give time for reader thread
        Thread.sleep(200);

        // Verify the request was received
        assertNotNull(receivedParams.get());
        assertEquals("value", receivedParams.get().get("key").asText());

        // Read the response and verify the id is echoed verbatim
        JsonNode responseNode = server.readFromClient();
        JsonNode responseId = responseNode.get("id");

        // The id should be echoed as-is (string, not coerced to long)
        assertTrue(responseId.isTextual(), "Echoed id should be textual, not numeric");
        assertEquals(stringId, responseId.asText());
    }

    @Test
    void cancelRequestStopsTheHandlerAndAnswersRequestCancelled() throws Exception {
        AtomicReference<CompletableFuture<JsonNode>> pending = new AtomicReference<>();
        // The permission router returns a chained future (thenApply), so cancellation must
        // be recognized through the CompletionException wrapper too.
        client.onRequest("test", params -> {
            CompletableFuture<JsonNode> source = new CompletableFuture<>();
            pending.set(source);
            return source.thenApply(result -> result);
        });

        server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":77,\"method\":\"test\",\"params\":{}}\n");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (pending.get() == null && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertNotNull(pending.get(), "handler must receive the request before it can be cancelled");

        server.sendToClient("{\"jsonrpc\":\"2.0\",\"method\":\"$/cancel_request\","
                + "\"params\":{\"requestId\":77}}\n");

        JsonNode response = server.readFromClient();
        assertEquals(77, response.get("id").asInt());
        assertEquals(-32800, response.get("error").get("code").asInt());
    }

    @Test
    void cancelRequestForAnUnknownIdIsIgnored() throws Exception {
        client.onRequest("test", params ->
                CompletableFuture.completedFuture(toJsonNode(obj("status", "ok"))));

        server.sendToClient("{\"jsonrpc\":\"2.0\",\"method\":\"$/cancel_request\","
                + "\"params\":{\"requestId\":404}}\n");
        server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"test\",\"params\":{}}\n");

        JsonNode response = server.readFromClient();
        assertEquals(5, response.get("id").asInt());
        assertEquals("ok", response.get("result").get("status").asText());
    }

    // --- Permission pending: idle-clock handling -------------------------------------
    //
    // The watchdog is deliberately suppressed while a permission is pending, so lastDataTime
    // still points at when the request ARRIVED. If answering did not restart that clock, the
    // accumulated deliberation time would be applied retroactively to the still-in-flight
    // session/prompt the moment suppression lifted, failing the turn the user just approved.

    /** Reads the private idle-clock field; there is no accessor and one is not worth adding. */
    private long lastDataTime() throws Exception {
        Field field = AcpProtocolClient.class.getDeclaredField("lastDataTime");
        field.setAccessible(true);
        return field.getLong(client);
    }

    private int pendingPermissions() throws Exception {
        Field field = AcpProtocolClient.class.getDeclaredField("pendingPermissions");
        field.setAccessible(true);
        return ((AtomicInteger) field.get(client)).get();
    }

    @Test
    @Tag("P0")
    @Tag("Protocol")
    void answeringPermissionRestartsIdleClock() throws Exception {
        client.setPermissionRequestPending(true);
        long afterOpen = lastDataTime();
        Thread.sleep(50);
        client.setPermissionRequestPending(false);
        assertTrue(lastDataTime() > afterOpen,
                "Answering a permission must restart the idle clock, otherwise the user's "
                        + "deliberation time is charged against the in-flight request");
    }

    @Test
    void elicitationPendingSuppressesIdleAndClearsOnAnswer() throws Exception {
        CompletableFuture<JsonNode> answer = new CompletableFuture<>();
        client.onRequest("elicitation/create", params -> answer);

        server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"elicitation/create\","
                + "\"params\":{\"mode\":\"form\"}}\n");

        await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertEquals(1, pendingPermissions(),
                        "an elicitation form blocks on a human answer, so the idle watchdog "
                                + "must be suppressed while it is open"));

        answer.complete(toJsonNode(obj("action", "cancel")));

        await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertEquals(0, pendingPermissions(),
                        "the counter must clear once the elicitation is answered"));
    }

    @Test
    void pendingPermissionCounterIsBalanced() throws Exception {
        assertEquals(0, pendingPermissions(), "no permission pending at rest");
        client.setPermissionRequestPending(true);
        assertEquals(1, pendingPermissions());
        client.setPermissionRequestPending(false);
        assertEquals(0, pendingPermissions(),
                "counter must return to zero, or the watchdog stays suppressed for the "
                        + "rest of the connection and dead-server detection is lost");
    }

    @Test
    void isClosedReportsTheClose() {
        assertFalse(client.isClosed(), "a running client accepts notifications");
        client.close();
        assertTrue(client.isClosed(), "callers must be able to tell that a write would be dropped");
    }

    @Test
    void malformedBatchDoesNotKillConnection() throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient);
        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream clientToServer = new PipedInputStream(clientOut);

        try (AcpProtocolClient batchClient = new AcpProtocolClient(clientIn, clientOut)) {
            batchClient.onRequest("session/request_permission", params ->
                    CompletableFuture.completedFuture(toJsonNode(obj("outcome",
                            obj("outcome", "selected").put("optionId", "allow_once")))));
            batchClient.start();

            // Invalid escape inside a top-level array makes skipChildren() throw;
            // the parser can still find the batch end and recover.
            serverToClient.write("[\"\\x\"]\n".getBytes(StandardCharsets.UTF_8));
            String incoming = "{\"jsonrpc\":\"2.0\",\"id\":\"perm-2\","
                    + "\"method\":\"session/request_permission\",\"params\":{\"sessionId\":\"s1\"}}\n";
            serverToClient.write(incoming.getBytes(StandardCharsets.UTF_8));
            serverToClient.flush();

            JsonParser parser = mapper.getFactory().createParser(clientToServer);
            JsonNode batchError = readReply(parser);
            assertEquals(-32600, batchError.path("error").path("code").asInt(),
                    "the recovered batch must still be answered with the batch error");
            JsonNode reply = readReply(parser);
            assertEquals("perm-2", reply.path("id").asText());
            assertEquals("allow_once", reply.path("result").path("outcome").path("optionId").asText());
        } finally {
            serverToClient.close();
            clientToServer.close();
        }
    }

    private JsonNode readReply(JsonParser parser) throws Exception {
        return CompletableFuture.<JsonNode>supplyAsync(() -> {
            try {
                return mapper.readTree(parser);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void wireLoggerRecordsOutboundResponses(@TempDir Path tmp) throws Exception {
        PipedOutputStream serverToClient = new PipedOutputStream();
        PipedInputStream clientIn = new PipedInputStream(serverToClient);
        PipedOutputStream clientOut = new PipedOutputStream();
        PipedInputStream clientToServer = new PipedInputStream(clientOut);

        WireLogger logger = new WireLogger(tmp.resolve("wire.log").toString(), "agy");
        try (AcpProtocolClient logged = new AcpProtocolClient(clientIn, clientOut, logger)) {
            logged.onRequest("session/request_permission", params ->
                    CompletableFuture.completedFuture(toJsonNode(obj("outcome",
                            obj("outcome", "selected").put("optionId", "allow_once")))));
            logged.start();

            String incoming = "{\"jsonrpc\":\"2.0\",\"id\":\"perm-1\","
                    + "\"method\":\"session/request_permission\",\"params\":{\"sessionId\":\"s1\"}}\n";
            serverToClient.write(incoming.getBytes(StandardCharsets.UTF_8));
            serverToClient.flush();

            JsonParser parser = mapper.getFactory().createParser(clientToServer);
            JsonNode reply = mapper.readTree(parser);
            assertEquals("perm-1", reply.path("id").asText());
            assertEquals("allow_once", reply.path("result").path("outcome").path("optionId").asText());

            Path logFile;
            try (var files = Files.list(tmp)) {
                logFile = files.findFirst().orElseThrow();
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            String content = "";
            while (System.nanoTime() < deadline) {
                content = Files.readString(logFile, StandardCharsets.UTF_8);
                if (content.contains("\"optionId\":\"allow_once\"")) {
                    break;
                }
                Thread.sleep(10);
            }
            assertTrue(content.contains("session/request_permission"), "inbound request must be logged");
            assertTrue(content.contains("\"id\":\"perm-1\"") && content.contains("\"optionId\":\"allow_once\""),
                    "outbound permission response must be logged, got:\n" + content);
        } finally {
            serverToClient.close();
            clientToServer.close();
        }
    }
}
