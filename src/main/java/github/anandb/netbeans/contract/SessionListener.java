package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnState;
import java.util.List;

/** Listener for session lifecycle events. */
@HexagonalPort
public interface SessionListener {

    /** Fired when the list of available sessions changes. */
    void onSessionListUpdated(List<Session> sessions);

    /** Fired when a new session has been created and is ready. */
    void onSessionStarted(String sessionId);

    /** Fired when a session finishes loading from the server. */
    void onSessionLoaded(String sessionId, List<SessionConfigOption> configOptions, boolean isStartup);

    /** Fired to show/hide a loading indicator. */
    void onSessionLoading(boolean isLoading);

    /** Fired when the current prompt state changes. */
    default void onTurnStateChanged(TurnState state) {}

    /** Fired to report session loading progress (0-100). */
    default void onSessionProgress(int percent) {}

    /** Fired when a session operation fails. */
    void onSessionError(String message);

    /**
     * Fired when {@code session/load} failed but the session was kept (it may still be live on
     * the server), so the UI reports the reason in the thread instead of showing an empty,
     * apparently loaded session.
     * @param sessionId the session that failed to load
     * @param reason the harness's own explanation ({@code error.data.details}), else the RPC
     *               message
     */
    default void onSessionLoadFailed(String sessionId, String reason) {}

    /** Fired for every SSE session/update notification. */
    void onSessionUpdate(SessionUpdate update);

    /** Fired when the preamble has been sent (or skipped because empty).
     *  Only called for new sessions. Used to hide the session-loading
     *  progress bar once the preamble response completes. */
    default void onPreambleDone() {}

    /** Fired when the preamble starts being posted. UI should show a
     *  bubble indicating that the preamble is being sent.
     * @param sessionId the session posting it; consumers that render into the
     *                  thread must re-check it on the EDT, since the user can
     *                  switch sessions before the callback runs. */
    default void onPreambleStarted(String sessionId) {}

    /** Fired when a session has been renamed locally. UI should update the
     *  dropdown display without reloading the entire conversation. */
    default void onSessionRenamed(String sessionId) {}

    /** Fired when all open projects have been closed. The UI should clear
     *  the input area since there is no active project context. */
    default void onAllProjectsClosed() {}

    /** Fired when an internal message (e.g. warmup, preamble) is sent. */
    default void onInternalMessageSent() {}

    /** Fired when an internal message completes. */
    default void onInternalMessageDone() {}

    /** Internal prompt callbacks remain session-scoped across asynchronous loads. */
    default void onInternalMessageSent(String sessionId) {
        onInternalMessageSent();
    }

    default void onInternalMessageDone(String sessionId) {
        onInternalMessageDone();
    }

    /**
     * Fired once for a new session, after it exists and before the preamble is posted: the MCP
     * servers the accepted {@code session/new} request carried, plus the facts needed to explain
     * an empty list. The UI renders it as one info bubble.
     */
    default void onMcpServersStatus(McpSessionStatus status) {}

    /**
     * Fired when the ACP server process restarts or disconnects so UI-side session caches
     * (such as compressed chat thread snapshots) are flushed immediately.
     */
    default void onServerRestarted() {}

    /**
     * Fired when a session is deleted or closed so UI-side caches for that session
     * (such as compressed chat thread snapshots) are evicted immediately.
     */
    default void onSessionEvicted(String sessionId) {}
}
