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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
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
 * Manual smoke test against the installed {@code muse} binary, driving the real
 * {@link AcpProtocolClient} over {@code muse acp --provider echo}.
 *
 * <p>Skipped unless {@code -Dmuse.live=true} is set, so CI never needs a Muse
 * install. The echo provider is credential-free and deterministic, so the test
 * pins the wire compatibility (handshake, session lifecycle, mode switching,
 * prompt streaming, list/resume/load) without a model subscription:</p>
 *
 * <pre>{@code ./mvnw test -Dtest=MuseLiveAcpSmokeTest -Dmuse.live=true}</pre>
 *
 * <p>Deliberately not covered: tool calls and permission requests (the echo
 * provider never calls tools; the permission handler above is unreachable and
 * the outcome shape stays unverified), mid-turn steering (echo answers
 * instantly, so no running turn exists to steer into), and model-backed
 * behavior, which needs a {@code muse login} sign-in. Because {@code muse} has
 * no {@code session/delete}, each live run leaves test sessions in the Muse
 * session store; every prompt carries the {@link #SMOKE_MARKER} prefix so the
 * leftovers can be told apart from real work and cleaned up in the Muse UI.</p>
 */
class MuseLiveAcpSmokeTest {

    /** Prompt prefix marking sessions this probe leaves in the Muse store. */
    private static final String SMOKE_MARKER = "[beanbot-smoke]";

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private Process process;
    private Thread stderrReader;
    private AcpProtocolClient client;
    private final List<SessionUpdate> updates = new CopyOnWriteArrayList<>();
    private final List<String> updateErrors = new CopyOnWriteArrayList<>();
    private final StringBuffer stderr = new StringBuffer();
    private final AtomicInteger permissionRequests = new AtomicInteger();

    @AfterEach
    void tearDown() {
        // Close the client first so its shutdown writes land on a live pipe
        // (guarded: a wedged agent must not mask the real failure), then kill
        // the process, then reap the stderr reader.
        if (client != null) {
            try {
                client.close();
            } catch (RuntimeException ex) {
                System.out.println("client.close() failed: " + ex);
            }
        }
        if (process != null) {
            process.destroyForcibly();
        }
        if (stderrReader != null) {
            try {
                stderrReader.join(2000);
                if (stderrReader.isAlive()) {
                    stderrReader.interrupt();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        System.out.println("--- muse acp stderr ---\n" + stderr);
        System.out.println("--- update types ---");
        updates.stream().map(SessionUpdate::type).distinct().forEach(System.out::println);
        if (!updateErrors.isEmpty()) {
            System.out.println("--- undecodable updates ---\n" + String.join("\n", updateErrors));
        }
    }

    @Test
    void liveHandshakeSessionPromptModesAndReload() throws Exception {
        assumeTrue(Boolean.getBoolean("muse.live"), "run with -Dmuse.live=true against an installed muse");
        assumeTrue(museAvailable(), "muse binary not installed");
        process = new ProcessBuilder("muse", "acp", "--provider", "echo")
                .redirectErrorStream(false).start();
        client = new AcpProtocolClient(process);
        client.start();
        stderrReader = new Thread(this::drainStderr, "muse-acp-stderr");
        stderrReader.setDaemon(true);
        stderrReader.start();

        client.onNotification("session/update", params -> {
            SessionUpdate update = SessionUpdateDecoder.decode(params);
            if (update == null) {
                updateErrors.add(params.toString());
                return;
            }
            updates.add(update);
        });
        client.onRequest("session/request_permission", params -> {
            // The echo provider never calls tools, so this handler is
            // unreachable; the permission outcome shape stays unverified for
            // Muse until a model-backed probe exercises it (see the class
            // javadoc on deliberately-not-covered behavior).
            permissionRequests.incrementAndGet();
            return CompletableFuture.completedFuture(
                    toJsonNode(obj("outcome", obj("outcome", "selected"))));
        });

        JsonNode init = request("initialize", Map.of(
                "protocolVersion", 1,
                "clientCapabilities", Map.of(
                        "fs", Map.of("readTextFile", true, "writeTextFile", true),
                        "terminal", false)), 60);
        System.out.println("initialize: " + init);
        assertEquals("muse", init.path("agentInfo").path("name").asText());
        assertTrue(HarnessCatalog.MUSE.requiresMessageQueue(),
                "muse keeps the queue: no steering extension is advertised");
        assertFalse(init.path("_meta").path("steering").path("supported").asBoolean(),
                "Muse must not advertise steering: " + init.path("_meta"));
        Set<String> sessionCaps = fieldNames(init.path("agentCapabilities").path("sessionCapabilities"));
        assertTrue(sessionCaps.containsAll(Set.of("list", "resume")),
                sessionCaps.toString());
        assertFalse(sessionCaps.contains("fork"), "session/fork is not advertised: " + sessionCaps);
        assertFalse(sessionCaps.contains("close"), "session/close is not advertised: " + sessionCaps);
        assertFalse(sessionCaps.contains("delete"), "session/delete is not advertised: " + sessionCaps);
        assertTrue(init.path("agentCapabilities").path("promptCapabilities").path("image").asBoolean());
        assertTrue(init.path("agentCapabilities").path("promptCapabilities")
                .path("embeddedContext").asBoolean());
        assertTrue(init.path("agentCapabilities").path("mcpCapabilities").path("http").asBoolean());

        // Determination: there is no cross-adapter steering method to route to.
        assertMethodNotFound(SteeringRequest.METHOD,
                SteeringRequest.params("muse-probe", "noop", null),
                "_session/steering must not be implemented");

        String cwd = repoRoot();
        JsonNode created = request("session/new", Map.of(
                "cwd", cwd,
                "mcpServers", List.of()), 60);
        String sessionId = created.path("sessionId").asText();
        assertFalse(sessionId.isBlank(), "sessionId: " + created);
        Set<String> configIds = ids(created.path("configOptions"));
        System.out.println("configOptions: " + created.path("configOptions"));
        assertTrue(configIds.contains("mode"), "config options: " + configIds);
        Set<String> modeIds = new LinkedHashSet<>();
        created.path("modes").path("availableModes")
                .forEach(mode -> modeIds.add(mode.path("id").asText()));
        System.out.println("modes: " + modeIds);
        assertTrue(modeIds.containsAll(Set.of("allowAll", "promptUnmatched", "onRequest", "denyUnmatched")),
                "modes: " + modeIds);
        assertTrue(created.path("models").isMissingNode(),
                "no models block: the model is fixed per process: " + created);

        request("session/set_mode", Map.of("sessionId", sessionId, "modeId", "allowAll"), 30);
        request("session/set_config_option", Map.of(
                "sessionId", sessionId,
                "configId", "mode",
                "value", "onRequest"), 30);
        assertMethodNotFound("session/set_model", Map.of(
                "sessionId", sessionId,
                "modelId", "muse-spark"),
                "session/set_model must not be implemented");

        JsonNode prompt = request("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text", "text",
                        SMOKE_MARKER + " reply with exactly: pong"))), 120);
        System.out.println("prompt result: " + prompt);
        assertEquals("end_turn", prompt.path("stopReason").asText());
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.agent_message_chunk),
                "expected at least one agent_message_chunk");
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.usage_update),
                "expected a usage_update");
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);

        JsonNode list = request("session/list", Map.of("cwd", cwd), 60);
        boolean listed = false;
        for (JsonNode session : list.path("sessions")) {
            if (sessionId.equals(session.path("sessionId").asText())) {
                listed = true;
            }
        }
        assertTrue(listed, "session/list must contain the new session");

        JsonNode resumed = request("session/resume", Map.of(
                "sessionId", sessionId,
                "cwd", cwd,
                "mcpServers", List.of()), 120);
        System.out.println("resume: " + resumed);

        int updatesBeforeLoad = updates.size();
        JsonNode loaded = request("session/load", Map.of(
                "sessionId", sessionId,
                "cwd", cwd,
                "mcpServers", List.of()), 120);
        System.out.println("load: " + loaded + " (replayed updates="
                + (updates.size() - updatesBeforeLoad) + ")");
        assertTrue(updates.size() > updatesBeforeLoad, "session/load must replay history updates");
        assertMethodNotFound("session/fork", Map.of(
                "sessionId", sessionId,
                "cwd", cwd,
                "mcpServers", List.of()),
                "session/fork must not be implemented");
        assertMethodNotFound("session/close", Map.of("sessionId", sessionId),
                "session/close must not be implemented");
        assertMethodNotFound("session/delete", Map.of("sessionId", sessionId),
                "session/delete must not be implemented");
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);
        assertEquals(0, permissionRequests.get(), "the echo provider must not ask for permissions");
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
        // Bounded get: sendRequest's own timeout only bounds the client side;
        // this bounds the waiting thread too so a wedged client can't hang the
        // run forever.
        return client.sendRequest(method, params, timeoutSeconds, TimeUnit.SECONDS)
                .get(timeoutSeconds + 10, TimeUnit.SECONDS);
    }

    private static boolean museAvailable() {
        Process check = null;
        try {
            check = new ProcessBuilder("muse", "--version")
                    .redirectErrorStream(true).start();
            boolean ok = check.waitFor(20, TimeUnit.SECONDS) && check.exitValue() == 0;
            if (!ok) {
                check.destroyForcibly();
            }
            return ok;
        } catch (IOException | InterruptedException e) {
            if (check != null) {
                check.destroyForcibly();
            }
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
