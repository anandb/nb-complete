package github.anandb.netbeans.support;

import java.util.List;

/**
 * Picks which listed session replaces a vanished current session. Pure index
 * selection over JDK-only descriptors; the caller maps the index back to its
 * own session item type.
 *
 * <p>Priority: the last-viewed session, then the first session from the same
 * directory as the previous current session, then the first listed session.
 * Hidden (archived) sessions are eligible only when {@code showHidden} is set,
 * and the last-auto-loaded session is never re-picked. When the harness cannot
 * load sessions at all, nothing is picked: selecting one there would show a
 * session that never opens.
 */
public final class SessionFallbackSelection {

    private SessionFallbackSelection() {}

    /** One listed session: its id, effective directory, and whether it is hidden (archived). */
    public record Descriptor(String id, String directory, boolean hidden) {}

    /**
     * Index of the fallback session in {@code sessions}, or {@code -1} when none applies.
     *
     * @param sessions             the listed sessions, in display order
     * @param canLoad              whether the harness can load sessions at all
     * @param lastViewedEligible   whether the last-viewed candidate may be considered
     *                             (the current session is gone without an id)
     * @param lastViewedId         id of the last viewed session, or {@code null}
     * @param previousDirectory    directory of the previous current session, or {@code null}
     * @param lastAutoLoadId       id auto-loaded most recently; never re-picked, or {@code null}
     * @param showHidden           whether hidden (archived) sessions are eligible
     */
    public static int selectFallbackIndex(List<Descriptor> sessions, boolean canLoad,
                                          boolean lastViewedEligible, String lastViewedId,
                                          String previousDirectory, String lastAutoLoadId,
                                          boolean showHidden) {
        if (!canLoad) {
            return -1;
        }
        if (lastViewedEligible && lastViewedId != null && !lastViewedId.equals(lastAutoLoadId)) {
            for (int i = 0; i < sessions.size(); i++) {
                Descriptor candidate = sessions.get(i);
                if (candidate != null && lastViewedId.equals(candidate.id())
                        && visible(candidate, showHidden)) {
                    return i;
                }
            }
        }
        if (previousDirectory != null) {
            for (int i = 0; i < sessions.size(); i++) {
                Descriptor candidate = sessions.get(i);
                if (candidate != null && previousDirectory.equals(candidate.directory())
                        && candidate.id() != null && !candidate.id().equals(lastAutoLoadId)
                        && visible(candidate, showHidden)) {
                    return i;
                }
            }
        }
        for (int i = 0; i < sessions.size(); i++) {
            Descriptor candidate = sessions.get(i);
            if (candidate != null && candidate.id() != null && !candidate.id().equals(lastAutoLoadId)
                    && visible(candidate, showHidden)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean visible(Descriptor candidate, boolean showHidden) {
        return showHidden || !candidate.hidden();
    }
}
