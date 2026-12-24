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
            AtomicBoolean filesystemHandlerCalled = new AtomicBoolean();
            RequestHandler filesystemHandler = params -> {
                filesystemHandlerCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("text", "contents")));
            };
            RequestHandler interactiveHandler = params ->
                    CompletableFuture.completedFuture(toJsonNode(obj("action", "cancel")));

            ServerProcessLifecycle.registerClientRequestHandlers(server.client(), AcpProtocolVersion.V2,
                    filesystemHandler, filesystemHandler, interactiveHandler, interactiveHandler);
            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":31,\"method\":\"fs/readTextFile\","
                    + "\"params\":{}}\n");

            JsonNode response = server.readFromClient();
            assertEquals(31, response.path("id").asInt());
            assertEquals(-32601, response.path("error").path("code").asInt());
            assertFalse(filesystemHandlerCalled.get());
        }
    }

    @Test
    void v1ConnectionKeepsFilesystemRequestHandlers() throws Exception {
        try (MockAcpServer server = new MockAcpServer()) {
            AtomicBoolean filesystemHandlerCalled = new AtomicBoolean();
            RequestHandler filesystemHandler = params -> {
                filesystemHandlerCalled.set(true);
                return CompletableFuture.completedFuture(toJsonNode(obj("text", "contents")));
            };
            RequestHandler interactiveHandler = params ->
                    CompletableFuture.completedFuture(toJsonNode(obj("action", "cancel")));

            ServerProcessLifecycle.registerClientRequestHandlers(server.client(), AcpProtocolVersion.V1,
                    filesystemHandler, filesystemHandler, interactiveHandler, interactiveHandler);
            server.sendToClient("{\"jsonrpc\":\"2.0\",\"id\":32,\"method\":\"fs/readTextFile\","
                    + "\"params\":{}}\n");

            JsonNode response = server.readFromClient();
            assertEquals("contents", response.path("result").path("text").asText());
            assertTrue(filesystemHandlerCalled.get());
        }
    }
}
