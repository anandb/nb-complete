package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/**
 * Write operations for session lifecycle management.
 * UI layer should depend on this interface rather than the concrete SessionManager.
 */
@HexagonalPort
public interface SessionControl extends SessionQuery {

    /** Registers a session lifecycle listener. */
    void addSessionListener(SessionListener listener);

    /** Unregisters a session lifecycle listener. */
    void removeSessionListener(SessionListener listener);

    /** Creates a new session in the given directory. */
    CompletableFuture<Session> createSession(String cwd);

    /** Loads an existing session by ID. Returns true if load starts successfully. */
    boolean loadSession(String sessionId);

    /**
     * Loads an existing session using the project directory carried by the
     * session snapshot instead of resolving one from a volatile workspace field.
     */
    default boolean loadSession(Session session) {
        return session != null && loadSession(session.id());
    }

    /**
     * Whether this server process can load sessions at all. False once the agent
     * answered {@code session/load} with JSON-RPC "method not found" (some
     * harnesses advertise {@code loadSession} but do not implement it); the UI
     * then keeps the current session instead of selecting one that can never load.
     */
    boolean canLoadSessions();

    /** Loads an existing session, optionally marking it as a startup load. Returns true if load starts successfully. */
    boolean loadSession(String sessionId, boolean isStartup);

    /**
     * Replays a session's full history from the server ({@code session/load}) even
     * when the agent advertises {@code session/resume}. Used by toolbar reload and
     * "show all messages", which need the complete transcript rather than a resume.
     */
    default boolean reloadSession(String sessionId) {
        return loadSession(sessionId);
    }

    /** Replays a session's full history using its session snapshot's project directory. */
    default boolean reloadSession(Session session) {
        return session != null && reloadSession(session.id());
    }

    /**
     * Whether {@code sessionId} can be switched to from a local UI thread cache without
     * a full {@code session/load} replay: live on the current server generation, not
     * blocked by a pending server cwd restart, and allowed by the session state machine.
     */
    default boolean canActivateCachedSession(String sessionId) {
        return false;
    }

    /** Whether this cached session snapshot can be switched to. */
    default boolean canActivateCachedSession(Session session) {
        return session != null && canActivateCachedSession(session.id());
    }

    /**
     * Activates {@code sessionId} after the UI has already refreshed its bubbles from the
     * thread cache. Avoids {@code session/load}; when the agent advertises
     * {@code session/resume}, issues {@code session/resume} afterward to reattach and
     * refresh config options.
     *
     * @return {@code true} if the cached switch was accepted, {@code false} if the caller
     *         should fall back to {@link #loadSession(String)}
     */
    default boolean activateCachedSession(String sessionId) {
        return loadSession(sessionId);
    }

    /** Activates a cached session snapshot. */
    default boolean activateCachedSession(Session session) {
        return session != null && activateCachedSession(session.id());
    }

    /** Sets a configuration option for a session. */
    CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, String value);

    /**
     * Sets a boolean configuration option for a session. ACP requires a distinct
     * {@code {type: "boolean", value: true|false}} payload rather than a string value.
     */
    default CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, boolean value) {
        return CompletableFuture.completedFuture(null);
    }

    /** Switches the active agent mode for a session (ACP session/set_mode). */
    CompletableFuture<Void> setSessionMode(String sessionId, String modeId);

    /** Switches the model for a session (ACP session/set_model; Hermes-style agents). */
    CompletableFuture<Void> setSessionModel(String sessionId, String modelId);

    /** Renames a session. A harness that can retitle server-side learns the new name too. */
    void renameSession(String sessionId, String newTitle);

    /**
     * Deletes a session on the server and drops it from the list. Completes with
     * {@code false} when the harness does not advertise {@code session/delete} or the call
     * failed; the caller shows that instead of pretending the row is gone.
     */
    default CompletableFuture<Boolean> deleteSession(String sessionId) {
        return CompletableFuture.completedFuture(false);
    }

    /** True when the harness advertised {@code session/delete}, so deleting is offered. */
    default boolean canDeleteSession() {
        return false;
    }

    /**
     * Forks a session on the server and completes with the new session id, or
     * {@code null} when the harness does not advertise {@code session/fork} or the
     * call failed. The caller decides whether to switch to the fork.
     */
    default CompletableFuture<String> forkSession(String sessionId) {
        return CompletableFuture.completedFuture(null);
    }

    /** True when the harness advertised {@code session/fork}, so forking is offered. */
    default boolean canForkSession() {
        return false;
    }

    /** True when the harness can move a session's working directory without a restart. */
    default boolean canChangeWorkingDirectory() {
        return false;
    }

    /**
     * Moves a session's working directory live (no process restart, no terminated sessions).
     * Completes with {@code false} when the harness cannot do it or the call failed.
     */
    default CompletableFuture<Boolean> changeWorkingDirectory(String sessionId, String directory) {
        return CompletableFuture.completedFuture(false);
    }

    /** Registers a handler invoked after session/new response but before the
     *  preamble is sent. The handler receives (sessionId, configOptions) and
     *  runs on the async thread — it MUST block until configuration is complete.
     *  Intended for showing a modal config dialog before preamble proceeds. */
    void setBeforePreambleHandler(
            BiFunction<String, List<SessionConfigOption>, CompletableFuture<Void>> handler);

    /** Creates a new session in the given directory (convenience). */
    void createNewSession(String explicitCwd);

    /** Closes the current session. */
    void closeSession();

    /** Refreshes the session list from the server. */
    void refreshSessions();

    /** Re-filters the cached session list into the dropdown without querying server or reloading. */
    void refreshSessionList();

    /** Stops the active prompt; return promptly and enqueue protocol I/O off the EDT. */
    void stopCurrentMessage();


    /** Notifies lifecycle services that a user prompt has been accepted. */
    default void onTurnStarted() {
    }

    /** Starts turn tracking for an explicit session, defaulting to the current session. */
    default void onTurnStarted(String sessionId) {
        onTurnStarted();
    }

    /** Notifies lifecycle services that the current turn has ended. */
    void onTurnEnded();

    /** Ends only the turn associated with {@code sessionId}; stale session callbacks are ignored. */
    default void onTurnEnded(String sessionId) {
        onTurnEnded();
    }

    /** Returns true when the current session is ready to accept a prompt. */
    boolean canSendMessage();

    /** Returns true only while a prompt is running for the current session. */
    boolean canStopMessage();

    /** Forces cancellation of the current prompt without changing session readiness. */
    void forceCancelCurrentMessage();

    /** Toggles the hidden attribute for a session in local storage. */
    void setHidden(String sessionId, boolean hidden);

    /**
     * Hides or unhides several sessions in one go. The default delegates to
     * {@link #setHidden}; implementations should override it so a bulk change
     * costs one lock acquisition and one store write instead of N.
     */
    default void setHiddenBulk(Collection<String> sessionIds, boolean hidden) {
        if (sessionIds == null) {
            return;
        }
        for (String sessionId : sessionIds) {
            setHidden(sessionId, hidden);
        }
    }

    /** Persists context usage (used, size) for a session so it survives reload. */
    void setContextUsage(String sessionId, long used, long size);

    /** Schedules a manual reconnect prompt to be sent on next session load. */
    void scheduleManualReconnectPrompt();

    /**
     * Recovers a session that was provisionally activated from the UI cache without a
     * {@code session/resume} round-trip when its first prompt fails, falling back to a full
     * {@code session/load}. Returns {@code true} if recovery was triggered.
     */
    default boolean recoverProvisionalSession(String sessionId) {
        return false;
    }

    /** Recovers a provisional cached session using its session snapshot's directory. */
    default boolean recoverProvisionalSession(Session session) {
        return session != null && recoverProvisionalSession(session.id());
    }
}
