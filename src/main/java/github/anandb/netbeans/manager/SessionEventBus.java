package github.anandb.netbeans.manager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.TurnState;

/**
 * Listener registry and fan-out for session lifecycle events.
 * Extracted from SessionManager so the facade only owns state transitions.
 */
final class SessionEventBus {

    private final List<SessionListener> listeners = new CopyOnWriteArrayList<>();

    void add(SessionListener listener) {
        listeners.add(listener);
    }

    void remove(SessionListener listener) {
        listeners.remove(listener);
    }

    void sessionLoading(boolean loading) {
        snapshot().forEach(l -> l.onSessionLoading(loading));
    }

    void turnStateChanged(TurnState state) {
        snapshot().forEach(listener -> listener.onTurnStateChanged(state));
    }


    void sessionUpdate(SessionUpdate update) {
        snapshot().forEach(l -> l.onSessionUpdate(update));
    }

    void sessionListUpdated(List<Session> sessions) {
        snapshot().forEach(l -> l.onSessionListUpdated(sessions));
    }

    void sessionStarted(String sessionId) {
        snapshot().forEach(l -> l.onSessionStarted(sessionId));
    }

    void sessionLoaded(String sessionId, List<SessionConfigOption> options, boolean isStartup) {
        snapshot().forEach(l -> l.onSessionLoaded(sessionId, options, isStartup));
    }

    void sessionProgress(int percent) {
        snapshot().forEach(l -> l.onSessionProgress(percent));
    }

    void sessionError(String message) {
        snapshot().forEach(l -> l.onSessionError(message));
    }

    /** A {@code session/load} failure the caller keeps alive; the thread still needs the
     *  reason, or it renders an empty session as if the load had succeeded. */
    void sessionLoadFailed(String sessionId, String reason) {
        snapshot().forEach(l -> l.onSessionLoadFailed(sessionId, reason));
    }

    void sessionRenamed(String sessionId) {
        snapshot().forEach(l -> l.onSessionRenamed(sessionId));
    }

    void allProjectsClosed() {
        snapshot().forEach(SessionListener::onAllProjectsClosed);
    }

    void preambleStarted(String sessionId) {
        snapshot().forEach(l -> l.onPreambleStarted(sessionId));
    }

    void preambleDone() {
        snapshot().forEach(SessionListener::onPreambleDone);
    }

    void mcpServersStatus(McpSessionStatus status) {
        snapshot().forEach(l -> l.onMcpServersStatus(status));
    }

    void internalMessageSent(String sessionId) {
        snapshot().forEach(listener -> listener.onInternalMessageSent(sessionId));
    }

    void internalMessageDone(String sessionId) {
        snapshot().forEach(listener -> listener.onInternalMessageDone(sessionId));
    }

    void serverRestarted() {
        snapshot().forEach(SessionListener::onServerRestarted);
    }

    void sessionEvicted(String sessionId) {
        snapshot().forEach(l -> l.onSessionEvicted(sessionId));
    }

    /** A copy keeps a listener that mutates the registry from causing a CME mid-fan-out. */
    private List<SessionListener> snapshot() {
        return new ArrayList<>(listeners);
    }
}
