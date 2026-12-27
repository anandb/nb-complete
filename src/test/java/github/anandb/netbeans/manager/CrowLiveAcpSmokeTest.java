package github.anandb.netbeans.manager;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.AcpProtocolVersion;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.prefs.Preferences;
import java.util.regex.Pattern;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.util.NbPreferences;

/**
 * Manual smoke test against the installed {@code crow-cli} binary, driving the real
 * {@link ProcessManager} over {@code crow-cli acp2} (ACP v2).
 *
 * <p>Skipped unless {@code -Dcrow.live=true} is set, so CI never needs a Crow install or
 * provider credentials. Run it after upgrading crow-cli to re-check the v2 handshake,
 * config options, prompt streaming, terminal rendering, cancel and close/resume:</p>
 *
 * <pre>{@code ./mvnw test -Dtest=CrowLiveAcpSmokeTest -Dcrow.live=true}</pre>
 */
class CrowLiveAcpSmokeTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private static final long TURN_TIMEOUT_SECONDS = 180;

    private static final String PLAIN_PROMPT = "Reply with exactly: crow-live-pong. Do not use tools.";
    private static final String TOOL_PROMPT = "Use the execute tool to run exactly this Python cell, unchanged:\n"
            + "    print('CROW-LIVE-MARKER')\n"
            + "Then reply with the exact text it printed and nothing else.";
    private static final String COUNT_PROMPT = "Count from 1 to 500, one number per line. No tools.";
    private static final String RECOVERY_PROMPT = "Reply with exactly: crow-recovered";

    @TempDir
    private Path tempDir;

    private final List<SessionUpdate> updates = new CopyOnWriteArrayList<>();

    private ProcessManager processManager;
    private String sessionId;
    private String crowPath;

    private String oldExecutablePath;
    private String oldProcessArguments;
    private String oldHarnessId;
    private boolean oldMcpEnabled;
    private int oldWarmupSeconds;
    private boolean prefsCaptured;

    @Test
    void liveCrowAcpV2HarnessPath() throws Exception {
        assumeTrue(Boolean.getBoolean("crow.live"), "run with -Dcrow.live=true against an installed crow-cli");
        crowPath = findOnPath("crow-cli");
        assumeTrue(crowPath != null, "crow-cli binary not installed");

        Path override = tempDir.resolve("override.yaml");
        Path db = tempDir.resolve("crow-live.db");
        Files.writeString(override, "db_uri: sqlite:///" + db.toAbsolutePath() + "\n", StandardCharsets.UTF_8);

        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        oldExecutablePath = prefs.get(PreferenceKeys.ACP_EXECUTABLE_PATH, null);
        oldProcessArguments = prefs.get(PreferenceKeys.PROCESS_ARGUMENTS, null);
        oldHarnessId = prefs.get(PreferenceKeys.ACP_HARNESS_ID, null);
        oldMcpEnabled = PluginSettings.isMcpServerEnabled();
        oldWarmupSeconds = PluginSettings.getProcessWarmupSeconds();
        prefsCaptured = true;

        try {
            prefs.put(PreferenceKeys.ACP_HARNESS_ID, HarnessCatalog.CROW.id());
            prefs.put(PreferenceKeys.ACP_EXECUTABLE_PATH, crowPath);
            prefs.put(PreferenceKeys.PROCESS_ARGUMENTS,
                    "acp2 --no-default-tool --config-file \"" + override + "\"");
            PluginSettings.setMcpServerEnabled(false);
            PluginSettings.setProcessWarmupSeconds(1);

            processManager = new ProcessManager();
            processManager.addSseListener(updates::add);
            processManager.ensureStarted();
            processManager.whenReady().get(60, TimeUnit.SECONDS);

            assertHarnessCapabilities();

            String cwd = repoRoot();
            List<Map<String, Object>> mcpServers = toolServers();

            JsonNode created = processManager.sendRequest("session/new",
                    Map.of("cwd", cwd, "mcpServers", mcpServers), 60, TimeUnit.SECONDS)
                    .get(60, TimeUnit.SECONDS);
            sessionId = created.path("sessionId").asText("");
            assertFalse(sessionId.isBlank(), "session/new response: " + created);

            SessionConfigOption model = assertModelConfigOption(created);
            processManager.applySessionConfigCapabilities(modelOptions(created), true);
            assertTrue(processManager.getCapabilities().supportsModelSelection(),
                    "model config option must enable model selection: " + created.path("configOptions"));

            JsonNode updated = processManager.sendRequest("session/set_config_option",
                    Map.of("sessionId", sessionId, "configId", "model", "type", "id",
                            "value", model.currentValue()), 30, TimeUnit.SECONDS)
                    .get(30, TimeUnit.SECONDS);
            assertTrue(hasModelOption(updated.path("configOptions")),
                    "set_config_option must still carry the model option: " + updated);

            awaitTrue("initial available_commands_update and idle state",
                    () -> hasTypeSince(0, MessageType.available_commands_update)
                            && hasIdleSince(0, null),
                    60);

            JsonNode listed = processManager.sendRequest("session/list", Map.of("cwd", cwd),
                    60, TimeUnit.SECONDS).get(60, TimeUnit.SECONDS);
            boolean listedSession = false;
            for (JsonNode row : listed.path("sessions")) {
                if (sessionId.equals(row.path("sessionId").asText())) {
                    listedSession = true;
                }
            }
            assertTrue(listedSession, "session/list must contain " + sessionId + ": " + listed);

            assertPlainPrompt();
            assertToolPrompt();
            assertCancelAndRecovery();

            processManager.sendRequest("session/close", Map.of("sessionId", sessionId),
                    30, TimeUnit.SECONDS).get(30, TimeUnit.SECONDS);

            int resumeMark = updates.size();
            Map<String, Object> resumeParams = new HashMap<>();
            resumeParams.put("sessionId", sessionId);
            resumeParams.put("cwd", cwd);
            resumeParams.put("mcpServers", mcpServers);
            resumeParams.put("replayFrom", Map.of("type", "start"));
            JsonNode resumed = processManager.sendRequest("session/resume", resumeParams,
                    120, TimeUnit.SECONDS).get(120, TimeUnit.SECONDS);
            assertTrue(hasModelOption(resumed.path("configOptions")),
                    "session/resume must carry config options: " + resumed);
            awaitTrue("resume replay and idle",
                    () -> hasTypeSince(resumeMark, MessageType.user_message_chunk)
                            && hasTypeSince(resumeMark, MessageType.agent_message_chunk)
                            && hasIdleSince(resumeMark, null),
                    120);
            String replayText = textSince(resumeMark, MessageType.agent_message_chunk)
                    + textSince(resumeMark, MessageType.user_message_chunk);
            assertTrue(replayText.contains("crow-live-pong") || replayText.contains("CROW-LIVE-MARKER")
                    || replayText.contains("crow-recovered"),
                    "resume replay must include prior text:\n" + dumpUpdatesSince(resumeMark));

            processManager.sendRequest("session/close", Map.of("sessionId", sessionId),
                    30, TimeUnit.SECONDS).get(30, TimeUnit.SECONDS);
        } finally {
            try {
                if (processManager != null) {
                    processManager.shutdown();
                }
            } finally {
                restorePrefs(prefs);
            }
        }
    }

    private void assertHarnessCapabilities() {
        assertTrue(processManager.isAcpV2(), "crow-cli acp2 must negotiate ACP v2");
        assertEquals("crow", processManager.getCapabilities().id());
        assertEquals(AcpProtocolVersion.V2, processManager.getCapabilities().protocolVersion());
        assertTrue(processManager.getCapabilities().requiresMessageQueue());
        assertFalse(processManager.getCapabilities().supportsSessionSetMode());
        assertFalse(processManager.getCapabilities().supportsSessionSetModel());
        assertTrue(processManager.isSessionCloseSupported());
        assertTrue(processManager.isSessionResumeSupported());
        assertFalse(processManager.isSessionDeleteSupported());
        assertFalse(processManager.isSessionForkSupported(), "fork is deliberately not exposed");
        assertTrue(processManager.supportsImagePrompts());
        assertTrue(processManager.supportsEmbeddedContext());
        assertTrue(processManager.supportsMcpHttp());
        assertFalse(processManager.supportsMcpSse());
        assertFalse(processManager.supportsAudioPrompts());
    }

    private List<Map<String, Object>> toolServers() {
        Map<String, Object> raw = new HashMap<>();
        raw.put("name", "crow-mcp");
        raw.put("command", crowPath);
        raw.put("args", List.of("mcp"));
        List<Map<String, Object>> filtered = SessionRpcClient.filterMcpServersForV2(
                List.of(raw), processManager.supportsMcpHttp());
        assertEquals(1, filtered.size(), "explicit stdio MCP server must survive v2 filtering");
        assertEquals("stdio", filtered.get(0).get("type"));
        assertEquals(crowPath, filtered.get(0).get("command"));
        return filtered;
    }

    private SessionConfigOption assertModelConfigOption(JsonNode created) throws Exception {
        List<SessionConfigOption> options = modelOptions(created);
        SessionConfigOption model = null;
        for (SessionConfigOption option : options) {
            if ("model".equals(option.id())) {
                model = option;
            }
        }
        assertNotNull(model, "configOptions must contain a model option: " + created.path("configOptions"));
        assertEquals("model", model.category());
        assertNotNull(model.currentValue(), "model currentValue: " + created.path("configOptions"));
        assertFalse(model.currentValue().isBlank(), "model currentValue: " + created.path("configOptions"));
        assertNotNull(model.options(), "model options: " + created.path("configOptions"));
        assertFalse(model.options().isEmpty(), "model options: " + created.path("configOptions"));
        return model;
    }

    private List<SessionConfigOption> modelOptions(JsonNode response) throws Exception {
        SessionConfigOption[] parsed = MAPPER.treeToValue(
                response.path("configOptions"), SessionConfigOption[].class);
        return parsed == null ? List.of() : List.of(parsed);
    }

    private boolean hasModelOption(JsonNode options) {
        if (options == null || !options.isArray()) {
            return false;
        }
        for (JsonNode option : options) {
            if ("model".equals(option.path("configId").asText(option.path("id").asText()))) {
                return true;
            }
        }
        return false;
    }

    private void assertPlainPrompt() throws Exception {
        int mark = updates.size();
        JsonNode ack = processManager.sendMessage(sessionId, PLAIN_PROMPT, null)
                .get(30, TimeUnit.SECONDS);
        assertFalse(ack.path("messageId").asText("").isBlank(), "prompt ack: " + ack);
        awaitTrue("plain prompt running then idle end_turn",
                () -> hasStateSince(mark, "running") && hasIdleSince(mark, "end_turn"),
                TURN_TIMEOUT_SECONDS);
        assertFalse(hasIdleSince(mark, "error"), "plain prompt errored:\n" + dumpUpdatesSince(mark));
        assertFalse(hasTypeSince(mark, MessageType.error_response),
                "plain prompt projected an error:\n" + dumpUpdatesSince(mark));
        assertTrue(hasTypeSince(mark, MessageType.agent_message_chunk),
                "plain prompt must stream an agent message:\n" + dumpUpdatesSince(mark));
        String reply = textSince(mark, MessageType.agent_message_chunk);
        assertTrue(reply.toLowerCase(Locale.ROOT).contains("crow-live-pong"),
                "plain reply must contain crow-live-pong: " + reply + "\n" + dumpUpdatesSince(mark));
        assertFalse(hasTypeSince(mark, MessageType.user_message_chunk),
                "the v2 projector must suppress the local user echo:\n" + dumpUpdatesSince(mark));
    }

    private void assertToolPrompt() throws Exception {
        int firstMark = updates.size();
        int toolMark = -1;
        for (int attempt = 1; attempt <= 2; attempt++) {
            int mark = updates.size();
            JsonNode ack = processManager.sendMessage(sessionId, TOOL_PROMPT, null)
                    .get(30, TimeUnit.SECONDS);
            assertFalse(ack.path("messageId").asText("").isBlank(), "tool prompt ack: " + ack);
            awaitTrue("tool prompt idle end_turn (attempt " + attempt + ")",
                    () -> hasIdleSince(mark, "end_turn"), TURN_TIMEOUT_SECONDS);
            assertFalse(hasIdleSince(mark, "error"), "tool prompt errored:\n" + dumpUpdatesSince(mark));
            if (hasExecuteToolSince(mark)) {
                toolMark = mark;
                break;
            }
        }
        assertTrue(toolMark >= 0, "model did not call the execute tool after two attempts:\n"
                + dumpUpdatesSince(firstMark));
        String transcript = toolTextSince(toolMark);
        assertTrue(transcript.contains("$ "), "terminal transcript must show the command:\n" + transcript);
        assertTrue(transcript.contains("CROW-LIVE-MARKER"),
                "terminal transcript must contain the marker:\n" + transcript);
        assertTrue(transcript.contains("exit code: 0"),
                "terminal transcript must show exit code 0:\n" + transcript);
        assertFalse(transcript.contains("\u001b"),
                "terminal transcript must not contain escape sequences");
    }

    private void assertCancelAndRecovery() throws Exception {
        int mark = updates.size();
        JsonNode ack = processManager.sendMessage(sessionId, COUNT_PROMPT, null)
                .get(30, TimeUnit.SECONDS);
        assertFalse(ack.path("messageId").asText("").isBlank(), "cancel prompt ack: " + ack);
        awaitTrue("at least two agent chunks before cancel",
                () -> countTypeSince(mark, MessageType.agent_message_chunk) >= 2,
                TURN_TIMEOUT_SECONDS);
        processManager.stopMessage(sessionId).get(10, TimeUnit.SECONDS);
        awaitTrue("cancelled idle", () -> hasIdleSince(mark, "cancelled"), TURN_TIMEOUT_SECONDS);

        int recoveryMark = updates.size();
        JsonNode recoveryAck = processManager.sendMessage(sessionId, RECOVERY_PROMPT, null)
                .get(30, TimeUnit.SECONDS);
        assertFalse(recoveryAck.path("messageId").asText("").isBlank(), "recovery ack: " + recoveryAck);
        awaitTrue("recovery prompt idle end_turn",
                () -> hasIdleSince(recoveryMark, "end_turn"), TURN_TIMEOUT_SECONDS);
        String reply = textSince(recoveryMark, MessageType.agent_message_chunk);
        assertTrue(reply.toLowerCase(Locale.ROOT).contains("crow-recovered"),
                "session must survive cancel: " + reply + "\n" + dumpUpdatesSince(recoveryMark));
    }

    private boolean hasExecuteToolSince(int from) {
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() != null && update.update().type() == MessageType.tool_call_update
                    && "execute".equals(update.kind()) && "completed".equals(update.status())) {
                return true;
            }
        }
        return false;
    }

    private String toolTextSince(int from) {
        StringBuilder text = new StringBuilder();
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() != null && update.update().type() == MessageType.tool_call_update
                    && "execute".equals(update.kind())) {
                collectText(update.content(), text);
            }
        }
        return text.toString();
    }

    private boolean hasTypeSince(int from, MessageType type) {
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() != null && update.update().type() == type) {
                return true;
            }
        }
        return false;
    }

    private int countTypeSince(int from, MessageType type) {
        int count = 0;
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() != null && update.update().type() == type) {
                count++;
            }
        }
        return count;
    }

    private boolean hasStateSince(int from, String state) {
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() != null && update.update().type() == MessageType.state_update
                    && state.equalsIgnoreCase(update.update().state())) {
                return true;
            }
        }
        return false;
    }

    private boolean hasIdleSince(int from, String stopReason) {
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() == null || update.update().type() != MessageType.state_update
                    || !"idle".equalsIgnoreCase(update.update().state())) {
                continue;
            }
            if (stopReason == null || stopReason.equalsIgnoreCase(update.update().stopReason())) {
                return true;
            }
        }
        return false;
    }

    private String textSince(int from, MessageType type) {
        StringBuilder text = new StringBuilder();
        for (SessionUpdate update : updatesSince(from)) {
            if (update.update() != null && update.update().type() == type) {
                collectText(update.content(), text);
            }
        }
        return text.toString();
    }

    private static void collectText(JsonNode node, StringBuilder out) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isTextual()) {
            out.append(node.asText());
            return;
        }
        if (node.isObject()) {
            JsonNode text = node.get("text");
            if (text != null && text.isTextual()) {
                out.append(text.asText());
                return;
            }
        }
        for (JsonNode child : node) {
            collectText(child, out);
        }
    }

    private List<SessionUpdate> updatesSince(int from) {
        List<SessionUpdate> snapshot = new ArrayList<>(updates);
        int start = Math.max(0, Math.min(from, snapshot.size()));
        List<SessionUpdate> result = new ArrayList<>();
        for (int i = start; i < snapshot.size(); i++) {
            SessionUpdate update = snapshot.get(i);
            if (update == null || sessionId == null || sessionId.equals(update.sessionId())) {
                result.add(update);
            }
        }
        return result;
    }

    private String dumpUpdatesSince(int from) {
        StringBuilder dump = new StringBuilder();
        dump.append("sessionId=").append(sessionId).append('\n');
        for (SessionUpdate update : updatesSince(from)) {
            if (update == null || update.update() == null) {
                dump.append(update).append('\n');
                continue;
            }
            SessionUpdate.UpdateData data = update.update();
            dump.append(data.type())
                    .append(" state=").append(data.state())
                    .append(" stop=").append(data.stopReason())
                    .append(" toolCallId=").append(data.toolCallId())
                    .append(" kind=").append(update.kind())
                    .append(" status=").append(update.status())
                    .append('\n');
        }
        return dump.toString();
    }

    private void awaitTrue(String what, BooleanSupplier condition, long timeoutSeconds) {
        try {
            await().atMost(timeoutSeconds, TimeUnit.SECONDS)
                    .pollInterval(250, TimeUnit.MILLISECONDS)
                    .until(condition::getAsBoolean);
        } catch (ConditionTimeoutException e) {
            AssertionError error = new AssertionError(what + " timed out\nUpdates:\n" + dumpUpdatesSince(0));
            error.initCause(e);
            throw error;
        }
    }

    private void restorePrefs(Preferences prefs) {
        if (!prefsCaptured) {
            return;
        }
        restorePref(prefs, PreferenceKeys.ACP_EXECUTABLE_PATH, oldExecutablePath);
        restorePref(prefs, PreferenceKeys.PROCESS_ARGUMENTS, oldProcessArguments);
        restorePref(prefs, PreferenceKeys.ACP_HARNESS_ID, oldHarnessId);
        PluginSettings.setMcpServerEnabled(oldMcpEnabled);
        PluginSettings.setProcessWarmupSeconds(oldWarmupSeconds);
        prefsCaptured = false;
    }

    private static void restorePref(Preferences prefs, String key, String value) {
        if (value == null) {
            prefs.remove(key);
        } else {
            prefs.put(key, value);
        }
    }

    private static String findOnPath(String binary) {
        String path = System.getenv("PATH");
        if (path == null || path.isBlank()) {
            return null;
        }
        for (String dir : path.split(Pattern.quote(File.pathSeparator))) {
            if (dir.isBlank()) {
                continue;
            }
            for (String candidate : List.of(binary, binary + ".exe")) {
                Path executable = Path.of(dir, candidate);
                if (Files.isRegularFile(executable) && Files.isExecutable(executable)) {
                    return executable.toAbsolutePath().toString();
                }
            }
        }
        return null;
    }

    private static String repoRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.isRegularFile(dir.resolve("pom.xml"))) {
            dir = dir.getParent();
        }
        assertNotNull(dir, "pom.xml not found");
        return dir.toString();
    }
}
