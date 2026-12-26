package github.anandb.netbeans.support;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.model.UsageRecords.Attribution;
import github.anandb.netbeans.model.UsageRecords.PromptUsageRow;

/**
 * Builds the prompt-usage row shared by the {@code session/prompt} result and Grok's
 * {@code _x.ai/session_notification} frames. Token fields that are absent stay null;
 * {@code totalTokens} falls back to input + output.
 */
public final class PromptUsageRows {

    /** xAI reports turn cost in ticks of 10^-10 USD (10,000,000,000 ticks = $1.00). */
    private static final double USD_TICKS_PER_DOLLAR = 1e10;

    private PromptUsageRows() {
    }

    /** Input/output/total token counts of one usage object; total falls back to input + output. */
    public record TokenCounts(long input, long output, long total) {}

    /** The token counts of {@code usage}; {@code totalTokens} falls back to input + output. */
    public static TokenCounts tokenCounts(JsonNode usage) {
        long input = usage.path("inputTokens").asLong(0);
        long output = usage.path("outputTokens").asLong(0);
        long total = usage.hasNonNull("totalTokens") ? usage.get("totalTokens").asLong() : input + output;
        return new TokenCounts(input, output, total);
    }

    public static PromptUsageRow from(Attribution attribution, JsonNode usage) {
        TokenCounts counts = tokenCounts(usage);
        long input = counts.input();
        long output = counts.output();
        long total = counts.total();
        Long thought = number(usage, "thoughtTokens");
        if (thought == null) {
            thought = number(usage, "reasoningTokens");
        }
        return new PromptUsageRow(attribution, System.currentTimeMillis(),
                input, output, total, thought, number(usage, "cachedReadTokens"),
                costUsd(usage));
    }

    /** Converts xAI's {@code costUsdTicks} (10^-10 USD) to USD, or null when absent. */
    private static Double costUsd(JsonNode usage) {
        Long ticks = number(usage, "costUsdTicks");
        return ticks != null ? Math.max(ticks, 0L) / USD_TICKS_PER_DOLLAR : null;
    }

    /**
     * Records {@code usage} as one stats row, deduped by (session, turn): a repeat
     * capture of the same turn (a prompt result and a usage frame describe one turn)
     * writes nothing. Absent usage, a blank session, or a missing store writes nothing
     * and does not consume the dedupe claim.
     */
    public static void recordFirst(UsageStatsStore store, SessionQuery sessions,
                                   String sessionId, JsonNode usage, String turnId) {
        if (usage == null || !usage.isObject() || sessionId == null || sessionId.isBlank() || store == null) {
            return;
        }
        if (!UsageTurnDedup.firstCapture(sessionId, turnId)) {
            return;
        }
        Attribution attribution = new Attribution(sessionId,
                sessions != null ? sessions.getHarnessId() : null,
                sessions != null ? sessions.getSessionModelId(sessionId) : null,
                sessions != null ? sessions.getSessionDirectory(sessionId) : null);
        store.recordPromptUsage(from(attribution, usage));
    }

    /** Reads an optional numeric field as a {@code Long}; absent or non-numeric is null. */
    public static Long number(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isNumber() ? value.asLong() : null;
    }
}
