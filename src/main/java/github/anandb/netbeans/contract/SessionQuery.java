package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import github.anandb.netbeans.model.Session;

import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.TurnState;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Read-only queries on the current session state.
 * UI layer should depend on this interface rather than the concrete SessionManager.
 */
@HexagonalPort
public interface SessionQuery {

    /** Returns the current active session ID, or null if no session is active. */
    String getCurrentSessionId();

    /**
     * Returns the persisted last viewed session ID for the active harness, or null when none
     * is recorded. Memory-backed via {@link SessionStore}, safe to call from the EDT.
     */
    default String getLastViewedSessionId() {
        return null;
    }

    /** Returns the working directory of the current session, or null. */
    String getCurrentSessionDirectory();

    /** Returns the current session state. */
    SessionState getCurrentState();

    /** Returns the current prompt state. */
    default TurnState getTurnState() {
        return TurnState.IDLE;
    }

    /** True when a prompt or its cancellation is active for the current session. */
    default boolean isTurnActive() {
        return getTurnState().isActive();
    }

    /** Returns available config options for the given session. */
    CompletableFuture<List<SessionConfigOption>> loadSessionFromServer(String sessionId, String cwd);

    /** Returns a custom title for a session, falling back to the default. */
    String getCustomTitle(String sessionId, String defaultTitle);

    /** Returns the display title for a session — custom title if set, else the server-provided title. */
    String getSessionTitle(String sessionId);

    /** Returns true if the given sessionId is a sub-agent/descendant of the current active session. */
    boolean isDescendantOfCurrent(String sessionId);

    /** Returns true if the session is marked as hidden locally. */
    boolean isHidden(String sessionId);

    /** Returns persisted context usage string ("used,size") for a session, or null. */
    String getContextUsage(String sessionId);

    /** Returns the cached session for the given ID, or null. */
    Session getSession(String sessionId);

    /** Returns the harness id configured for the current agent, or null. */
    String getHarnessId();

    /** Returns the model id currently in force for the given session, or null. */
    String getSessionModelId(String sessionId);

    /** Returns the working directory captured for the given session, or null. */
    String getSessionDirectory(String sessionId);

}
