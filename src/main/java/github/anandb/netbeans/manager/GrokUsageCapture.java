package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.support.PromptUsageRows;
import org.openide.util.Lookup;

/**
 * Captures Grok Build's per-turn usage. Grok never sends a standard ACP
 * {@code usage_update}: usage arrives only in {@code _x.ai/session_notification}
 * {@code turn_completed} frames and in the {@code session/prompt} result
 * {@code _meta.usage}. Both describe the same turn, so {@link UsageTurnDedup}
 * keeps a turn from being recorded twice.
 *
 * <p>{@code response_completed} is per model call, not per turn; summing it with
 * {@code turn_completed} (the turn aggregate) would double-count, so only the
 * aggregate is recorded.</p>
 */
final class GrokUsageCapture {

    private GrokUsageCapture() {
    }

    /** Handles one {@code _x.ai/session_notification} params node. */
    static void onNotification(JsonNode params) {
        if (params == null) {
            return;
        }
        JsonNode update = params.get("update");
        if (update == null || !update.isObject()) {
            return;
        }
        if (!"turn_completed".equals(update.path("sessionUpdate").asText(""))) {
            return;
        }
        capture(params.path("sessionId").asText(""), update.get("usage"),
                update.path("prompt_id").asText(""));
    }

    /** Records one per-turn usage object, deduped by (session, turn). Absent usage writes nothing. */
    static void capture(String sessionId, JsonNode usage, String turnId) {
        UsageStatsStore store = Lookup.getDefault().lookup(UsageStatsStore.class);
        SessionQuery sessions = Lookup.getDefault().lookup(SessionQuery.class);
        PromptUsageRows.recordFirst(store, sessions, sessionId, usage, turnId);
    }
}
