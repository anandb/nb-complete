package github.anandb.netbeans.support;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import github.anandb.netbeans.model.ModelRecords.PlanEntry;

/**
 * One keyed plan held by the plan slideout, plus the selection rules that pick
 * which plan is visible. Extracted from {@code PlanPanel}; rendering stays with
 * the caller.
 *
 * <p>This class is one of the accepted {@code support/ -> model/} debt files
 * listed in {@code docs/agent/architecture.md}: it types itself against the
 * {@code model/} {@link PlanEntry} record.
 *
 * @param key             plan key (empty for the legacy unkeyed plan)
 * @param markdown        true for a markdown-content plan, false for entry items
 * @param cancelled       true when the plan was explicitly cancelled
 * @param entries         step entries; empty for markdown plans
 * @param markdownContent markdown body for markdown plans, otherwise null
 * @param path            source path for markdown plans, otherwise null
 * @param signature       step identity (contents and priorities, ignoring status)
 * @param order           monotonic stamp of the last update; higher is newer
 */
public record PlanState(String key, boolean markdown, boolean cancelled, List<PlanEntry> entries,
                        String markdownContent, String path, String signature, long order) {

    /** Key of the legacy unkeyed plan reported through plain {@code setEntries}. */
    public static final String LEGACY_KEY = "\u0000legacy";

    /** Builds an items plan; the step signature is keyed by {@code key} except for the legacy plan. */
    public static PlanState items(String key, List<PlanEntry> entries, long order) {
        String steps = planSignature(entries);
        String signature = key.equals(LEGACY_KEY) ? steps : key + "\u0003" + steps;
        return new PlanState(key, false, false, List.copyOf(entries), null, null, signature, order);
    }

    /** Builds a markdown plan; its signature covers content and source path. */
    public static PlanState markdown(String key, String content, String path, long order) {
        String signature = key + "\u0003md:" + content + "\u0001" + (path == null ? "" : path);
        return new PlanState(key, true, false, List.of(), content, path, signature, order);
    }

    /** A copy of this plan marked cancelled at {@code newOrder}. */
    public PlanState markCancelled(long newOrder) {
        return new PlanState(key, markdown, true, entries, markdownContent, path, signature, newOrder);
    }

    /** True when explicitly cancelled, or when every entry is cancelled. */
    public boolean isCancelled() {
        return cancelled || (!markdown && !entries.isEmpty()
                && entries.stream().allMatch(PlanState::isCancelledEntry));
    }

    /** True when every entry is completed or cancelled (and at least one entry exists). */
    public boolean isCompleted() {
        if (isCancelled() || markdown || entries.isEmpty()) {
            return false;
        }
        for (PlanEntry entry : entries) {
            if (!isCompleted(entry) && !isCancelledEntry(entry)) {
                return false;
            }
        }
        return true;
    }

    /** True when the plan is neither cancelled nor completed. */
    public boolean isInProgress() {
        return !isCancelled() && !isCompleted();
    }

    /** Number of entries with a completed status. */
    public int completedCount() {
        int done = 0;
        for (PlanEntry entry : entries) {
            if (isCompleted(entry)) {
                done++;
            }
        }
        return done;
    }

    /**
     * Tab-strip label: the markdown heading or source basename for markdown plans,
     * the plan key for keyed plans, otherwise {@code fallbackLabel} plus the
     * 1-based {@code fallbackIndex}.
     */
    public String displayLabel(int fallbackIndex, String fallbackLabel) {
        if (markdown) {
            String heading = markdownHeading(markdownContent);
            if (heading != null) {
                return heading;
            }
            String base = pathBasename(path);
            if (base != null) {
                return base;
            }
        }
        if (key != null && !key.isBlank() && !LEGACY_KEY.equals(key)) {
            return key;
        }
        return fallbackLabel + " " + fallbackIndex;
    }

    /** True when the entry status is a completed one. */
    public static boolean isCompleted(PlanEntry entry) {
        String status = entry.status() == null ? "" : entry.status().toLowerCase(Locale.ROOT);
        return "completed".equals(status) || "done".equals(status);
    }

    /** True when the entry status is a cancelled one. */
    public static boolean isCancelledEntry(PlanEntry entry) {
        String status = entry.status() == null ? "" : entry.status().toLowerCase(Locale.ROOT);
        return "cancelled".equals(status) || "canceled".equals(status);
    }

    /** First ATX heading line of {@code markdown}, or null when it has none. */
    public static String markdownHeading(String markdown) {
        if (markdown != null) {
            for (String line : markdown.lines().toList()) {
                String trimmed = line.stripLeading();
                int level = 0;
                while (level < trimmed.length() && trimmed.charAt(level) == '#') {
                    level++;
                }
                if (level >= 1 && level <= 6 && level < trimmed.length()
                        && Character.isWhitespace(trimmed.charAt(level))) {
                    String heading = trimmed.substring(level).trim();
                    if (!heading.isEmpty()) {
                        return heading;
                    }
                }
            }
        }
        return null;
    }

    private static String pathBasename(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String base = slash >= 0 ? path.substring(slash + 1) : path;
        return base.isBlank() ? null : base;
    }

    /** Step identity of a plan: contents and priorities, ignoring status changes. */
    private static String planSignature(List<PlanEntry> entries) {
        StringBuilder signature = new StringBuilder(entries.size() * 32);
        for (PlanEntry entry : entries) {
            signature.append(entry.priority()).append('\u0001')
                    .append(entry.content()).append('\u0002');
        }
        return signature.toString();
    }

    /**
     * The plan to show when nothing pins the choice: the latest in-progress plan,
     * else the latest non-cancelled one, else the latest overall.
     */
    public static String bestKey(Map<String, PlanState> plans) {
        String active = latestInProgressKey(plans, null);
        if (active != null) {
            return active;
        }
        String nonCancelled = latestNonCancelledKey(plans, null);
        if (nonCancelled != null) {
            return nonCancelled;
        }
        return latestPlanKey(plans, null);
    }

    /** Key of the newest in-progress plan other than {@code excludeKey}, or null. */
    public static String latestInProgressKey(Map<String, PlanState> plans, String excludeKey) {
        PlanState best = null;
        String bestKey = null;
        for (Map.Entry<String, PlanState> entry : plans.entrySet()) {
            if (entry.getKey().equals(excludeKey)) {
                continue;
            }
            PlanState state = entry.getValue();
            if (state.isInProgress() && (best == null || state.order() > best.order())) {
                best = state;
                bestKey = entry.getKey();
            }
        }
        return bestKey;
    }

    /** Key of the newest non-cancelled plan other than {@code excludeKey}, or null. */
    public static String latestNonCancelledKey(Map<String, PlanState> plans, String excludeKey) {
        PlanState best = null;
        String bestKey = null;
        for (Map.Entry<String, PlanState> entry : plans.entrySet()) {
            if (entry.getKey().equals(excludeKey)) {
                continue;
            }
            PlanState state = entry.getValue();
            if (!state.isCancelled() && (best == null || state.order() > best.order())) {
                best = state;
                bestKey = entry.getKey();
            }
        }
        return bestKey;
    }

    private static String latestPlanKey(Map<String, PlanState> plans, String excludeKey) {
        PlanState latest = null;
        String latestKey = null;
        for (Map.Entry<String, PlanState> entry : plans.entrySet()) {
            if (entry.getKey().equals(excludeKey)) {
                continue;
            }
            PlanState state = entry.getValue();
            if (latest == null || state.order() > latest.order()) {
                latest = state;
                latestKey = entry.getKey();
            }
        }
        return latestKey;
    }

    /**
     * The visible plan key after {@code updatedKey} was replaced by {@code updated}
     * in {@code plans}: the updated plan when nothing (valid) is showing, the other
     * active plan when the visible one stopped progressing, the updated plan when
     * it progresses or the visible one was cancelled; otherwise the visible plan.
     * A user-pinned selection always wins.
     */
    public static String visibleKeyAfterUpdate(Map<String, PlanState> plans, String visibleKey,
                                               boolean userSelected, String updatedKey, PlanState updated) {
        if (visibleKey == null || !plans.containsKey(visibleKey)) {
            return updatedKey;
        }
        if (userSelected) {
            return visibleKey;
        }
        if (visibleKey.equals(updatedKey)) {
            if (!updated.isInProgress()) {
                String otherActive = latestInProgressKey(plans, updatedKey);
                if (otherActive != null) {
                    return otherActive;
                }
            }
            return visibleKey;
        }
        PlanState current = plans.get(visibleKey);
        if (current != null && current.isInProgress()) {
            // Both plans are in progress (or current is still active): stay on the current one.
            return visibleKey;
        }
        if (updated.isInProgress() || (current != null && current.isCancelled() && !updated.isCancelled())) {
            return updatedKey;
        }
        return visibleKey;
    }
}
