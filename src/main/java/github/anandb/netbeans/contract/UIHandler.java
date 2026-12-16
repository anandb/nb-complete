package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import java.util.List;

import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionConfigOption;

/** Receives processed content and dispatches to UI thread for rendering. */
@HexagonalPort
public interface UIHandler {

    /** Renders a processed message in the chat panel. */
    void displayMessage(ProcessedMessage pm);

    /** Updates the session configuration options displayed in the UI. */
    void updateConfig(List<SessionConfigOption> options);

    /** Refreshes the list of available sessions. */
    void refreshSessions();

    /** Updates the displayed context window usage (used tokens / total). */
    void updateUsage(long used, long size);

    /**
     * Replaces the live plan shown in the slideout above the message thread.
     * Called with the full, priority-sorted entry list on every {@code plan}
     * update; an empty list hides the slideout. Implementations must marshal
     * onto the EDT themselves.
     */
    void updatePlan(List<PlanEntry> entries);

    /** Replaces one ACP keyed items plan ({@code plan_update} type items). */
    default void updatePlanItems(String planId, List<PlanEntry> entries) {
    }

    /** Replaces one ACP keyed markdown plan ({@code plan_update} type markdown). */
    default void updatePlanMarkdown(String planId, String content, String path) {
    }

    /** Removes one ACP keyed plan ({@code plan_removed}); unknown ids are ignored. */
    default void removePlan(String planId) {
    }

    /**
     * Shows a live status notice from the harness (goose {@code status_message}:
     * compaction progress, model loading). This is not transcript content and
     * must never be persisted or rendered as a chat bubble. An in-flight turn's
     * own status text wins; implementations may let the notice expire.
     */
    default void showStatus(String message) {
    }

    /**
     * Shows a provider retry scheduled by the harness (opencode {@code _meta["opencode/retry"]}).
     * {@code attempt <= 0} means the retry cleared. {@code nextRetryAt} is the ISO-8601 time of
     * the next attempt, possibly null or blank; {@code detail} is the provider's own message.
     */
    default void showRetryStatus(int attempt, String nextRetryAt, String detail) {
    }

    /**
     * Shows a harness system notice as a persistent bubble in the thread. Kiro sends
     * {@code _kiro/system/notify} for account-level events such as a rate-limit pause; dropping
     * it leaves the user staring at a stalled turn with no explanation. {@code level} is the
     * harness's own severity ({@code warning}, {@code error}, ...), {@code message} its text.
     * An {@code error} level renders the red error bubble; every other level renders the calm
     * info bubble (no warning bubble type exists).
     */
    default void onSystemNotice(String level, String message) {
    }

    /**
     * Marks a steered user message as accepted-but-queued by the harness, or as delivered
     * when its echo arrives. goose announces an accepted steer on {@code session_info_update}
     * as {@code _meta.goose.queuedSteer}; until the echo lands the turn has not consumed it.
     * This is bubble chrome, never transcript content.
     */
    default void onSteerQueued(String sessionId, String messageId, boolean queued) {
    }
}
