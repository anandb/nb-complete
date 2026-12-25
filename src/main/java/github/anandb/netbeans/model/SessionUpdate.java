package github.anandb.netbeans.model;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;
import static org.apache.commons.lang3.StringUtils.defaultString;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.model.ModelRecords.Agent;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionUpdate(
    String jsonrpc,
    String method,
    @JsonProperty("params") Params params
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Params(
        String sessionId,
        UpdateData update
    ) {}

    public static final String JSONRPC_VERSION = "2.0";
    public static final String METHOD = "session/update";

    /** Centralizes textual turn-end synthesis; avoids positional construction at call sites. */
    public static SessionUpdate syntheticTurnEnd(String sessionId, MessageType type) {
        UpdateData data = new UpdateData.Builder().type(type).build();
        return new SessionUpdate(JSONRPC_VERSION, METHOD, new Params(sessionId, data));
    }

    /**
     * Builds the plugin-synthesized update for a harness system notice (Kiro
     * {@code _kiro/system/notify}). System notices are global, so the update carries no
     * session id; {@code SessionManager} routes a session-less one to the active panel.
     * The notice level travels in {@code kind}, and the text in {@code content}.
     */
    public static SessionUpdate syntheticSystemNotice(String level, String message) {
        UpdateData data = new UpdateData.Builder()
                .type(MessageType.system_notice)
                .content(toJsonNode(val(message == null ? "" : message)))
                .kind(level)
                .build();
        return new SessionUpdate(JSONRPC_VERSION, METHOD, new Params(null, data));
    }

    /**
     * Builds a plugin-synthesized {@code status_message} update for a session-scoped harness
     * status notification (such as Dirac's {@code dev.dirac/steering_status}). Routed through the
     * existing {@code status_message} strategy to {@code UIHandler.showStatus}.
     */
    public static SessionUpdate syntheticStatusMessage(String sessionId, String message) {
        UpdateData data = new UpdateData.Builder()
                .type(MessageType.status_message)
                .status(toJsonNode(obj("message", message == null ? "" : message)))
                .build();
        return new SessionUpdate(JSONRPC_VERSION, METHOD, new Params(sessionId, data));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateData(
        @JsonProperty("sessionUpdate") MessageType type,
        String title,
        JsonNode rawInput,
        String messageId,
        JsonNode content,
        Message message,
        List<Agent> agents,
        List<Session> sessions,
        Boolean isThinking,
        // A string on tool_call updates, an object on goose's status_message; see statusText().
        JsonNode status,
        String kind,
        String toolCallId,
        JsonNode rawOutput,
        List<AvailableCommand> availableCommands,
        List<SessionConfigOption> configOptions,
        Long used,
        Long size,
        JsonNode entries,
        JsonNode locations,
        // Reported cost object (amount, currency) on usage_update; may be absent.
        JsonNode cost,
        // Per-message usage object on the goose custom message_usage update.
        JsonNode usage,
        // The update's _meta block (goose inference attribution, output-limit flag, ...).
        @JsonProperty("_meta") JsonNode meta,
        // Programmatic tool name on tool_call / tool_call_update (ACP v1/v2); absent on other updates.
        String name,
        // Run identity on compaction_update and compaction_summary_chunk; null elsewhere.
        String compactionId,
        // Retained summary blocks on compaction_update: null clears the accumulation,
        // absent leaves it untouched.
        JsonNode summary,
        // Failure text on a failed compaction_update.
        JsonNode error,
        // Advisory severity on a standard ACP notice ("info", "warning", "error", or a
        // harness-specific string); null on every other update.
        String severity,
        // Optional plain-text body of a standard ACP notice (not markdown).
        String description,
        // Content object of a keyed plan_update: {type, planId, entries|content, path?}.
        JsonNode plan,
        // Plan id on plan_removed (a plan_update carries it inside the plan object).
        String planId,
        // ACP v2 state_update foreground state ("running", "idle", "requires_action", ...).
        String state,
        // ACP v2 idle stop reason ("end_turn", "cancelled", "error", ...), null otherwise.
        String stopReason
    ) {

        /**
         * An update with no {@code _meta}: the common case. Kept so a caller that
         * builds a synthetic update does not have to pass the trailing null.
         */
        public UpdateData(MessageType type, String title, JsonNode rawInput, String messageId,
                          JsonNode content, Message message, List<Agent> agents, List<Session> sessions,
                          Boolean isThinking, JsonNode status, String kind, String toolCallId,
                          JsonNode rawOutput, List<AvailableCommand> availableCommands,
                          List<SessionConfigOption> configOptions, Long used, Long size,
                          JsonNode entries, JsonNode locations, JsonNode cost, JsonNode usage) {
            this(type, title, rawInput, messageId, content, message, agents, sessions, isThinking,
                    status, kind, toolCallId, rawOutput, availableCommands, configOptions, used, size,
                    entries, locations, cost, usage, null);
        }

        /** An update with {@code _meta} but no tool name. */
        public UpdateData(MessageType type, String title, JsonNode rawInput, String messageId,
                          JsonNode content, Message message, List<Agent> agents, List<Session> sessions,
                          Boolean isThinking, JsonNode status, String kind, String toolCallId,
                          JsonNode rawOutput, List<AvailableCommand> availableCommands,
                          List<SessionConfigOption> configOptions, Long used, Long size,
                          JsonNode entries, JsonNode locations, JsonNode cost, JsonNode usage,
                          JsonNode meta) {
            this(type, title, rawInput, messageId, content, message, agents, sessions, isThinking,
                    status, kind, toolCallId, rawOutput, availableCommands, configOptions, used, size,
                    entries, locations, cost, usage, meta, null, null, null, null, null, null,
                    null, null, null, null);
        }

        /** Full pre-plan shape kept so existing synthetic update tests do not spell the new tails. */
        public UpdateData(MessageType type, String title, JsonNode rawInput, String messageId,
                          JsonNode content, Message message, List<Agent> agents, List<Session> sessions,
                          Boolean isThinking, JsonNode status, String kind, String toolCallId,
                          JsonNode rawOutput, List<AvailableCommand> availableCommands,
                          List<SessionConfigOption> configOptions, Long used, Long size,
                          JsonNode entries, JsonNode locations, JsonNode cost, JsonNode usage,
                          JsonNode meta, String name, String compactionId, JsonNode summary,
                          JsonNode error, String severity, String description) {
            this(type, title, rawInput, messageId, content, message, agents, sessions, isThinking,
                    status, kind, toolCallId, rawOutput, availableCommands, configOptions, used, size,
                    entries, locations, cost, usage, meta, name, compactionId, summary, error,
                    severity, description, null, null, null, null);
        }

        /**
         * Named construction for synthetic updates. The positional convenience
         * constructors above stay for Jackson round-trips and existing tests; new
         * synthetic shapes should read as named deviations, not a null run.
         */
        public static class Builder {
            private MessageType type;
            private String title;
            private JsonNode rawInput;
            private String messageId;
            private JsonNode content;
            private Message message;
            private List<Agent> agents;
            private List<Session> sessions;
            private Boolean isThinking;
            private JsonNode status;
            private String kind;
            private String toolCallId;
            private JsonNode rawOutput;
            private List<AvailableCommand> availableCommands;
            private List<SessionConfigOption> configOptions;
            private Long used;
            private Long size;
            private JsonNode entries;
            private JsonNode locations;
            private JsonNode cost;
            private JsonNode usage;
            private JsonNode meta;
            private String name;
            private String compactionId;
            private JsonNode summary;
            private JsonNode error;
            private String severity;
            private String description;
            private JsonNode plan;
            private String planId;
            private String state;
            private String stopReason;

            public Builder type(MessageType type) {
                this.type = type;
                return this;
            }

            public Builder title(String title) {
                this.title = title;
                return this;
            }

            public Builder rawInput(JsonNode rawInput) {
                this.rawInput = rawInput;
                return this;
            }

            public Builder messageId(String messageId) {
                this.messageId = messageId;
                return this;
            }

            public Builder content(JsonNode content) {
                this.content = content;
                return this;
            }

            public Builder message(Message message) {
                this.message = message;
                return this;
            }

            public Builder agents(List<Agent> agents) {
                this.agents = agents;
                return this;
            }

            public Builder sessions(List<Session> sessions) {
                this.sessions = sessions;
                return this;
            }

            public Builder isThinking(Boolean isThinking) {
                this.isThinking = isThinking;
                return this;
            }

            public Builder status(JsonNode status) {
                this.status = status;
                return this;
            }

            public Builder kind(String kind) {
                this.kind = kind;
                return this;
            }

            public Builder toolCallId(String toolCallId) {
                this.toolCallId = toolCallId;
                return this;
            }

            public Builder rawOutput(JsonNode rawOutput) {
                this.rawOutput = rawOutput;
                return this;
            }

            public Builder availableCommands(List<AvailableCommand> availableCommands) {
                this.availableCommands = availableCommands;
                return this;
            }

            public Builder configOptions(List<SessionConfigOption> configOptions) {
                this.configOptions = configOptions;
                return this;
            }

            public Builder used(Long used) {
                this.used = used;
                return this;
            }

            public Builder size(Long size) {
                this.size = size;
                return this;
            }

            public Builder entries(JsonNode entries) {
                this.entries = entries;
                return this;
            }

            public Builder locations(JsonNode locations) {
                this.locations = locations;
                return this;
            }

            public Builder cost(JsonNode cost) {
                this.cost = cost;
                return this;
            }

            public Builder usage(JsonNode usage) {
                this.usage = usage;
                return this;
            }

            public Builder meta(JsonNode meta) {
                this.meta = meta;
                return this;
            }

            public Builder name(String name) {
                this.name = name;
                return this;
            }

            public Builder compactionId(String compactionId) {
                this.compactionId = compactionId;
                return this;
            }

            public Builder summary(JsonNode summary) {
                this.summary = summary;
                return this;
            }

            public Builder error(JsonNode error) {
                this.error = error;
                return this;
            }

            public Builder severity(String severity) {
                this.severity = severity;
                return this;
            }

            public Builder description(String description) {
                this.description = description;
                return this;
            }

            public Builder plan(JsonNode plan) {
                this.plan = plan;
                return this;
            }

            public Builder planId(String planId) {
                this.planId = planId;
                return this;
            }

            public Builder state(String state) {
                this.state = state;
                return this;
            }

            public Builder stopReason(String stopReason) {
                this.stopReason = stopReason;
                return this;
            }

            public UpdateData build() {
                return new UpdateData(type, title, rawInput, messageId, content, message, agents,
                        sessions, isThinking, status, kind, toolCallId, rawOutput, availableCommands,
                        configOptions, used, size, entries, locations, cost, usage, meta, name,
                        compactionId, summary, error, severity, description, plan, planId,
                        state, stopReason);
            }
        }

        /**
         * Tool calls send {@code status} as a string ("in_progress"/"completed"),
         * while goose's custom status_message sends an object. Anything that is
         * not textual is therefore not a tool-call status.
         */
        public String statusText() {
            return status != null && status.isTextual() ? status.asText() : null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Content(
        String type,
        String text
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AvailableCommand(
        String name,
        String description,
        AvailableCommandInput input
    ) {
        @Override
        public String toString() {
            return "/" + name;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AvailableCommandInput(
        String hint
    ) {}

    // Convenience methods to maintain backward compatibility in some logic if needed
    /** The session this update belongs to, or null when the update carries no session id. */
    public String sessionId() {
        return params != null ? params.sessionId() : null;
    }

    public String type() {
        UpdateData ud = update();
        return ud != null && ud.type() != null ? ud.type().name() : null;
    }

    public Message message() {
        UpdateData ud = update();
        return ud != null ? ud.message() : null;
    }

    public Boolean isThinking() {
        UpdateData ud = update();
        return ud != null ? ud.isThinking() : null;
    }

    public JsonNode content() {
        UpdateData ud = update();
        return ud != null ? ud.content() : null;
    }

    public String messageId() {
        UpdateData ud = update();
        if (ud == null) return null;
        return ud.messageId() != null ? ud.messageId() : ud.toolCallId();
    }

    public String status() {
        UpdateData ud = update();
        return ud != null ? ud.statusText() : null;
    }

    /** The goose custom {@code message_usage} payload, or null on other updates. */
    public JsonNode usage() {
        UpdateData ud = update();
        return ud != null ? ud.usage() : null;
    }

    /** The update's {@code _meta} block, or null when the harness sent none. */
    public JsonNode meta() {
        UpdateData ud = update();
        return ud != null ? ud.meta() : null;
    }

    /** The notice/progress object of a goose custom {@code status_message}, or null. */
    public JsonNode statusMessage() {
        UpdateData ud = update();
        return ud != null && ud.status() != null && !ud.status().isTextual() ? ud.status() : null;
    }

    public String kind() {
        UpdateData ud = update();
        return ud != null ? ud.kind() : null;
    }

    /** Advisory severity of a standard ACP notice update, or null on other updates. */
    public String severity() {
        UpdateData ud = update();
        return ud != null ? ud.severity() : null;
    }

    /** Optional plain-text body of a standard ACP notice update, or null. */
    public String description() {
        UpdateData ud = update();
        return ud != null ? ud.description() : null;
    }

    public String toolCallId() {
        UpdateData ud = update();
        return ud != null ? ud.toolCallId() : null;
    }

    /** Programmatic tool name on a {@code tool_call} / {@code tool_call_update}, or null. */
    public String toolName() {
        UpdateData ud = update();
        return ud != null ? ud.name() : null;
    }

    public String command() {
        UpdateData ud = update();
        if (ud == null || ud.rawInput() == null) return "";
        JsonNode ri = ud.rawInput();
        return ri.has("command") ? defaultString(ri.get("command").asText()) : "";
    }

    public UpdateData update() {
        return params != null ? params.update() : null;
    }
}
