package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import github.anandb.netbeans.contract.RpcFailure;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.SteeringRequest;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Manual smoke test against the installed {@code agy} binary, driving the real
 * {@link AcpProtocolClient} over {@code agy acp}.
 *
 * <p>Skipped unless {@code -Dagy.live=true} is set, so CI never needs an Antigravity
 * install or provider credentials. Run it after upgrading agy to re-check the handshake,
 * session lifecycle, steering semantics, mode/model/config switching, prompt streaming,
 * tool calls, permissions and load/fork/resume. Because {@code agy} has no
 * {@code session/delete}, each live run leaves two test sessions (the created session and
 * its fork) in the Antigravity session store:</p>
 *
 * <pre>{@code ./mvnw test -Dtest=AgyLiveAcpSmokeTest -Dagy.live=true}</pre>
 *
 * <p>The steering check is the important one: Antigravity has no steering extension; since
 * 1.5.0 a second {@code session/prompt} steers the running turn, but it resolves the
 * <em>running</em> prompt's RPC with {@code end_turn} while its chunks keep streaming, gives
 * no message ids or read receipt, and rejects a steer with {@code -32603} while a permission
 * or question is pending. Those gaps make interleaving unsafe, so the catalog keeps
 * {@code requiresMessageQueue}; this test fails if the wire behavior changes and the queue
 * decision needs revisiting.</p>
 */
class AgyLiveAcpSmokeTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private Process process;
    private Thread stderrReader;
    private AcpProtocolClient client;
    private final List<SessionUpdate> updates = new CopyOnWriteArrayList<>();
    private final List<String> updateErrors = new CopyOnWriteArrayList<>();
    private final StringBuffer stderr = new StringBuffer();
    private final StringBuffer steerText = new StringBuffer();
    private final AtomicInteger chunkCount = new AtomicInteger();
    private final AtomicInteger permissionRequests = new AtomicInteger();
    private final AtomicBoolean armFirstChunk = new AtomicBoolean();
    private final CountDownLatch firstChunk = new CountDownLatch(1);
    private volatile String steerSessionId;

    @AfterEach
    void tearDown() {
        // Destroy the process first so pipe writers/readers unblock cleanly before closing.
        if (process != null) {
            process.destroyForcibly();
        }
        if (stderrReader != null) {
            try {
                stderrReader.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (client != null) {
            client.close();
        }
        System.out.println("--- agy acp stderr ---\n" + stderr);
        System.out.println("--- update types ---");
        updates.stream().map(SessionUpdate::type).distinct().forEach(System.out::println);
        if (!updateErrors.isEmpty()) {
            System.out.println("--- undecodable updates ---\n" + String.join("\n", updateErrors));
        }
    }

    @Test
    void liveHandshakeSessionPromptSteeringAndFork() throws Exception {
        assumeTrue(Boolean.getBoolean("agy.live"), "run with -Dagy.live=true against an installed agy");
        assumeTrue(agyAvailable(), "agy binary not installed");
        process = new ProcessBuilder("agy", "acp").redirectErrorStream(false).start();
        client = new AcpProtocolClient(process);
        client.start();
        stderrReader = new Thread(this::drainStderr, "agy-acp-stderr");
        stderrReader.setDaemon(true);
        stderrReader.start();

        client.onNotification("session/update", params -> {
            SessionUpdate update = SessionUpdateDecoder.decode(params);
            if (update == null) {
                updateErrors.add(params.toString());
                return;
            }
            updates.add(update);
            if (update.update() != null
                    && update.update().type() == MessageType.agent_message_chunk) {
                String activeSteer = steerSessionId;
                if (activeSteer != null && update.params() != null
                        && activeSteer.equals(update.params().sessionId())) {
                    chunkCount.incrementAndGet();
                    steerText.append(chunkText(update.content()));
                    if (armFirstChunk.get()) {
                        firstChunk.countDown();
                    }
                }
            }
        });
        client.onRequest("session/request_permission", params -> {
            permissionRequests.incrementAndGet();
            System.out.println("permission request: " + params.path("toolCall").path("title").asText());
            String optionId = null;
            for (JsonNode option : params.path("options")) {
                String kind = option.path("kind").asText("");
                if ("allow_once".equals(kind) || "allow_always".equals(kind)) {
                    optionId = option.path("optionId").asText();
                    break;
                }
            }
            assertNotNull(optionId, "permission options: " + params.path("options"));
            return CompletableFuture.completedFuture(toJsonNode(obj("outcome",
                    obj("outcome", "selected").put("optionId", optionId))));
        });

        JsonNode init = request("initialize", Map.of(
                "protocolVersion", 1,
                "clientCapabilities", Map.of(
                        "fs", Map.of("readTextFile", true, "writeTextFile", true),
                        "terminal", false)), 60);
        System.out.println("initialize: " + init);
        assertTrue(init.path("agentInfo").path("name").asText().contains("Antigravity"),
                "agentInfo: " + init.path("agentInfo"));
        String agentVersion = init.path("agentInfo").path("version").asText();
        assertTrue(HarnessCatalog.AGY.requiresMessageQueue(),
                "agy " + agentVersion + " keeps the queue: steering wire gaps are unresolved");
        assertFalse(init.path("_meta").path("steering").path("supported").asBoolean(),
                "Antigravity must not advertise steering: " + init.path("_meta"));
        Set<String> sessionCaps = fieldNames(init.path("agentCapabilities").path("sessionCapabilities"));
        assertTrue(sessionCaps.containsAll(Set.of("list", "close", "load", "resume", "fork")),
                sessionCaps.toString());
        assertFalse(sessionCaps.contains("delete"), "session/delete is not advertised: " + sessionCaps);
        assertTrue(init.path("agentCapabilities").path("promptCapabilities").path("image").asBoolean());
        assertTrue(init.path("agentCapabilities").path("promptCapabilities")
                .path("embeddedContext").asBoolean());
        assertTrue(init.path("agentCapabilities").path("mcpCapabilities").path("http").asBoolean());

        // Determination: there is no cross-adapter steering method to route to.
        assertMethodNotFound(SteeringRequest.METHOD,
                SteeringRequest.params("agy-probe", "noop", null),
                "_session/steering must not be implemented");

        String cwd = repoRoot();
        JsonNode created = request("session/new", Map.of(
                "cwd", cwd,
                "mcpServers", List.of()), 60);
        String sessionId = created.path("sessionId").asText();
        assertFalse(sessionId.isBlank(), "sessionId: " + created);
        Set<String> configIds = ids(created.path("configOptions"));
        System.out.println("configOptions: " + created.path("configOptions"));
        assertTrue(configIds.containsAll(Set.of("model", "thought_level", "mode")),
                "config options: " + configIds);
        Set<String> modeIds = new LinkedHashSet<>();
        created.path("modes").path("availableModes")
                .forEach(mode -> modeIds.add(mode.path("id").asText()));
        System.out.println("modes: " + modeIds);
        assertTrue(modeIds.containsAll(Set.of("default", "accept-edits", "auto", "plan")),
                "modes: " + modeIds);
        assertFalse(created.path("models").path("availableModels").isEmpty(), "models: " + created.path("models"));
        assertFalse(created.path("models").path("currentModelId").asText().isBlank(),
                "currentModelId: " + created.path("models"));

        request("session/set_mode", Map.of("sessionId", sessionId, "modeId", "plan"), 30);
        request("session/set_mode", Map.of("sessionId", sessionId, "modeId", "default"), 30);
        JsonNode thoughtLevel = option(created.path("configOptions"), "thought_level");
        String thoughtValue = otherValue(thoughtLevel);
        if (thoughtValue != null) {
            request("session/set_config_option", Map.of(
                    "sessionId", sessionId,
                    "configId", "thought_level",
                    "value", thoughtValue), 30);
        }
        JsonNode modelOption = option(created.path("configOptions"), "model");
        String modelConfigValue = otherValue(modelOption);
        if (modelConfigValue != null) {
            request("session/set_config_option", Map.of(
                    "sessionId", sessionId,
                    "configId", "model",
                    "value", modelConfigValue), 30);
        }
        JsonNode model = created.path("models").path("availableModels").get(0);
        assertNotNull(model, "a selectable model");
        request("session/set_model", Map.of(
                "sessionId", sessionId,
                "modelId", model.path("modelId").asText()), 30);

        JsonNode prompt = request("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text", "text", "Reply with exactly: pong"))), 180);
        System.out.println("prompt result: " + prompt);
        assertEquals("end_turn", prompt.path("stopReason").asText());
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.agent_message_chunk),
                "expected at least one agent_message_chunk");
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.usage_update),
                "expected a usage_update");
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);

        // Exercise a tool call in default mode to verify tool updates and permission handling.
        JsonNode toolPrompt = request("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text",
                        "text", "Run the shell command `echo agy-live-check`, then reply with done."))), 180);
        System.out.println("tool prompt result: " + toolPrompt
                + " (permission requests: " + permissionRequests.get() + ")");
        assertEquals("end_turn", toolPrompt.path("stopReason").asText());
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.tool_call),
                "expected a tool_call update");
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.tool_call_update
                        && u.status() != null),
                "expected a tool_call_update with a status");
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);

        // Steering: the second prompt answers the running prompt's RPC early while the
        // original stream continues, and its own completion arrives only at the end. That
        // boundary-less handoff is why the catalog queues instead of interleaving.
        chunkCount.set(0);
        steerText.setLength(0);
        steerSessionId = sessionId;
        armFirstChunk.set(true);
        CompletableFuture<JsonNode> running = client.sendRequest("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text",
                        "text", "Write the integers 1 through 200, one per line, nothing else. "
                                + "Do not use tools."))), 180, TimeUnit.SECONDS);
        assertTrue(firstChunk.await(120, TimeUnit.SECONDS), "no first chunk of the running turn");
        armFirstChunk.set(false);
        System.out.println("running turn produced its first chunk; sending the second prompt");

        CompletableFuture<JsonNode> steer = client.sendRequest("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text",
                        "text", "Reply with exactly BANANA and nothing else."))), 180, TimeUnit.SECONDS);

        JsonNode runningResult = running.get(90, TimeUnit.SECONDS);
        int chunksAtRunningEnd = chunkCount.get();
        String textAtRunningEnd = steerText.toString();
        System.out.println("running prompt answered early: " + runningResult
                + " (chunks=" + chunksAtRunningEnd + ", chars=" + textAtRunningEnd.length() + ")");
        assertFalse(steer.isDone(),
                "the second prompt finished before the running turn's stream; steering semantics changed");
        assertTrue(chunksAtRunningEnd > 0, "the running turn streamed before its RPC resolved");
        assertFalse(textAtRunningEnd.contains("200"),
                "running turn finished streaming 1..200 before its RPC resolved; "
                        + "steering boundary semantics changed");

        JsonNode steerResult = steer.get(180, TimeUnit.SECONDS);
        steerSessionId = null;
        String textAtSteerEnd = steerText.toString();
        System.out.println("second prompt result: " + steerResult);
        assertEquals("end_turn", runningResult.path("stopReason").asText());
        assertEquals("end_turn", steerResult.path("stopReason").asText());
        assertTrue(textAtSteerEnd.length() > textAtRunningEnd.length(),
                "expected more text after the running RPC resolved");

        JsonNode list = request("session/list", Map.of("cwd", cwd), 60);
        boolean listed = false;
        for (JsonNode session : list.path("sessions")) {
            if (sessionId.equals(session.path("sessionId").asText())) {
                listed = true;
            }
        }
        assertTrue(listed, "session/list must contain the new session");

        JsonNode forked = request("session/fork", Map.of(
                "sessionId", sessionId,
                "cwd", cwd,
                "mcpServers", List.of()), 120);
        String forkedId = forked.path("sessionId").asText();
        System.out.println("fork: " + forked);
        assertFalse(forkedId.isBlank(), "fork response: " + forked);
        assertFalse(forkedId.equals(sessionId), "fork must mint a new session id");

        JsonNode resumed = request("session/resume", Map.of(
                "sessionId", forkedId,
                "cwd", cwd,
                "mcpServers", List.of()), 120);
        System.out.println("resume: " + resumed);
        assertEquals(forkedId, resumed.path("sessionId").asText(), "resume response: " + resumed);

        request("session/close", Map.of("sessionId", forkedId), 60);
        int updatesBeforeLoad = updates.size();
        JsonNode loaded = request("session/load", Map.of(
                "sessionId", forkedId,
                "cwd", cwd,
                "mcpServers", List.of()), 120);
        System.out.println("load: " + loaded + " (replayed updates="
                + (updates.size() - updatesBeforeLoad) + ")");
        assertTrue(updates.size() > updatesBeforeLoad, "session/load must replay history updates");
        request("session/close", Map.of("sessionId", forkedId), 60);
        assertMethodNotFound("session/delete", Map.of("sessionId", sessionId),
                "session/delete must not be implemented");
        request("session/close", Map.of("sessionId", sessionId), 60);
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);
    }

    private void assertMethodNotFound(String method, Object params, String message) throws Exception {
        try {
            JsonNode result = request(method, params, 30);
            fail(message + " (answered " + result + ")");
        } catch (ExecutionException ex) {
            RpcFailure failure = RpcFailure.find(ex);
            assertNotNull(failure, "not an RPC failure: " + ex);
            assertTrue(failure instanceof AcpRpcException rpc && rpc.isMethodNotFound(),
                    message + " (answered " + failure.code() + ")");
        }
    }

    private JsonNode request(String method, Object params, long timeoutSeconds) throws Exception {
        return client.sendRequest(method, params, timeoutSeconds, TimeUnit.SECONDS).get();
    }

    private static JsonNode option(JsonNode options, String id) {
        for (JsonNode option : options) {
            if (id.equals(option.path("id").asText())) {
                return option;
            }
        }
        return null;
    }

    private static String otherValue(JsonNode option) {
        if (option == null) {
            return null;
        }
        String current = option.path("currentValue").asText();
        for (JsonNode choice : option.path("options")) {
            String value = choice.path("value").asText();
            if (!value.isBlank() && !value.equals(current)) {
                return value;
            }
        }
        return null;
    }

    private static boolean agyAvailable() {
        try {
            Process check = new ProcessBuilder("agy", "--version").start();
            return check.waitFor(20, TimeUnit.SECONDS) && check.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static String repoRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.isRegularFile(dir.resolve("pom.xml"))) {
            dir = dir.getParent();
        }
        assertNotNull(dir, "pom.xml not found");
        return dir.toString();
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Set<String> ids(JsonNode options) {
        Set<String> ids = new LinkedHashSet<>();
        options.forEach(option -> ids.add(option.path("id").asText()));
        return ids;
    }

    private static String chunkText(JsonNode content) {
        if (content == null || content.isNull()) {
            return "";
        }
        return content.isTextual() ? content.asText() : content.path("text").asText("");
    }

    private void drainStderr() {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                stderr.append(line).append('\n');
            }
        } catch (IOException ignored) {
            // process died
        }
    }
}
