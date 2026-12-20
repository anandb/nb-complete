package github.anandb.netbeans.ui.components.session;

import github.anandb.netbeans.contract.SessionControl;

/** Toggles a session's archive flag. */
public final class SessionArchive {

    private SessionArchive() {
    }

    /** Toggles {@code sessionId}; a null service or id is a no-op. */
    public static void toggle(SessionControl sessions, String sessionId) {
        if (sessions == null || sessionId == null) {
            return;
        }
        boolean newHidden = !sessions.isHidden(sessionId);
        sessions.setHidden(sessionId, newHidden);
        sessions.refreshSessions();
    }
}
