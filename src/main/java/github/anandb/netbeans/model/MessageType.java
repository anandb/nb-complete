package github.anandb.netbeans.model;

import com.fasterxml.jackson.annotation.JsonAlias;

public enum MessageType {
    agent_message_chunk,
    agent_thought_chunk,
    available_commands_update,
    plan,
    // ACP keyed plan updates (clientCapabilities.plan): plan_update replaces one plan by id;
    // plan_removed drops it. Rendered in the plan slideout, never as chat bubbles.
    plan_update,
    plan_removed,
    tool_call,
    tool_call_update,
    // Standard ACP compaction reporting: an entry per compactionId, rendered as a
    // tool-style bubble, never as transcript content.
    compaction_update,
    compaction_summary_chunk,
    usage_update,
    user_message_chunk,
    // Wire name is the ACP-standard singular form; the plural/older spellings are
    // accepted as aliases so older harnesses keep decoding.
    @JsonAlias("config_options_update")
    config_option_update,
    @JsonAlias("session_info_updated")
    session_info_update,
    current_mode_update,
    // Goose custom notifications (client must advertise _meta.goose.customNotifications).
    message_usage,
    status_message,
    message,
    error_response,
    info,
    /**
     * Session notice: a standard ACP {@code notice} update (title, description, severity)
     * rendered as an assistant-style bubble with the notice tint and a severity accent, or
     * a plugin-authored card created with {@code ProcessedMessage.createNotice}.
     */
    notice,
    /** Plugin-synthesized harness system notice (Kiro {@code _kiro/system/notify}); never on the wire. */
    system_notice,
    responding_finished,
    end_turn,
    /** ACP v2 foreground state snapshot ({@code running}/{@code idle}/...). */
    state_update;

    public boolean isThought() {
        return name().contains("thought");
    }

    public boolean isTool() {
        return name().contains("tool") || isCompaction();
    }

    /** True for the ACP compaction updates, which render through the tool bubble path. */
    public boolean isCompaction() {
        return name().startsWith("compaction");
    }

    public boolean isUser() {
        return name().contains("user");
    }

    public boolean isAssistant() {
        return name().startsWith("agent") && !name().contains("thought");
    }

     private boolean isError() {
        return name().contains("error");
    }

    private boolean isInfo() {
        return name().equals("info");
    }

    private boolean isNotice() {
        return name().equals("notice");
    }

    public String roleName() {
        if (isThought()) return "thought";
        if (isTool()) return "tool";
        if (isUser()) return "user";
        if (isAssistant()) return "assistant";
        if (isError()) return "error";
        if (isInfo()) return "info";
        if (isNotice()) return "notice";
        return null;
    }

}
