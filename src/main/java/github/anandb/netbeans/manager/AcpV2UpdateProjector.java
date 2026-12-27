package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.Logger;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Minimal ACP v2 update projection for the crow-cli acp2 harness.
 *
 * <p>Keeps the v2 upsert/patch state (tool calls, terminals, usage, prompt
 * acknowledgements) and emits the existing {@link SessionUpdate} shapes the
 * dispatcher and UI already render. It deliberately supports only the update
 * surface crow-cli uses; unknown variants are ignored.</p>
 */
final class AcpV2UpdateProjector {

    private static final Logger LOG = Logger.from(AcpV2UpdateProjector.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    /** Cap the retained terminal transcript so a runaway process cannot exhaust memory. */
    private static final int MAX_TERMINAL_BYTES = 1_048_576;

    /** Bounds on a retained compaction summary: block count and single-block size. */
    private static final int MAX_SUMMARY_BLOCKS = 1_000;
    private static final int MAX_SUMMARY_BLOCK_CHARS = 262_144;

    private static final Pattern ANSI_OSC =
            Pattern.compile("\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)");
    private static final Pattern ANSI_CSI =
            Pattern.compile("\u001B\\[[0-?]*[ -/]*[@-~]");
    private static final Pattern ANSI_ESCAPE =
            Pattern.compile("\u001B[@-Z\\\\-_]?");
    private static final Pattern CONTROL =
            Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");

    private final Consumer<SessionUpdate> sink;
    private final Map<String, SessionState> sessions = new ConcurrentHashMap<>();

    AcpV2UpdateProjector(Consumer<SessionUpdate> sink) {
        this.sink = sink;
    }

    /** Drops all per-session v2 state (called when a process generation ends). */
    void reset() {
        sessions.clear();
    }

    /** A v2 prompt send is about to draw a local user bubble; suppress its echo once. */
    void expectLocalUserEcho(String sessionId) {
        if (sessionId == null) {
            return;
        }
        SessionState state = state(sessionId);
        synchronized (state) {
            state.expectedLocalEchoes++;
        }
    }

    /** Records the {@code session/prompt} response {@code messageId}. */
    void recordPromptAck(String sessionId, JsonNode result) {
        if (sessionId == null || result == null) {
            return;
        }
        String id = result.path("messageId").asText("");
        if (id.isBlank()) {
            return;
        }
        SessionState state = state(sessionId);
        synchronized (state) {
            if (state.suppressedEarlyIds.remove(id)) {
                return;
            }
            if (state.expectedLocalEchoes > 0) {
                state.expectedLocalEchoes--;
            }
            state.ackedIds.addLast(id);
            while (state.ackedIds.size() > 64) {
                state.ackedIds.removeFirst();
            }
        }
    }

    /** A failed pre-insertion prompt never produced a user_message echo. */
    void cancelLocalEchoExpectation(String sessionId) {
        if (sessionId == null) {
            return;
        }
        SessionState state = state(sessionId);
        synchronized (state) {
            if (state.expectedLocalEchoes > 0) {
                state.expectedLocalEchoes--;
            }
        }
    }

    /** Handles raw {@code session/update} params for a v2 connection. */
    void handle(JsonNode params) {
        if (params == null || params.isNull()) {
            return;
        }
        String sessionId = params.path("sessionId").asText("");
        JsonNode update = params.get("update");
        if (sessionId.isBlank() || update == null || !update.isObject()) {
            return;
        }
        String type = update.path("sessionUpdate").asText("");
        if (type.isBlank()) {
            return;
        }
        try {
            switch (type) {
                case "user_message" -> handleUserMessage(sessionId, update);
                case "agent_message" -> emitMapped(sessionId, update, "agent_message_chunk");
                case "agent_thought" -> emitMapped(sessionId, update, "agent_thought_chunk");
                case "user_message_chunk", "agent_message_chunk", "agent_thought_chunk" ->
                        emitMapped(sessionId, update, type);
                case "state_update" -> handleStateUpdate(sessionId, update);
                case "tool_call_update" -> handleToolCallUpdate(sessionId, update);
                case "tool_call_content_chunk" -> handleToolContentChunk(sessionId, update);
                case "terminal_update" -> handleTerminalUpdate(sessionId, update);
                case "terminal_output_chunk" -> handleTerminalOutputChunk(sessionId, update);
                case "usage_update" -> handleUsageUpdate(sessionId, update);
                case "compaction_update" -> handleCompactionUpdate(sessionId, update);
                case "compaction_summary_chunk" -> handleCompactionSummaryChunk(sessionId, update);
                case "_prefill_progress" -> handlePrefillProgress(sessionId, update);
                case "available_commands_update", "config_option_update",
                        "session_info_update", "notice",
                        "plan_update", "plan_removed" ->
                        emitMapped(sessionId, update, type);
                default -> LOG.fine("Ignoring ACP v2 update type {0}", type);
            }
        } catch (Exception e) {
            LOG.warn("Failed to project ACP v2 update {0}", type, e);
        }
    }

    private void handleUserMessage(String sessionId, JsonNode update) {
        SessionState state = state(sessionId);
        String id = update.path("messageId").asText("");
        boolean suppress;
        synchronized (state) {
            if (!id.isBlank() && state.ackedIds.remove(id)) {
                suppress = true;
            } else if (state.expectedLocalEchoes > 0) {
                state.expectedLocalEchoes--;
                if (!id.isBlank()) {
                    state.suppressedEarlyIds.add(id);
                    while (state.suppressedEarlyIds.size() > 64) {
                        Iterator<String> it = state.suppressedEarlyIds.iterator();
                        if (it.hasNext()) {
                            it.next();
                            it.remove();
                        } else {
                            break;
                        }
                    }
                }
                suppress = true;
            } else {
                suppress = false;
            }
        }
        if (!suppress) {
            emitMapped(sessionId, update, "user_message_chunk");
        }
    }

    private void handleStateUpdate(String sessionId, JsonNode update) {
        JsonNode rawStop = update.get("stopReason");
        String stopReason = null;
        JsonNode error = update.get("error");
        if (rawStop != null && rawStop.isTextual()) {
            stopReason = rawStop.asText();
        } else if (rawStop != null && rawStop.isObject()) {
            String tagged = rawStop.path("type").asText(
                    rawStop.path("stopReason").asText(""));
            if (!tagged.isBlank()) {
                stopReason = tagged;
            }
            if (error == null || error.isNull()) {
                error = rawStop.get("error");
            }
        }
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.state_update)
                .state(update.path("state").asText(""))
                .stopReason(stopReason)
                .error(error)
                .build();
        sink.accept(new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                new SessionUpdate.Params(sessionId, data)));
    }

    private void handleToolCallUpdate(String sessionId, JsonNode update) {
        String toolCallId = update.path("toolCallId").asText("");
        if (toolCallId.isBlank()) {
            return;
        }
        SessionState state = state(sessionId);
        ObjectNode tool = state.tools.computeIfAbsent(toolCallId,
                k -> MAPPER.createObjectNode());
        synchronized (tool) {
            applyToolPatch(tool, update);
            if (!tool.has("status") || tool.get("status").isNull()) {
                tool.put("status", "pending");
            }
            emitToolCall(sessionId, state, toolCallId, tool);
        }
    }

    private void handleToolContentChunk(String sessionId, JsonNode update) {
        String toolCallId = update.path("toolCallId").asText("");
        JsonNode content = update.get("content");
        if (toolCallId.isBlank() || content == null || content.isNull()) {
            return;
        }
        SessionState state = state(sessionId);
        ObjectNode tool = state.tools.computeIfAbsent(toolCallId,
                k -> MAPPER.createObjectNode());
        synchronized (tool) {
            ArrayNode items = tool.has("content") && tool.get("content").isArray()
                    ? (ArrayNode) tool.get("content")
                    : tool.putArray("content");
            items.add(content.deepCopy());
            if (!tool.has("status") || tool.get("status").isNull()) {
                tool.put("status", "in_progress");
            }
            emitToolCall(sessionId, state, toolCallId, tool);
        }
    }

    private static void applyToolPatch(ObjectNode target, JsonNode patch) {
        applyPatch(target, patch, "toolCallId", (name, value) -> {
            if (!"content".equals(name)) {
                return null;
            }
            if (value == null || value.isNull() || (value.isArray() && value.isEmpty())) {
                target.putArray("content");
            } else if (value.isArray()) {
                target.set("content", value.deepCopy());
            }
            return false;
        });
    }

    /**
     * Shared patch skeleton: skips {@code sessionUpdate} and {@code skipKey}, routes
     * {@code _meta} to {@link #applyMetaPatch}, delegates one special key to
     * {@code special} (null result = not special), and set/removes everything else.
     *
     * @return whether any special handling reported a flag
     */
    private static boolean applyPatch(ObjectNode target, JsonNode patch, String skipKey,
                                      BiFunction<String, JsonNode, Boolean> special) {
        boolean flag = false;
        Iterator<Map.Entry<String, JsonNode>> fields = patch.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String name = field.getKey();
            JsonNode value = field.getValue();
            if ("sessionUpdate".equals(name) || skipKey.equals(name)) {
                continue;
            }
            if ("_meta".equals(name)) {
                applyMetaPatch(target, value);
                continue;
            }
            Boolean handled = special.apply(name, value);
            if (handled != null) {
                flag |= handled;
                continue;
            }
            if (value == null || value.isNull()) {
                target.remove(name);
            } else {
                target.set(name, value.deepCopy());
            }
        }
        return flag;
    }

    /** Top-level {@code _meta} patches replace or remove keys, never merge nested objects. */
    private static void applyMetaPatch(ObjectNode target, JsonNode value) {
        if (value == null || value.isNull()) {
            target.remove("_meta");
            return;
        }
        if (!value.isObject()) {
            return;
        }
        ObjectNode meta = target.has("_meta") && target.get("_meta").isObject()
                ? (ObjectNode) target.get("_meta")
                : target.putObject("_meta");
        Iterator<Map.Entry<String, JsonNode>> fields = value.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (field.getValue() == null || field.getValue().isNull()) {
                meta.remove(field.getKey());
            } else {
                meta.set(field.getKey(), field.getValue().deepCopy());
            }
        }
    }

    private void emitToolCall(String sessionId, SessionState state, String toolCallId,
                              ObjectNode tool) {
        ObjectNode copy = tool.deepCopy();
        copy.put("sessionUpdate", "tool_call_update");
        copy.put("toolCallId", toolCallId);

        List<String> terminalIds = new ArrayList<>();
        ArrayNode projected = MAPPER.createArrayNode();
        JsonNode content = copy.get("content");
        if (content != null && content.isArray()) {
            for (JsonNode item : content) {
                projected.add(normalizeContentItem(item, terminalIds));
            }
        }
        for (String terminalId : terminalIds) {
            String transcript = terminalTranscript(state, terminalId);
            if (!transcript.isBlank()) {
                ObjectNode block = MAPPER.createObjectNode();
                block.put("type", "text");
                block.put("text", transcript);
                projected.add(block);
            }
        }
        copy.set("content", projected);
        try {
            SessionUpdate.UpdateData data = MAPPER.treeToValue(copy, SessionUpdate.UpdateData.class);
            sink.accept(new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                    new SessionUpdate.Params(sessionId, data)));
        } catch (Exception e) {
            LOG.warn("Failed to project tool call {0}", toolCallId, e);
        }
    }

    private static JsonNode normalizeContentItem(JsonNode item, List<String> terminalIds) {
        if (item == null || !item.isObject()) {
            return item;
        }
        String type = item.path("type").asText("");
        if ("terminal".equals(type)) {
            String terminalId = item.path("terminalId").asText("");
            if (!terminalId.isBlank()) {
                terminalIds.add(terminalId);
            }
            return item.deepCopy();
        }
        if ("diff".equals(type)) {
            ObjectNode copy = item.deepCopy();
            JsonNode changes = copy.get("changes");
            if (!copy.has("path") && changes != null && changes.isArray() && !changes.isEmpty()) {
                String path = changes.get(0).path("path").asText("");
                if (!path.isBlank()) {
                    copy.put("path", path);
                }
            }
            return copy;
        }
        return item.deepCopy();
    }

    private void handleTerminalUpdate(String sessionId, JsonNode update) {
        String terminalId = update.path("terminalId").asText("");
        if (terminalId.isBlank()) {
            return;
        }
        SessionState state = state(sessionId);
        TerminalState terminal = state.terminals.computeIfAbsent(terminalId,
                k -> new TerminalState());
        synchronized (terminal) {
            if (update.has("command")) {
                JsonNode v = update.get("command");
                terminal.command = v == null || v.isNull() ? null : v.asText();
            }
            if (update.has("cwd")) {
                JsonNode v = update.get("cwd");
                terminal.cwd = v == null || v.isNull() ? null : v.asText();
            }
            if (update.has("exitStatus")) {
                JsonNode v = update.get("exitStatus");
                terminal.exitStatus = v == null || v.isNull() ? null : v.deepCopy();
            }
            if (update.has("output")) {
                JsonNode output = update.get("output");
                if (output == null || output.isNull()) {
                    terminal.output.reset();
                } else if (output.isObject()) {
                    JsonNode data = output.get("data");
                    if (data != null && data.isTextual()) {
                        byte[] bytes = decodeBase64(data.asText(), terminalId);
                        if (bytes != null) {
                            terminal.replace(bytes);
                        }
                    }
                }
            }
        }
        emitTerminalReferences(sessionId, state, terminalId);
    }

    private void handleTerminalOutputChunk(String sessionId, JsonNode update) {
        String terminalId = update.path("terminalId").asText("");
        String data = update.path("data").asText("");
        if (terminalId.isBlank() || data.isBlank()) {
            return;
        }
        byte[] bytes = decodeBase64(data, terminalId);
        if (bytes == null) {
            return;
        }
        SessionState state = state(sessionId);
        TerminalState terminal = state.terminals.computeIfAbsent(terminalId,
                k -> new TerminalState());
        synchronized (terminal) {
            terminal.append(bytes);
        }
        emitTerminalReferences(sessionId, state, terminalId);
    }

    private static byte[] decodeBase64(String data, String terminalId) {
        try {
            return Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            LOG.warn("Ignoring invalid base64 terminal chunk for {0}", terminalId);
            return null;
        }
    }

    private void emitTerminalReferences(String sessionId, SessionState state, String terminalId) {
        for (Map.Entry<String, ObjectNode> entry : state.tools.entrySet()) {
            ObjectNode tool = entry.getValue();
            synchronized (tool) {
                if (referencesTerminal(tool.get("content"), terminalId)) {
                    emitToolCall(sessionId, state, entry.getKey(), tool);
                }
            }
        }
    }

    private static boolean referencesTerminal(JsonNode content, String terminalId) {
        if (content == null || !content.isArray()) {
            return false;
        }
        for (JsonNode item : content) {
            if ("terminal".equals(item.path("type").asText(""))
                    && terminalId.equals(item.path("terminalId").asText(""))) {
                return true;
            }
        }
        return false;
    }

    private static String terminalTranscript(SessionState state, String terminalId) {
        TerminalState terminal = state.terminals.get(terminalId);
        if (terminal == null) {
            return "";
        }
        synchronized (terminal) {
            return terminal.render();
        }
    }

    private void handleUsageUpdate(String sessionId, JsonNode update) {
        SessionState state = state(sessionId);
        long used;
        long size;
        synchronized (state) {
            if (update.has("used")) {
                JsonNode v = update.get("used");
                if (v == null || v.isNull()) {
                    state.usageUsed = 0;
                } else if (v.isNumber()) {
                    state.usageUsed = v.asLong();
                }
            }
            if (update.has("size")) {
                JsonNode v = update.get("size");
                if (v == null || v.isNull()) {
                    state.usageSize = 0;
                } else if (v.isNumber()) {
                    state.usageSize = v.asLong();
                }
            }
            used = state.usageUsed;
            size = state.usageSize;
        }
        ObjectNode copy = update.deepCopy();
        copy.put("sessionUpdate", "usage_update");
        copy.put("used", used);
        copy.put("size", size);
        emitUpdateNode(sessionId, copy);
    }

    private void handleCompactionUpdate(String sessionId, JsonNode update) {
        String compactionId = update.path("compactionId").asText("");
        if (compactionId.isBlank()) {
            return;
        }
        SessionState state = state(sessionId);
        ObjectNode compaction = state.compactions.computeIfAbsent(compactionId,
                k -> MAPPER.createObjectNode());
        synchronized (compaction) {
            boolean clearSummary = applyCompactionPatch(compaction, update);
            if (!compaction.has("status") || compaction.get("status").isNull()) {
                compaction.put("status", "in_progress");
            }
            emitCompaction(sessionId, compactionId, compaction, clearSummary);
            if (isTerminalCompactionStatus(compaction.path("status").asText(""))) {
                state.compactions.remove(compactionId, compaction);
            }
        }
    }

    private void handleCompactionSummaryChunk(String sessionId, JsonNode update) {
        String compactionId = update.path("compactionId").asText("");
        JsonNode content = update.get("content");
        if (compactionId.isBlank() || content == null || content.isNull()) {
            return;
        }
        SessionState state = state(sessionId);
        ObjectNode compaction = state.compactions.computeIfAbsent(compactionId,
                k -> MAPPER.createObjectNode());
        synchronized (compaction) {
            ArrayNode summary = compaction.has("summary") && compaction.get("summary").isArray()
                    ? (ArrayNode) compaction.get("summary")
                    : compaction.putArray("summary");
            if (summary.size() >= MAX_SUMMARY_BLOCKS
                    || content.toString().length() > MAX_SUMMARY_BLOCK_CHARS) {
                LOG.fine("Dropping compaction summary chunk over size cap for {0}", compactionId);
                return;
            }
            summary.add(content.deepCopy());
            if (!compaction.has("status") || compaction.get("status").isNull()) {
                compaction.put("status", "in_progress");
            }
            emitCompaction(sessionId, compactionId, compaction, false);
        }
    }

    private static boolean applyCompactionPatch(ObjectNode target, JsonNode patch) {
        return applyPatch(target, patch, "compactionId", (name, value) -> {
            if (!"summary".equals(name)) {
                return null;
            }
            if (value == null || value.isNull()) {
                target.remove("summary");
                return true;
            }
            if (value.isArray()) {
                target.set("summary", value.deepCopy());
                trimCompactionSummary(target);
            }
            return false;
        });
    }

    private static boolean isTerminalCompactionStatus(String status) {
        return "completed".equals(status) || "failed".equals(status)
                || "cancelled".equals(status) || "canceled".equals(status);
    }

    /** Drops summary blocks past the cap, keeping the earliest blocks. Caller holds the compaction lock. */
    private static void trimCompactionSummary(ObjectNode compaction) {
        JsonNode summary = compaction.get("summary");
        if (summary != null && summary.isArray()) {
            ArrayNode blocks = (ArrayNode) summary;
            while (blocks.size() > MAX_SUMMARY_BLOCKS) {
                blocks.remove(blocks.size() - 1);
            }
        }
    }

    private void emitCompaction(String sessionId, String compactionId, ObjectNode compaction,
                                boolean clearSummary) {
        ObjectNode copy = compaction.deepCopy();
        copy.put("sessionUpdate", "compaction_update");
        copy.put("compactionId", compactionId);
        if (clearSummary && !copy.has("summary")) {
            copy.putNull("summary");
        }
        emitUpdateNode(sessionId, copy);
    }

    private void handlePrefillProgress(String sessionId, JsonNode update) {
        long processed = update.path("processed").asLong(0);
        long total = update.path("total").asLong(0);
        boolean done = update.path("done").asBoolean(false);
        String message;
        if (done) {
            message = "Prefill complete";
        } else if (total > 0) {
            message = "Prefilling prompt " + processed + "/" + total;
        } else {
            message = "Prefilling prompt...";
        }
        sink.accept(SessionUpdate.syntheticStatusMessage(sessionId, message));
    }

    private void emitMapped(String sessionId, JsonNode update, String mappedType) {
        ObjectNode copy = update.deepCopy();
        copy.put("sessionUpdate", mappedType);
        emitUpdateNode(sessionId, copy);
    }

    private void emitUpdateNode(String sessionId, ObjectNode updateNode) {
        try {
            SessionUpdate.UpdateData data = MAPPER.treeToValue(updateNode,
                    SessionUpdate.UpdateData.class);
            sink.accept(new SessionUpdate(SessionUpdate.JSONRPC_VERSION, SessionUpdate.METHOD,
                    new SessionUpdate.Params(sessionId, data)));
        } catch (Exception e) {
            LOG.warn("Failed to decode projected ACP v2 update", e);
        }
    }

    private SessionState state(String sessionId) {
        return sessions.computeIfAbsent(sessionId, k -> new SessionState());
    }

    static String sanitizeTerminalText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String text = ANSI_OSC.matcher(raw).replaceAll("");
        text = ANSI_CSI.matcher(text).replaceAll("");
        text = ANSI_ESCAPE.matcher(text).replaceAll("");
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        return CONTROL.matcher(text).replaceAll("");
    }

    private static final class SessionState {
        final Map<String, ObjectNode> tools = new ConcurrentHashMap<>();
        final Map<String, TerminalState> terminals = new ConcurrentHashMap<>();
        final Map<String, ObjectNode> compactions = new ConcurrentHashMap<>();
        final Deque<String> ackedIds = new ArrayDeque<>();
        final Set<String> suppressedEarlyIds = new HashSet<>();
        int expectedLocalEchoes;
        long usageUsed;
        long usageSize;
    }

    private static final class TerminalState {
        String command;
        String cwd;
        JsonNode exitStatus;
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        void replace(byte[] bytes) {
            output.reset();
            append(bytes);
        }

        void append(byte[] bytes) {
            if (bytes == null || bytes.length == 0) {
                return;
            }
            int room = MAX_TERMINAL_BYTES - output.size();
            if (room <= 0) {
                return;
            }
            output.write(bytes, 0, Math.min(bytes.length, room));
        }

        String render() {
            StringBuilder sb = new StringBuilder();
            if (command != null && !command.isBlank()) {
                sb.append("$ ").append(command).append('\n');
            }
            if (cwd != null && !cwd.isBlank()) {
                sb.append("cwd: ").append(cwd).append('\n');
            }
            String body = sanitizeTerminalText(
                    output.toString(StandardCharsets.UTF_8));
            if (!body.isEmpty()) {
                sb.append(body);
                if (!body.endsWith("\n")) {
                    sb.append('\n');
                }
            }
            if (exitStatus != null && exitStatus.isObject()) {
                JsonNode code = exitStatus.get("exitCode");
                JsonNode signal = exitStatus.get("signal");
                if (code != null && !code.isNull()) {
                    sb.append("exit code: ").append(code.asText()).append('\n');
                } else if (signal != null && !signal.isNull()) {
                    sb.append("signal: ").append(signal.asText()).append('\n');
                } else {
                    sb.append("exited\n");
                }
            }
            return sb.toString().stripTrailing();
        }
    }
}
