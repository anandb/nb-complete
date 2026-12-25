package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import github.anandb.netbeans.model.AcpProtocolVersion;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class ServerProcessLifecycleRequestRegistrationTest {

    @Test
    void v2ConnectionDoesNotRegisterFilesystemRequestHandlers() throws Exception {
        try (MockAcpServer server = new MockAcpServer()) {
            AtomicBoolean readCalled = new AtomicBoolean();
            AtomicBoolean writeCalled = new AtomicBoolean();
            AtomicBoolean permissionCalled = new AtomicBoolean();
            AtomicBoolean elicitationCalled = new AtomicBoolean();
            RequestHandler readHandler = params -> {
                readCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("text", "contents")));
            };
            RequestHandler writeHandler = params -> {
                writeCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("text", "written")));
            };
            RequestHandler permissionHandler = params -> {
                permissionCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("action", "cancel")));
            };
            RequestHandler elicitationHandler = params -> {
                elicitationCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("action", "cancel")));
            };

            ServerProcessLifecycle.registerClientRequestHandlers(server.client(), AcpProtocolVersion.V2,
                    readHandler, writeHandler, permissionHandler, elicitationHandler);

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":31,\"method\":\"fs/readTextFile\","
                    + "\"params\":{}}\n");
            JsonNode readResponse = server.readFromClient();
            assertEquals(31, readResponse.path("id").asInt());
            assertEquals(-32601, readResponse.path("error").path("code").asInt());
            assertFalse(readCalled.get(), "v2 must not route fs reads to the v1 handler");

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":32,\"method\":\"fs/writeTextFile\","
                    + "\"params\":{}}\n");
            JsonNode writeResponse = server.readFromClient();
            assertEquals(32, writeResponse.path("id").asInt());
            assertEquals(-32601, writeResponse.path("error").path("code").asInt());
            assertFalse(writeCalled.get(), "v2 must not route fs writes to the v1 handler");

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":33,\"method\":\"session/request_permission\","
                    + "\"params\":{}}\n");
            JsonNode permissionResponse = server.readFromClient();
            assertEquals("cancel", permissionResponse.path("result").path("action").asText());
            assertTrue(permissionCalled.get());
            assertFalse(elicitationCalled.get(), "permission must not route to the elicitation handler");

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":34,\"method\":\"elicitation/create\","
                    + "\"params\":{}}\n");
            JsonNode elicitationResponse = server.readFromClient();
            assertEquals("cancel", elicitationResponse.path("result").path("action").asText());
            assertTrue(elicitationCalled.get());
        }
    }

    @Test
    void v1ConnectionKeepsFilesystemRequestHandlers() throws Exception {
        try (MockAcpServer server = new MockAcpServer()) {
            AtomicBoolean readCalled = new AtomicBoolean();
            AtomicBoolean writeCalled = new AtomicBoolean();
            AtomicBoolean permissionCalled = new AtomicBoolean();
            AtomicBoolean elicitationCalled = new AtomicBoolean();
            RequestHandler readHandler = params -> {
                readCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("text", "contents")));
            };
            RequestHandler writeHandler = params -> {
                writeCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("text", "written")));
            };
            RequestHandler permissionHandler = params -> {
                permissionCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("action", "cancel")));
            };
            RequestHandler elicitationHandler = params -> {
                elicitationCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("action", "cancel")));
            };

            ServerProcessLifecycle.registerClientRequestHandlers(server.client(), AcpProtocolVersion.V1,
                    readHandler, writeHandler, permissionHandler, elicitationHandler);

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":32,\"method\":\"fs/readTextFile\","
                    + "\"params\":{}}\n");
            JsonNode readResponse = server.readFromClient();
            assertEquals("contents", readResponse.path("result").path("text").asText());
            assertTrue(readCalled.get(), "v1 reads must reach the read handler");
            assertFalse(writeCalled.get(), "v1 reads must not reach the write handler");

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":33,\"method\":\"fs/writeTextFile\","
                    + "\"params\":{}}\n");
            JsonNode writeResponse = server.readFromClient();
            assertEquals("written", writeResponse.path("result").path("text").asText());
            assertTrue(writeCalled.get(), "v1 writes must reach the write handler");

            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":34,\"method\":\"session/request_permission\","
                    + "\"params\":{}}\n");
            JsonNode permissionResponse = server.readFromClient();
            assertEquals("cancel", permissionResponse.path("result").path("action").asText());
            assertTrue(permissionCalled.get());
            assertFalse(elicitationCalled.get(), "permission must not route to the elicitation handler");
        }
    }
}
