package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Manual smoke test against the installed {@code omp} binary, driving the real
 * {@link AcpProtocolClient} over {@code omp acp}.
 *
 * <p>Skipped unless {@code -Domp.live=true} is set, so CI never needs an omp install or
 * provider credentials. Run it after upgrading omp to re-check the handshake, session
 * lifecycle, steering, prompt streaming, tool calls and permissions:</p>
 *
 * <pre>{@code ./mvnw test -Dtest=OmpLiveAcpSmokeTest -Domp.live=true}</pre>
 */
class OmpLiveAcpSmokeTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private Process process;
    private AcpProtocolClient client;
    private final List<SessionUpdate> updates = new CopyOnWriteArrayList<>();
    private final List<String> updateErrors = new CopyOnWriteArrayList<>();
    private final StringBuilder stderr = new StringBuilder();

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.close();
        }
        if (process != null) {
            process.destroyForcibly();
        }
        System.out.println("--- omp acp stderr ---\n" + stderr);
        System.out.println("--- update types ---");
        updates.stream().map(SessionUpdate::type).distinct().forEach(System.out::println);
        if (!updateErrors.isEmpty()) {
            System.out.println("--- undecodable updates ---\n" + String.join("\n", updateErrors));
        }
    }

    @Test
    void liveHandshakeSessionPromptSteerFork() throws Exception {
        assumeTrue(Boolean.getBoolean("omp.live"), "run with -Domp.live=true against an installed omp");
        assumeTrue(ompAvailable(), "omp binary not installed");
        process = new ProcessBuilder("omp", "acp").redirectErrorStream(false).start();
        client = new AcpProtocolClient(process);
        client.start();
        Thread stderrReader = new Thread(this::drainStderr, "omp-acp-stderr");
        stderrReader.setDaemon(true);
        stderrReader.start();

        client.onNotification("session/update", params -> {
            SessionUpdate update = SessionUpdateDecoder.decode(params);
            if (update == null) {
                updateErrors.add(params.toString());
            } else {
                updates.add(update);
            }
        });
        // Approve whichever bash permission omp asks for, narrowest option first.
        client.onRequest("session/request_permission", params -> {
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
        assertEquals("omp", init.path("agentInfo").path("name").asText());
        assertTrue(majorVersion(init.path("agentInfo").path("version").asText()) >= 19,
                "agent version: " + init.path("agentInfo"));
        assertTrue(init.path("_meta").path("steering").path("supported").asBoolean(),
                "steering must be advertised");
        Set<String> sessionCaps = fieldNames(init.path("agentCapabilities").path("sessionCapabilities"));
        assertTrue(sessionCaps.contains("list") && sessionCaps.contains("fork")
                && sessionCaps.contains("resume") && sessionCaps.contains("close"), sessionCaps.toString());

        String cwd = repoRoot();
        JsonNode created = request("session/new", Map.of(
                "cwd", cwd,
                "mcpServers", List.of()), 60);
        String sessionId = created.path("sessionId").asText();
        assertFalse(sessionId.isBlank(), "sessionId: " + created);
        Set<String> configIds = ids(created.path("configOptions"));
        System.out.println("configOptions: " + created.path("configOptions"));
        assertTrue(configIds.contains("model"), "config options: " + configIds);
        Set<String> modeIds = new LinkedHashSet<>();
        created.path("modes").path("availableModes").forEach(mode -> modeIds.add(mode.path("id").asText()));
        System.out.println("modes: " + modeIds);

        // Idle-session steering: our request shape must get promptRequired, never startedNewTurn.
        JsonNode steer = request(SteeringRequest.METHOD,
                SteeringRequest.params(sessionId, "noop", null), 30);
        System.out.println("steer on idle: " + steer);
        assertEquals(SteeringRequest.OUTCOME_PROMPT_REQUIRED, SteeringRequest.outcome(steer));

        JsonNode list = request("session/list", Map.of("cwd", cwd), 60);
        boolean listed = false;
        for (JsonNode session : list.path("sessions")) {
            if (sessionId.equals(session.path("sessionId").asText())) {
                listed = true;
            }
        }
        assertTrue(listed, "session/list must contain the new session");

        JsonNode prompt = request("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text", "text", "Reply with exactly: pong"))), 180);
        System.out.println("prompt result: " + prompt);
        assertEquals("end_turn", prompt.path("stopReason").asText());
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.agent_message_chunk),
                "expected at least one agent_message_chunk");
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);

        JsonNode toolPrompt = request("session/prompt", Map.of(
                "sessionId", sessionId,
                "prompt", List.of(Map.of("type", "text",
                        "text", "Run the bash command `echo omp-live-check`, then reply with the word done."))), 180);
        System.out.println("tool prompt result: " + toolPrompt);
        assertEquals("end_turn", toolPrompt.path("stopReason").asText());
        updates.stream()
                .filter(u -> u.type() != null && u.type().startsWith("tool"))
                .forEach(u -> System.out.println("tool update: " + u.update()));
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.tool_call),
                "expected a tool_call update");
        assertTrue(updates.stream().anyMatch(u -> u.update() != null
                        && u.update().type() == MessageType.tool_call_update
                        && u.status() != null),
                "expected a tool_call_update with a status");
        assertTrue(updateErrors.isEmpty(), "all updates must decode:\n" + updateErrors);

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

        request("session/close", Map.of("sessionId", forkedId), 60);
        request("session/close", Map.of("sessionId", sessionId), 60);
    }

    private JsonNode request(String method, Object params, long timeoutSeconds) throws Exception {
        return client.sendRequest(method, params, timeoutSeconds, TimeUnit.SECONDS).get();
    }

    private static boolean ompAvailable() {
        try {
            Process check = new ProcessBuilder("omp", "--version").start();
            return check.waitFor(20, TimeUnit.SECONDS) && check.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static int majorVersion(String version) {
        int dot = version.indexOf('.');
        return Integer.parseInt(dot < 0 ? version : version.substring(0, dot));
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
