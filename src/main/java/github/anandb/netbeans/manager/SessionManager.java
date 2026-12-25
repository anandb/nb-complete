package github.anandb.netbeans.manager;

import static org.openide.util.NbBundle.getMessage;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.ConfigOptionConverter;
import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.contract.SessionStore;
import github.anandb.netbeans.model.ModelsInfo;

import github.anandb.netbeans.model.ModesInfo;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.contract.ProjectQuery;

import org.apache.commons.lang3.StringUtils;
import org.netbeans.api.project.Project;

import javax.swing.SwingUtilities;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import org.openide.util.NbPreferences;
import org.openide.util.RequestProcessor;
import org.openide.util.Lookup;
import org.openide.util.lookup.ServiceProvider;
import org.openide.util.lookup.ServiceProviders;

import java.util.logging.Level;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionListener;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.ContextReportQuery;
import github.anandb.netbeans.contract.SessionExportControl;
import github.anandb.netbeans.manager.strategy.MessageTypeRegistry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.ContextReport;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.support.SlidingTask;
import github.anandb.netbeans.support.TempImageDir;

import org.apache.commons.lang3.exception.ExceptionUtils;

import static org.apache.commons.lang3.StringUtils.isBlank;

import github.anandb.netbeans.model.Harness;

/**
 * Manages the state and lifecycle of chat sessions.
 * Decouples session logic from the AssistantTopComponent UI.
 *
 * <h3>Lifecycle</h3>
 * Session readiness and prompt activity use separate state machines.
 *
 * <h3>SSE Message Routing</h3>
 * Incoming {@code session/update} messages from the ACP server are received
 * via {@code SessionLifecycleHandler.displayMessage()} and dispatched to
 * {@code MessageTypeRegistry.handle()} for type-based routing. See
 * {@code strategy/MessageTypeRegistry.java} for the dispatch chain.
 *
 * <h3>Preamble</h3>
 * On new session creation, this class sends a combined prompt of
 * critical rules ({@link PluginSettings#getCriticalRules()}) followed by
 * the preamble ({@link PluginSettings#getPreamble()}), both as an
 * assistant-only message with {@code audience: ["assistant"]}.
 *
 * <h3>Reconnection</h3>
 * When the server disconnects, {@code AcpReconnectManager} handles up to 3
 * reconnection attempts with linear backoff (3s, 6s, 9s). On successful
 * reconnection, the current session is automatically reloaded.
 */
@ServiceProviders({
    @ServiceProvider(service = SessionControl.class),
    @ServiceProvider(service = ContextReportQuery.class),
    @ServiceProvider(service = SessionExportControl.class)
})
public class SessionManager implements SessionQuery, SessionControl,
        ContextReportQuery, SessionExportControl {

    private final SessionMetadataStore metadata = new SessionMetadataStore(SessionManager::agentName);

    private static final Logger LOG = Logger.from(SessionManager.class);

    private static final RequestProcessor SESSION_REFRESH_RP =
            new RequestProcessor("ACP-SessionRefresh", 1);

    /** Delayed session timers and retries; keeps them off the shared default pool. */
    private static final RequestProcessor TIMER_RP = new RequestProcessor("ACP-Timers", 2);

    /** Server spawn/rebind work; a process start must not borrow a common-pool thread. */
    private static final RequestProcessor PROCESS_RP = new RequestProcessor("ACP-ProcessLifecycle", 1);
    private static final int PROJECT_REFRESH_DELAY_MS = 250;

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private final SessionEventBus events = new SessionEventBus();

    /**
     * Explicit {@code createSession}/{@code loadSession} calls currently in flight.
     * A restart they cause fires the ready handler; that handler must not schedule
     * its own auto-load, or it can rebind back to the previous project and kill the
     * session the explicit operation just started.
     */
    private final AtomicInteger explicitSessionOps = new AtomicInteger();

    private final SessionStateMachine stateMachine = new SessionStateMachine();
    private volatile String currentSessionId;

    /** Server generation whose unsupported-load notice was already shown. */
    private volatile long loadUnsupportedNoticeGeneration = -1;
    private final SessionCacheManager cacheManager = new SessionCacheManager();
    private final Consumer<SessionUpdate> sseListener = this::handleSseUpdate;
    private final ProcessManager processManager;
    private final SessionRpcClient rpcClient;
    private final SlidingTask projectRefreshTask = new SlidingTask(
            SESSION_REFRESH_RP, PROJECT_REFRESH_DELAY_MS, this::refreshSessions);
    private final PreambleSender preambleSender;

    /** True if a manual reconnect was initiated by the user. */
    private volatile boolean manualReconnectPending;

    /** Sessions opened by the server process and their per-generation option cache. */
    private final LoadedSessionRegistry loadedSessions;
    private final SessionRetryCoordinator retryCoordinator;
    private final SessionCatalog sessionCatalog;
    private final TurnLifecycleController turnLifecycle;
    private final TranscriptExportCoordinator transcriptExports;
    private final SessionOptionsCoordinator sessionOptions;

    /** Returns the harness id configured for the current agent, or null. */
    @Override
    public String getHarnessId() {
        return agentName();
    }

    /** Returns the model id currently in force for the session, or null. */
    @Override
    public String getSessionModelId(String sessionId) {
        return sessionOptions.getSessionModelId(sessionId);
    }

    /** Returns the working directory captured for the session, or null. */
    @Override
    public String getSessionDirectory(String sessionId) {
        Session session = getSession(sessionId);
        return session != null ? session.effectiveDirectory() : null;
    }

    /**
     * Returns the current harness ID from preferences, or {@code null} if none
     * is configured (including a blank Options value). Used to build
     * agent-qualified preference keys.
     */
    private static String agentName() {
        String id = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR)
                .get(PreferenceKeys.ACP_HARNESS_ID, null);
        return isBlank(id) ? null : id;
    }


    /** True when the harness has no session/list and the plugin tracks IDs locally. */
    private boolean tracksSessionsLocally() {
        Harness caps = processManager.getCapabilities();
        return caps != null && !caps.supportsSessionList();
    }

    /**
     * Overrides the store, bypassing the service registry. Tests use this so a
     * unit test never opens the real database under the user directory.
     */
    void setStoreForTest(SessionStore store) {
        metadata.setStoreForTest(store);
    }

    /** @see SessionQuery#getCustomTitle(String, String) */
    @Override
    public String getCustomTitle(String sessionId, String defaultTitle) {
        return metadata.customTitle(sessionId, defaultTitle);
    }

    /** @see SessionQuery#getSessionTitle(String) */
    @Override
    public String getSessionTitle(String sessionId) {
        if (sessionId == null) return null;
        Session s = cacheManager.getCachedSession(sessionId);
        if (s == null) return null;
        String serverTitle = s.title();
        if (serverTitle == null || serverTitle.isBlank()) {
            serverTitle = sessionId;
        }
        return getCustomTitle(sessionId, serverTitle);
    }

    /** Stores a session's custom title. An instance method so the write lands on
     *  the same instance whose caches the caller just updated. */
    void setCustomTitle(String sessionId, String title) {
        metadata.setCustomTitle(sessionId, title);
    }

    // --- hidden session flag (stored locally) -------------------------------

    @Override
    public boolean isHidden(String sessionId) {
        return metadata.hidden(sessionId);
    }

    @Override
    public void setHidden(String sessionId, boolean hidden) {
        metadata.setHidden(sessionId, hidden);
    }

    /**
     * Bulk form of {@link #setHidden}: one lock acquisition and one store call for
     * the whole set, so archiving N sessions costs one write instead of N.
     */
    @Override
    public void setHiddenBulk(Collection<String> sessionIds, boolean hidden) {
        metadata.setHiddenBulk(sessionIds, hidden);
    }
    // -------------------------------------------------------------------------

    // --- persisted context usage (used/size) ---------------------------------

    @Override
    public String getContextUsage(String sessionId) {
        return metadata.usage(sessionId);
    }

    @Override
    public Session getSession(String sessionId) {
        return cacheManager.getCachedSession(sessionId);
    }

    @Override
    public void setContextUsage(String sessionId, long used, long size) {
        metadata.setUsage(sessionId, used, size);
    }

    // -------------------------------------------------------------------------

    /** Test hook: shrinks the model-restore retry delays so tests need not wait. */
    void setModelRestoreRetryDelaysForTest(long[] delaysMs) {
        retryCoordinator.setModelRestoreRetryDelaysForTest(delaysMs);
    }

    /** Test hook: marks the startup window without going through a handshake. */
    void setHarnessStartupPendingForTest(boolean pending) {
        retryCoordinator.setHarnessStartupPendingForTest(pending);
    }

    /** Test hook: shrinks the startup retry delays so tests need not wait. */
    void setStartupRetryDelaysForTest(long[] delaysMs) {
        retryCoordinator.setStartupRetryDelaysForTest(delaysMs);
    }

    /** Test hook for exercising the capture drain deadline without waiting ten seconds. */
    void setTranscriptCaptureMaxDrainMsForTest(long maxDrainMs) {
        transcriptExports.setMaxDrainMsForTest(maxDrainMs);
    }

    /** Test hook for exercising the whole-capture timeout without waiting two minutes. */
    void setTranscriptCaptureTimeoutMsForTest(long timeoutMs) {
        transcriptExports.setTimeoutMsForTest(timeoutMs);
    }

    public SessionManager() {
        ProjectQuery projectQuery = Lookup.getDefault().lookup(ProjectQuery.class);
        if (projectQuery != null) {
            projectQuery.setProjectOpenListener(this::handleProjectOpened);
            projectQuery.setProjectCloseListener(this::handleProjectClosed);
        }

        // Capture the singleton once: handlers and async callbacks must use this
        // instance, not a fresh ProcessManager.getInstance() lookup on a pool
        // thread (a static mock is thread-local, so a lookup there resolves the
        // real singleton and breaks unit tests).
        this.processManager = ProcessManager.getInstance();
        this.loadedSessions = new LoadedSessionRegistry(processManager::serverGeneration);
        this.retryCoordinator = new SessionRetryCoordinator(
                processManager, TIMER_RP, this::getHarnessId);
        this.turnLifecycle = new TurnLifecycleController(
                stateMachine::getState, () -> currentSessionId, processManager::serverGeneration,
                processManager::stopMessage,
                this::abortTranscriptForUserTurn,
                events::turnStateChanged);
        this.transcriptExports = new TranscriptExportCoordinator(
                processManager, stateMachine, turnLifecycle, retryCoordinator, cacheManager, TIMER_RP,
                () -> currentSessionId,
                this::getSessionDirectory,
                this::sendLoadSessionRequest,
                () -> explicitSessionOps.incrementAndGet(),
                () -> explicitSessionOps.decrementAndGet());
        this.rpcClient = new SessionRpcClient(processManager);
        this.preambleSender = new PreambleSender(events, this::sendAssistantPrompt,
                () -> rpcClient.lastCreateAttachedSystemPrompt());

        // Register for SSE updates to route them to the active session
        processManager.addSseListener(sseListener);
        this.sessionCatalog = new SessionCatalog(
                processManager, rpcClient, cacheManager, retryCoordinator);
        this.sessionOptions = new SessionOptionsCoordinator(
                processManager, rpcClient, loadedSessions, cacheManager, metadata, events,
                () -> currentSessionId);

        // Reset state machine and notify UI when server crashes
        processManager.setCrashHandler(() -> {
            loadedSessions.clear();
            turnLifecycle.clearTurnState();
            stateMachine.transitionTo(SessionState.IDLE);
            events.serverRestarted();
            events.sessionError(getMessage(SessionManager.class, "ERR_ServerDisconnected"));
        });

        // Reset sticky session state on EVERY manual server restart (Restart
        // Server button, global-config flow, executable-path preference change).
        // The crash handler resets state on disconnect; this hook does the same before manual restarts.
        processManager.setPreRestartHandler(this::resetForServerRestart);

        // Flush loaded-session caches and UI thread snapshots whenever the server
        // process stops directly (including project-switch rebinds that bypass
        // preRestartHandler and can complete readyFuture before readyHandler runs).
        processManager.setServerStopHandler(() -> {
            loadedSessions.clear();
            events.serverRestarted();
        });

        // Auto-reload last session after successful reconnect
        processManager.setReadyHandler(() -> {
            // A new process (first start, restart, harness switch) has to finish
            // its own startup before it can answer session calls; open the retry
            // window the session/list and session/load paths consult.
            retryCoordinator.beginHarnessStartupWindow();
            if (loadedSessions.clearIfGenerationChanged()) {
                events.serverRestarted();
            }
            TempImageDir.setHarness(agentName());
            String sid = currentSessionId;
            if (sid != null && explicitSessionOps.get() == 0) {
                SwingUtilities.invokeLater(() -> loadSession(sid));
            }
        });

        stateMachine.addListener(newState -> events.sessionLoading(newState == SessionState.LOADING));
    }

    private void handleSseUpdate(SessionUpdate update) {
        if (update.update() != null && update.update().sessions() != null) {
            update.update().sessions().forEach(cacheManager::cacheSession);
        }

        String updateSessionId = update.sessionId();
        loadedSessions.clearProvisional(updateSessionId);
        applySessionTitle(update, updateSessionId);
        SessionUpdate.UpdateData data = update.update();
        if (data != null && data.type() == MessageType.config_option_update) {
            loadedSessions.mergeOptions(updateSessionId, data.configOptions());
        }

        // A background transcript capture owns the replay stream for its session:
        // collect it for export instead of routing it to the display pipeline.
        if (transcriptExports.routeUpdate(update, updateSessionId)) {
            return;
        }

        // Capture once: currentSessionId is volatile and can change between the
        // equality check and the descendant query, routing updates to the wrong
        // session (TOCTOU).
        String currentSid = this.currentSessionId;
        // A harness system notice (Kiro rate-limit pauses) is account-wide and carries no
        // session id; it belongs to the panel the user is looking at, not to a background one.
        // The null-session requirement keeps a wire-sent system_notice scoped to its own
        // session from bypassing the background filter through this synthetic-only route.
        boolean globalSystemNotice = updateSessionId == null
                && update.update() != null
                && update.update().type() == MessageType.system_notice;
        if (globalSystemNotice
                || (updateSessionId != null
                    && (updateSessionId.equals(currentSid)
                        || cacheManager.isDescendantOfCurrent(updateSessionId, currentSid)))) {
            events.sessionUpdate(update);
        } else {
            LOG.fine("Ignoring update for background session: {0}", updateSessionId);
        }
    }

    /**
     * Applies a live rename ({@code session_info_update.title}) to the id-keyed cache and the
     * dropdown. OpenCode reports a generated or model-chosen name this way; without it the
     * title changes only on the next {@code session/list}.
     */
    private void applySessionTitle(SessionUpdate update, String sessionId) {
        SessionUpdate.UpdateData data = update.update();
        if (data == null || data.type() != MessageType.session_info_update || sessionId == null) {
            return;
        }
        if (cacheManager.renameSession(sessionId, data.title())) {
            LOG.fine("Session renamed by the harness: {0}", sessionId);
            events.sessionRenamed(sessionId);
        }
    }

    @Override
    public boolean isDescendantOfCurrent(String sessionId) {
        return cacheManager.isDescendantOfCurrent(sessionId, currentSessionId);
    }

    @Override
    public void addSessionListener(SessionListener listener) {
        events.add(listener);
    }

    @Override
    public void removeSessionListener(SessionListener listener) {
        events.remove(listener);
    }

    @Override
    public String getCurrentSessionId() {
        return currentSessionId;
    }

    @Override
    public String getLastViewedSessionId() {
        return metadata.lastViewedSessionId();
    }

    @Override
    public String getCurrentSessionDirectory() {
        String sessionId = currentSessionId;
        if (sessionId == null) {
            return null;
        }
        Session session = cacheManager.getCachedSession(sessionId);
        return session != null ? session.effectiveDirectory() : null;
    }

    @Override
    public SessionState getCurrentState() {
        return stateMachine.getState();
    }

    @Override
    public TurnState getTurnState() {
        return turnLifecycle.getTurnState();
    }

    @Override
    public boolean isTurnActive() {
        return turnLifecycle.isTurnActive();
    }

    public SessionStateMachine getStateMachine() {
        return stateMachine;
    }

    @Override
    public boolean canSendMessage() {
        return stateMachine.canSendMessage();
    }

    @Override
    public boolean canStopMessage() {
        return turnLifecycle.canStopMessage();
    }

    @Override
    public void forceCancelCurrentMessage() {
        stopCurrentMessage();
    }

    @Override
    public void setBeforePreambleHandler(BiFunction<String, List<SessionConfigOption>, CompletableFuture<Void>> handler) {
        preambleSender.setBeforeHandler(handler);
    }

    @Override
    public void scheduleManualReconnectPrompt() {
        this.manualReconnectPending = true;
    }

    // --- Session CRUD (moved from ProcessManager) ---

    public CompletableFuture<List<Session>> getSessions(String directory) {
        return sessionCatalog.getSessions(directory);
    }

    public CompletableFuture<List<Session>> getSessionsForDirectories(List<String> directories) {
        return sessionCatalog.getSessionsForDirectories(directories);
    }

    @Override
    public CompletableFuture<Session> createSession(String cwd) {
        // Do NOT fall back to System.getProperty("user.dir") which points at the
        // IDE launcher directory and would cause the server to sandbox the session
        // in the wrong project. Fail fast instead.
        if (cwd == null) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("cwd must not be null — provide a valid project directory"));
        }
        LOG.log(Level.FINE, "Creating new session with CWD: {0}", cwd);
        final String finalCwd = ProjectPaths.nativeForm(cwd);
        final long start = System.nanoTime();
        explicitSessionOps.incrementAndGet();
        return retryCoordinator.withMcpFallback("session/new",
                () -> sendCreateSessionRequest(finalCwd, start), start, true)
                .whenComplete((res, ex) -> explicitSessionOps.decrementAndGet());
    }

    private CompletableFuture<Session> sendCreateSessionRequest(String finalCwd, long start) {
        // Experimental cwd binding: bind the server to this session's working
        // directory first; a rebind restarts the process (terminating its tree),
        // so it runs off the caller and the readiness gate below waits for the
        // restarted server to finish initializing. When the setting is off, use
        // the v1.27.0 behaviour exactly: never start or rebind from a session
        // request, only wait for the server the startup/restart paths own.
        CompletableFuture<Void> prepared = prepareServerBind(finalCwd);
        return prepared
                // Gate on the ACP server's readiness: MCP's waitForReady() returns
                // immediately when the embedded MCP server is disabled, which let
                // session/new race ahead of process startup ("Server not started").
                .thenCompose(v -> processManager.whenReady())
                .thenCompose(v -> processManager.getToolExecutor().waitForReady())
                .orTimeout(60, TimeUnit.SECONDS)
                .thenCompose(v -> {
                    return rpcClient.createSession(finalCwd);
                })
                .thenApply(res -> {
                    long durationMs = (System.nanoTime() - start) / 1_000_000;
                    LOG.info("session/new completed in {0}ms", durationMs);
                    // A session opened successfully: the harness finished starting.
                    retryCoordinator.markHarnessWarm();
                    try {
                        Session s = MAPPER.treeToValue(res, Session.class);
                        LOG.info("session/new extracted sessionId: {0}, title: {1}", s.id(), s.title());

                        // Use session ID as title if server didn't provide one.
                        // Preserve models/modes — Hermes reports them in session/new
                        // and sends no title, so this branch always ran for it.
                        if (StringUtils.isBlank(s.title())) {
                            s = s.toBuilder().title(s.id()).build();
                            LOG.info("session/new: using sessionId as title");
                        }

                        String responseDir = s.effectiveDirectory();
                        if (responseDir == null || !finalCwd.equals(ProjectPaths.nativeForm(responseDir))) {
                            LOG.fine("session/new: using requested cwd {0} instead of server cwd {1}",
                                    finalCwd, responseDir);
                            s = s.toBuilder().cwd(finalCwd).build();
                        }

                        if (StringUtils.isBlank(s.updatedAt())) {
                            s = s.withUpdatedAt(Instant.now().toString());
                        }

                        // Log models and modes if present
                        if (s.models() != null) {
                            LOG.info("session/new: models available={0}, current={1}",
                                    s.models().availableModels() != null ? s.models().availableModels().size() : 0,
                                    s.models().currentModelId());
                        }
                        if (s.modes() != null) {
                            LOG.info("session/new: modes available={0}, current={1}",
                                    s.modes().availableModes() != null ? s.modes().availableModes().size() : 0,
                                    s.modes().currentModeId());
                        }
                        cacheManager.cacheSession(s);
                        loadedSessions.markLoaded(s.id());
                        metadata.update(s.id(), m -> new SessionMetadata(m.title(), m.usage(), m.hidden(), finalCwd));
                        if (tracksSessionsLocally()) {
                            cacheManager.addLocallyCreated(s, agentName());
                        }
                        return s;
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    /**
     * What happens before {@code session/load}. The restart setting wins when it is on: the
     * user asked for the server to follow the project, so the process is rebound (restarted).
     * With it off, the v1.27.0 path is "no bind", and a harness that can move a session's cwd
     * live gets that move instead — the session follows the directory it is being loaded in
     * without restarting the process or terminating the sessions it serves.
     */
    private CompletableFuture<Void> prepareSessionLoad(String sessionId, String cwd) {
        if (PluginSettings.isProjectSwitchRestartEnabled()) {
            return prepareServerBind(cwd);
        }
        if (cwd == null || !processManager.getCapabilities().supportsWorkingDirUpdate()) {
            return CompletableFuture.completedFuture(null);
        }
        if (isAlreadyInSessionDirectory(sessionId, cwd)) {
            // A reload in the session's own directory needs no move, and the move is not
            // free: the harness re-wires its extensions while answering it, so a stored
            // MCP config with a stale token costs a rejected-and-retried connect before
            // session/load is even sent.
            LOG.fine("prepareSessionLoad: {0} already lives in {1}, no working-dir update",
                    sessionId, cwd);
            return CompletableFuture.completedFuture(null);
        }
        return rpcClient.updateWorkingDirectory(sessionId, cwd).handle((res, ex) -> {
            if (ex != null) {
                LOG.warn("Failed to move session {0} to {1} before load: {2}", sessionId, cwd,
                        ExceptionUtils.getMessage(ex));
            }
            return null;
        });
    }

    /**
     * True when the cached session already sits in {@code cwd}. An unknown session stays
     * unknown: when the cache has no entry the move is issued rather than assumed redundant.
     */
    private boolean isAlreadyInSessionDirectory(String sessionId, String cwd) {
        String target = ProjectPaths.nativeForm(cwd);
        return cacheManager.getCachedSessions().stream()
                .filter(s -> sessionId.equals(s.id()))
                .map(Session::effectiveDirectory)
                .filter(Objects::nonNull)
                .map(ProjectPaths::nativeForm)
                .anyMatch(target::equals);
    }

    /**
     * Binds the server's spawn cwd before {@code session/new} or {@code session/load},
     * applied only when {@code projectSwitchRestart.enabled} is on. The flag is the user's
     * explicit choice and applies to every harness, including one that can move a session's
     * cwd live: that capability covers the explicit move (and the disabled-flag load path),
     * it does not silently override the setting. A rebind restarts the process and
     * terminates the sessions it serves, so it runs on a background thread; a null
     * directory starts an unbound server.
     */
    private CompletableFuture<Void> prepareServerBind(String cwd) {
        if (!PluginSettings.isProjectSwitchRestartEnabled()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() ->
                processManager.ensureStartedIn(cwd != null ? new File(cwd) : null), PROCESS_RP);
    }

    @Override
    public CompletableFuture<List<SessionConfigOption>> loadSessionFromServer(String sessionId, String cwd) {
        return loadSessionFromServer(sessionId, cwd, false, false).thenApply(outcome ->
                outcome == null ? null : outcome.options());
    }

    /**
     * @param forceLoad   when true, always use {@code session/load} so the harness
     *                    replays the full history; {@code session/resume} is never used.
     * @param forceResume when true, always use {@code session/resume} (used after the UI
     *                    restores a session's bubbles from the thread cache).
     */
    private CompletableFuture<LoadedSessionRegistry.LoadedOptions> loadSessionFromServer(
            String sessionId, String cwd, boolean forceLoad, boolean forceResume) {
        LOG.fine("loadSessionFromServer: called with {0}, cwd={1}, forceLoad={2}, forceResume={3}",
                sessionId, cwd, forceLoad, forceResume);
        final String targetCwd = ProjectPaths.nativeForm(cwd);
        final long start = System.nanoTime();
        final boolean v2 = processManager.isAcpV2();
        final boolean resume = v2 || forceResume || (!forceLoad && shouldResumeExisting(sessionId, targetCwd));
        final String operation = resume ? "session/resume" : "session/load";
        CompletableFuture<LoadedSessionRegistry.LoadedOptions> attempt = retryCoordinator.withMcpFallback(operation,
                () -> retryCoordinator.withStartupRetry(operation,
                        () -> retryCoordinator.withModelRestoreRetry(operation,
                                retry -> sendLoadSessionRequest(sessionId, targetCwd, start,
                                        forceLoad, false, retry == 0, forceResume),
                                0, start),
                        0), start, false);
        return attempt.handle((res, ex) -> {
                    if (ex != null && SessionErrors.isLostTurn(ex)) {
                        // Hermes' gateway refuses the editor-MCP mutation of an attach while the
                        // session holds a turn lost when the gateway restarted, so it answers
                        // -32603 with data.details=unknown_execution. Re-attaching without editor
                        // MCP servers keeps the session's existing servers and loads the history;
                        // the harness then streams its own `/discard <id>` recovery notice.
                        LOG.info("{0}: lost turn blocks the attach for {1}, retrying without editor MCP servers",
                                operation, sessionId);
                        return sendLoadSessionRequest(sessionId, targetCwd, start,
                                forceLoad, true, true, forceResume);
                    }
                    return ex == null ? CompletableFuture.completedFuture(res)
                            : CompletableFuture.<LoadedSessionRegistry.LoadedOptions>failedFuture(ex);
                })
                .thenCompose(f -> f)
                .handle((res, ex) -> {
                    if (ex == null) {
                        return res;
                    }
                    if (forceResume) {
                        LOG.fine("{0}: failure stack", operation, ex);
                        LOG.warn("{0}: error for cached session {1}: {2}", operation, sessionId, SessionErrors.rootMessage(ex));
                        throw (ex instanceof RuntimeException runtime) ? runtime : new CompletionException(ex);
                    }
                    if (!resume && !v2 && SessionErrors.isMethodNotFound(ex)) {
                        processManager.markSessionLoadUnsupported();
                        LOG.warn("Harness does not implement session/load; session reload/restore disabled "
                                + "for this server process");
                        return null;
                    }
                    // Agents may fail session/load while the session itself stays
                    // open; keep the existing behaviour of completing with no
                    // options rather than tearing the session down. The thread
                    // still reports why its history is missing.
                    // The reason is in the message, so the stack stays at FINE: a
                    // WARNING with a throwable also surfaces as an IDE notification.
                    LOG.fine("{0}: failure stack", operation, ex);
                    LOG.warn("{0}: error: {1}", operation, SessionErrors.rootMessage(ex));
                    events.sessionLoadFailed(sessionId, SessionErrors.rootMessage(ex));
                    return null;
                });
    }

    /**
     * True when the session is already the active session on this server process and
     * the agent advertises {@code session/resume}. Resuming reattaches the existing
     * transcript without replaying it, which is what the UI already shows; a load
     * would replay every message and clear/rebuild the thread.
     */
    private boolean shouldResumeExisting(String sessionId, String cwd) {
        if (cwd == null || sessionId == null || !processManager.isSessionResumeSupported()) {
            return false;
        }
        return loadedSessions.isMostRecent(sessionId);
    }

    // v2 marks the baseline session/resume capability at initialize, so
    // shouldResumeExisting applies to active sessions on both versions.

    private CompletableFuture<LoadedSessionRegistry.LoadedOptions> sendLoadSessionRequest(
            String sessionId, String cwd, long start, boolean forceLoad, boolean readOnlyRetry,
            boolean allowClose, boolean forceResume) {
        boolean v2 = processManager.isAcpV2();
        boolean resumeExisting = forceResume || (!forceLoad && shouldResumeExisting(sessionId, cwd));
        // The wire-level request future, so a cancel of the returned chain can
        // reach the RPC instead of abandoning it as an orphan load.
        AtomicReference<CompletableFuture<JsonNode>> rpc = new AtomicReference<>();
        CompletableFuture<LoadedSessionRegistry.LoadedOptions> future = processManager.whenReady()
                .thenCompose(v -> processManager.getToolExecutor().waitForReady())
                .orTimeout(2, TimeUnit.MINUTES)
                // Only close a session this server generation already loaded:
                // cancelling or closing an unknown session can cancel the load
                // that follows.
                .thenCompose(v -> {
                    if (!resumeExisting && !readOnlyRetry && allowClose && loadedSessions.isLoaded(sessionId)) {
                        loadedSessions.forget(sessionId);
                        return rpcClient.closeBeforeLoad(sessionId);
                    }
                    return CompletableFuture.completedFuture(null);
                })
                .thenCompose(v -> {
                    CompletableFuture<JsonNode> request;
                    if (v2) {
                        request = rpcClient.resumeSession(sessionId, cwd, !readOnlyRetry,
                                !resumeExisting || forceLoad);
                    } else {
                        request = resumeExisting
                                ? rpcClient.resumeSession(sessionId, cwd, !readOnlyRetry)
                                : rpcClient.loadSessionFromServer(sessionId, cwd, !readOnlyRetry);
                    }
                    rpc.set(request);
                    return request;
                })
                .thenApply(res -> {
                    long durationMs = (System.nanoTime() - start) / 1_000_000;
                    // Record only on success: this thenApply is skipped on error.
                    retryCoordinator.markHarnessWarm();
                    loadedSessions.markLoaded(sessionId);
                    LOG.info("{0} completed in {1}ms",
                            resumeExisting ? "session/resume" : "session/load", durationMs);
                    LOG.fine("loadSessionFromServer: got response {0}", res);
                    if (res != null && res.has("configOptions")) {
                        try {
                            return new LoadedSessionRegistry.LoadedOptions(MAPPER.convertValue(res.get("configOptions"),
                                    new TypeReference<List<SessionConfigOption>>() {}), true);
                        } catch (Exception e) {
                            LOG.warn("Failed to parse configOptions: {0}", ExceptionUtils.getMessage(e), e);
                        }
                    }
                    // Agents that report session state as structured fields rather than a
                    // configOptions array (Hermes) — mirror the session/new fallback.
                    if (res != null && (res.has("models") || res.has("modes"))) {
                        try {
                            ModelsInfo models = res.has("models")
                                    ? MAPPER.convertValue(res.get("models"), ModelsInfo.class) : null;
                            ModesInfo modes = res.has("modes")
                                    ? MAPPER.convertValue(res.get("modes"), ModesInfo.class) : null;
                            List<SessionConfigOption> resolved = ConfigOptionConverter.fromModelsAndModes(models, modes);
                            if (resolved != null) {
                                return new LoadedSessionRegistry.LoadedOptions(resolved, false);
                            }
                        } catch (Exception e) {
                            LOG.warn("Failed to parse models/modes from session/load: {0}",
                                    ExceptionUtils.getMessage(e), e);
                        }
                    }
                    return new LoadedSessionRegistry.LoadedOptions(null, false);
                });
        future.whenComplete((res, ex) -> {
            if (ex instanceof CancellationException) {
                CompletableFuture<JsonNode> request = rpc.get();
                if (request != null) {
                    request.cancel(true);
                }
            }
        });
        return future;
    }

    // ---------------------------------------------------------------
    // Background transcript capture (full-session export)
    // ---------------------------------------------------------------

    @Override
    public boolean isTranscriptCaptureActive() {
        return transcriptExports.isActive();
    }

    @Override
    public boolean isTranscriptCaptureActive(String sessionId) {
        return transcriptExports.isActive(sessionId);
    }

    @Override
    public CompletableFuture<List<ProcessedMessage>> captureTranscript(String sessionId) {
        return transcriptExports.capture(sessionId);
    }

    private void abortTranscriptForUserTurn() {
        transcriptExports.abort(new IllegalStateException("a user turn started"));
    }

    @Override
    public CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, String value) {
        return sessionOptions.setSessionConfigOption(sessionId, configId, value);
    }

    @Override
    public CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, boolean value) {
        return sessionOptions.setSessionConfigOption(sessionId, configId, value);
    }

    @Override
    public CompletableFuture<Void> setSessionMode(String sessionId, String modeId) {
        return sessionOptions.setSessionMode(sessionId, modeId);
    }

    @Override
    public CompletableFuture<Void> setSessionModel(String sessionId, String modelId) {
        return sessionOptions.setSessionModel(sessionId, modelId);
    }

    // --- High-level session operations ---

    @Override
    public void refreshSessions() {
        processManager.whenReady()
                .thenCompose(v -> {
                    // Agents that don't support session/list (e.g. Gemini) rely on
                    // locally-created sessions tracked in the cache. Skip the RPC.
                    if (tracksSessionsLocally()) {
                        metadata.loadLocallyCreatedSessions(cacheManager);
                        List<String> openDirs = SessionCatalog.openProjectDirectories();
                        List<Session> local = SessionCatalog.retainSessionsForDirectories(
                                cacheManager.getLocallyCreatedSessions(agentName()), openDirs);
                        // Do not preserve: loadLocallyCreatedSessions already put
                        // closed-project rows in the cache; merge would undo the filter.
                        cacheManager.setCachedSessions(local, agentName(), false);
                        return CompletableFuture.completedFuture(local);
                    }
                    List<String> openProjectDirs = SessionCatalog.openProjectDirectories();
                    LOG.info("refreshSessions: starting refresh for {0} unique projects", openProjectDirs.size());
                    if (openProjectDirs.isEmpty()) {
                        return CompletableFuture.completedFuture(new ArrayList<Session>());
                    }
                    return sessionCatalog.getSessionsForDirectories(openProjectDirs);
                })
                .thenAccept(sessions -> {
                    List<Session> filteredSessions = SessionCatalog.sortByUpdatedAtDesc(sessions);

                    LOG.info("refreshSessions: got {0} sessions", filteredSessions.size());
                    cacheManager.setCachedSessions(filteredSessions, agentName(), false);
                    events.sessionListUpdated(filteredSessions);
                })
                .exceptionally(ex -> {
                    LOG.warn("Failed to refresh sessions, keeping cache: {0}", ExceptionUtils.getRootCauseMessage(ex), ex);
                    return null;
                });
    }

    @Override
    public void refreshSessionList() {
        List<Session> cached = cacheManager.getCachedSessions();
        if (!cached.isEmpty()) {
            events.sessionListUpdated(cached);
        }
    }

    @Override
    public void createNewSession(String explicitCwd) {
        if (!stateMachine.transitionTo(SessionState.LOADING)) {
            LOG.warn("Cannot create session in state {0}", stateMachine.getState());
            return;
        }
        turnLifecycle.clearTurnState();

        if (explicitCwd == null) {
            stateMachine.transitionTo(SessionState.IDLE);
            return;
        }
        final String projectDir = ProjectPaths.nativeForm(explicitCwd);

        retryCoordinator.resetMcpRejection();
        events.sessionStarted(null);
        events.sessionProgress(10);

        events.sessionProgress(30);
        try {
            createSession(projectDir)
                    .thenAccept(session -> {
                        // Guard: if closeSession() ran during the async window, the
                        // state machine is no longer LOADING. Discard the orphaned
                        // session to avoid setting currentSessionId while IDLE.
                        if (stateMachine.getState() != SessionState.LOADING) {
                            LOG.fine("createNewSession: discarding session {0}, state is {1}",
                                    session.id(), stateMachine.getState());
                            return;
                        }
                        LOG.info("createNewSession: setting currentSessionId to {0}", session.id());
                        this.currentSessionId = session.id();
                        Logger.setSession(session.id(), session.title());
                        TempImageDir.setContext(agentName(), session.id());

                        events.sessionProgress(60);

                        // Run on the CompletableFuture thread for consistency with loadSession
                        // The state machine is thread-safe and listeners marshall their own
                        // UI work onto the EDT, so an explicit invokeLater hop here is unnecessary.
                        if (!stateMachine.transitionTo(SessionState.STREAMING)) {
                            LOG.fine("createNewSession: transitionTo(STREAMING) failed, state is {0}",
                                    stateMachine.getState());
                            return;
                        }
                        // Derive config options from models/modes when the server
                        // reports them as structured fields (Hermes) instead of a
                        // configOptions array (Claude). Without this, agents that
                        // use models/modes get empty model/agent dropdowns.
                        List<SessionConfigOption> resolvedOptions = session.configOptions();
                        if (resolvedOptions == null) {
                            resolvedOptions = ConfigOptionConverter.fromModelsAndModes(
                                    session.models(), session.modes());
                        }
                        sessionOptions.notifySessionLoaded(session.id(), resolvedOptions, true,
                                session.configOptions() != null);
                        // The MCP receipt goes out after the session is in the UI and before the
                        // preamble, so it is the first thing the thread shows for this session.
                        publishMcpStatus(session.id());
                        // Do NOT call refreshSessions() here — the server may not have
                        // added the new session to its list yet, causing onSessionListUpdated
                        // to fall back to loading an old session instead of the new one.
                        // Before preamble, the UI handler (if set) shows a config dialog
                        // so the user can pick agent/model/level.
                        preambleSender.sendForNewSession(session.id(), resolvedOptions);
                    })
                    .exceptionally(ex -> {
                        LOG.severe("Failed to create session", ex);
                        stateMachine.transitionTo(SessionState.IDLE);
                        events.sessionError(SessionErrors.rootMessage(ex));
                        return null;
                    });
        } catch (Exception ex) {
            LOG.severe("Failed to create session", ex);
            stateMachine.transitionTo(SessionState.IDLE);
            events.sessionError(SessionErrors.rootMessage(ex));
        }
    }

    @Override
    public boolean loadSession(String sessionId) {
        return loadSession(sessionId, false, false, null);
    }

    @Override
    public boolean loadSession(Session session) {
        return session != null
                && loadSession(session.id(), false, false, session.effectiveDirectory());
    }

    /** Replays a session's full history via session/load, even when resume is available. */
    @Override
    public boolean reloadSession(String sessionId) {
        return loadSession(sessionId, false, true, null);
    }

    @Override
    public boolean reloadSession(Session session) {
        return session != null
                && loadSession(session.id(), false, true, session.effectiveDirectory());
    }

    @Override
    public boolean canLoadSessions() {
        return !processManager.isSessionLoadUnsupported();
    }

    @Override
    public boolean canActivateCachedSession(String sessionId) {
        return canActivateCachedSession(sessionId, null);
    }

    @Override
    public boolean canActivateCachedSession(Session session) {
        return session != null && canActivateCachedSession(session.id(), session.effectiveDirectory());
    }

    private boolean canActivateCachedSession(String sessionId, String projectDir) {
        if (isBlank(sessionId) || processManager.isSessionLoadUnsupported()) {
            return false;
        }
        if (!stateMachine.canLoadSession()) {
            return false;
        }
        if (!loadedSessions.isLoaded(sessionId)) {
            return false;
        }
        String workingCwd = resolveWorkingCwd(sessionId, projectDir, false);
        if (workingCwd == null && (tracksSessionsLocally() || processManager.isSessionResumeSupported())) {
            return false;
        }
        if (requiresServerRestartForCwd(workingCwd)) {
            return false;
        }
        if (!processManager.isSessionResumeSupported()
                && workingCwd != null
                && !isAlreadyInSessionDirectory(sessionId, workingCwd)) {
            return false;
        }
        return true;
    }

    @Override
    public boolean recoverProvisionalSession(String sessionId) {
        return recoverProvisionalSession(sessionId, null);
    }

    @Override
    public boolean recoverProvisionalSession(Session session) {
        return session != null
                && recoverProvisionalSession(session.id(), session.effectiveDirectory());
    }

    private boolean recoverProvisionalSession(String sessionId, String projectDir) {
        if (isBlank(sessionId) || !loadedSessions.consumeProvisional(sessionId)) {
            return false;
        }
        loadedSessions.forget(sessionId);
        events.sessionEvicted(sessionId);
        if (sessionId.equals(this.currentSessionId)) {
            return loadSession(sessionId, false, false, projectDir);
        }
        return false;
    }

    @Override
    public boolean activateCachedSession(String sessionId) {
        return activateCachedSession(sessionId, null);
    }

    @Override
    public boolean activateCachedSession(Session session) {
        return session != null
                && activateCachedSession(session.id(), session.effectiveDirectory());
    }

    private boolean activateCachedSession(String sessionId, String projectDir) {
        if (!canActivateCachedSession(sessionId, projectDir)) {
            return false;
        }
        transcriptExports.abort(new IllegalStateException("the session was switched"));
        if (!stateMachine.transitionTo(SessionState.LOADING)) {
            LOG.warn("Cannot activate cached session in state {0}", stateMachine.getState());
            return false;
        }
        turnLifecycle.clearTurnState();
        String workingCwd = resolveWorkingCwd(sessionId, projectDir, true);
        this.currentSessionId = sessionId;
        TempImageDir.setContext(agentName(), sessionId);
        rememberSessionDirectory(sessionId, workingCwd);

        boolean resumeSupported = workingCwd != null && processManager.isSessionResumeSupported();
        if (!resumeSupported) {
            loadedSessions.markLoaded(sessionId);
            loadedSessions.markProvisional(sessionId);
            LoadedSessionRegistry.LoadedOptions cached = loadedSessions.cachedOptions(sessionId);
            stateMachine.transitionTo(SessionState.STREAMING);
            sessionOptions.notifySessionLoaded(sessionId,
                    cached == null ? null : cached.options(), false,
                    cached != null && cached.configOptionsOnWire());
            if (manualReconnectPending) {
                manualReconnectPending = false;
                sendAssistantPrompt(sessionId, getMessage(SessionManager.class,
                        "MSG_ReconnectPrompt"), "reconnect prompt");
            }
            return true;
        }

        // The UI has already refreshed bubbles from its thread cache; reattach on the
        // server via session/resume without firing sessionStarted (which clears the UI)
        // or issuing a full session/load replay.
        explicitSessionOps.incrementAndGet();
        try {
            final String cwd = workingCwd;
            prepareSessionLoad(sessionId, cwd)
                    .thenCompose(v -> loadSessionFromServer(sessionId, cwd, false, true))
                    .thenAccept(outcome -> {
                        if (sessionId.equals(this.currentSessionId)) {
                            LoadedSessionRegistry.LoadedOptions effective =
                                    (outcome != null && outcome.options() != null)
                                    ? outcome : loadedSessions.cachedOptions(sessionId);
                            stateMachine.transitionTo(SessionState.STREAMING);
                            sessionOptions.notifySessionLoaded(sessionId,
                                    effective == null ? null : effective.options(), false,
                                    effective != null && effective.configOptionsOnWire());
                            if (manualReconnectPending) {
                                manualReconnectPending = false;
                                sendAssistantPrompt(sessionId, getMessage(SessionManager.class,
                                        "MSG_ReconnectPrompt"), "reconnect prompt");
                            }
                        }
                    })
                    .exceptionally(ex -> {
                        LOG.warn("Cached session/resume failed for {0} ({1}); falling back to full session/load",
                                sessionId, SessionErrors.rootMessage(ex));
                        loadedSessions.forget(sessionId);
                        events.sessionEvicted(sessionId);
                        if (sessionId.equals(this.currentSessionId)) {
                            this.currentSessionId = null;
                            TempImageDir.setSession(null);
                            stateMachine.transitionTo(SessionState.IDLE);
                            if (!loadSession(sessionId, false, false, projectDir)) {
                                events.sessionError(getMessage(SessionManager.class,
                                        "ERR_LoadSessionFailed", SessionErrors.rootMessage(ex)));
                                refreshSessions();
                            }
                        }
                        return null;
                    })
                    .whenComplete((v, ex) -> explicitSessionOps.decrementAndGet());
        } catch (Exception ex) {
            explicitSessionOps.decrementAndGet();
            LOG.warn("Failed to initiate cached session/resume for {0}: {1}",
                    sessionId, SessionErrors.rootMessage(ex));
            loadedSessions.forget(sessionId);
            events.sessionEvicted(sessionId);
            this.currentSessionId = null;
            TempImageDir.setSession(null);
            stateMachine.transitionTo(SessionState.IDLE);
            return false;
        }
        return true;
    }

    private String resolveWorkingCwd(String sessionId, String explicitProjectDir, boolean updateLogger) {
        Session cached = cacheManager.getCachedSession(sessionId);
        if (cached != null && updateLogger) {
            Logger.setSession(cached.id(), cached.title());
        }
        String workingCwd = !isBlank(explicitProjectDir)
                ? explicitProjectDir
                : cached != null ? cached.effectiveDirectory() : null;
        if (isBlank(workingCwd)) {
            List<String> openDirs = SessionCatalog.openProjectDirectories();
            if (openDirs.size() == 1) {
                workingCwd = openDirs.get(0);
            }
        }
        return isBlank(workingCwd) ? null : workingCwd;
    }

    /** Ensures the cached session exists and carries the resolved workspace directory. */
    private void rememberSessionDirectory(String sessionId, String directory) {
        if (isBlank(sessionId) || isBlank(directory)) {
            return;
        }
        Session cached = cacheManager.getCachedSession(sessionId);
        if (cached != null && directory.equals(cached.effectiveDirectory())) {
            return;
        }
        Session updated = cached == null
                ? Session.builder().id(sessionId).title(sessionId).cwd(directory).build()
                : cached.toBuilder().cwd(directory).build();
        cacheManager.cacheSession(updated);
        if (cached != null) {
            List<Session> updatedList = new ArrayList<>(cacheManager.getCachedSessions());
            boolean changed = false;
            for (int i = 0; i < updatedList.size(); i++) {
                if (sessionId.equals(updatedList.get(i).id())) {
                    updatedList.set(i, updated);
                    changed = true;
                    break;
                }
            }
            if (changed) {
                cacheManager.setCachedSessions(updatedList, agentName(), tracksSessionsLocally());
            }
        }
    }

    private boolean requiresServerRestartForCwd(String targetCwd) {
        if (!PluginSettings.isProjectSwitchRestartEnabled()) {
            return false;
        }
        String currentDir = getCurrentSessionDirectory();
        if (targetCwd == null || currentDir == null) {
            return true;
        }
        return !ProjectPaths.nativeForm(targetCwd).equals(ProjectPaths.nativeForm(currentDir));
    }

    @Override
    public boolean loadSession(String sessionId, boolean isStartup) {
        return loadSession(sessionId, isStartup, false);
    }

    private boolean loadSession(String sessionId, boolean isStartup, boolean forceLoad) {
        return loadSession(sessionId, isStartup, forceLoad, null);
    }

    private boolean loadSession(String sessionId, boolean isStartup, boolean forceLoad, String projectDir) {
        // A display load replays the same session/update stream the capture
        // collector is swallowing; hand the replay back to the display by
        // failing the capture first.
        transcriptExports.abort(new IllegalStateException("the session was reloaded"));
        if (processManager.isSessionLoadUnsupported()) {
            // Discovered on a previous call; do not clear the current session or
            // re-issue a request the process already answered with -32601. Announce
            // it once per server process: a failed auto-select can walk several
            // sessions, and a dialog per attempt buries the real message.
            notifyLoadUnsupportedOnce();
            return false;
        }
        MessageTypeRegistry.invalidateSession(sessionId);
        if (!stateMachine.transitionTo(SessionState.LOADING)) {
            LOG.warn("Cannot load session in state {0}", stateMachine.getState());
            return false;
        }
        // The load takes ownership of the session: a turn still marked in flight
        // for its previous view must not block later transcript exports.
        turnLifecycle.clearTurnState();
        // Prefer the cached cwd; fall back to the last known project dir, then
        // to the single open project. Gemini's session/load REQUIRES a cwd
        // string — omitting it makes the server reject the request with
        // invalid_type (JSON-RPC "Internal error"). Harnesses that implement
        // session/list accept load without cwd (SessionRpcClient omits a null).
        String workingCwd = resolveWorkingCwd(sessionId, projectDir, true);

        // Resuming a session this process already has live reattaches it without
        // replaying history, so the thread must NOT be cleared first. Any other
        // target is a switch and needs the load replay.
        boolean resumeExisting = !forceLoad && shouldResumeExisting(sessionId, workingCwd);
        if (!resumeExisting) {
            // Post clearMessages() to EDT first, then set currentSessionId,
            // so SSE messages for the new session always arrive after the
            // old session's bubbles have been cleared.
            events.sessionStarted(sessionId);
        }
        this.currentSessionId = sessionId;
        TempImageDir.setContext(agentName(), sessionId);
        events.sessionProgress(10);

        if (workingCwd == null && tracksSessionsLocally()) {
            this.currentSessionId = null;
            TempImageDir.setSession(null);
            stateMachine.transitionTo(SessionState.IDLE);
            events.sessionError(getMessage(SessionManager.class,
                    "ERR_LoadSessionNoCwd", sessionId));
            return false;
        }

        rememberSessionDirectory(sessionId, workingCwd);
        events.sessionProgress(30);
        explicitSessionOps.incrementAndGet();
        try {
            final String cwd = workingCwd;
            CompletableFuture<Void> prepared = prepareSessionLoad(sessionId, cwd);
            prepared
                    .thenCompose(v -> loadSessionFromServer(sessionId, cwd, forceLoad, false))
                    .thenAccept(outcome -> {
                        if (processManager.isSessionLoadUnsupported()) {
                            // loadSessionFromServer mapped -32601 to a null result;
                            // never present that as a successful load.
                            throw new CompletionException(new IllegalStateException("session/load unsupported"));
                        }
                        if (sessionId.equals(this.currentSessionId)) {
                            events.sessionProgress(60);
                            stateMachine.transitionTo(SessionState.STREAMING);
                            sessionOptions.notifySessionLoaded(sessionId,
                                    outcome == null ? null : outcome.options(), isStartup,
                                    outcome != null && outcome.configOptionsOnWire());

                            if (manualReconnectPending) {
                                manualReconnectPending = false;
                                sendAssistantPrompt(sessionId, getMessage(SessionManager.class,
                                        "MSG_ReconnectPrompt"), "reconnect prompt");
                            }
                        }
                    })
                    .exceptionally(ex -> {
                        boolean unsupported = processManager.isSessionLoadUnsupported();
                        if (unsupported) {
                            LOG.warn("Session load rejected by harness: session/load is not implemented");
                        } else {
                            LOG.severe("Failed to load session async: {0}", ExceptionUtils.getMessage(ex), ex);
                        }
                        if (sessionId.equals(this.currentSessionId)) {
                            // The session never became active — clear the pointer
                            // so SSE routing and the UI don't treat it as current.
                            this.currentSessionId = null;
                            TempImageDir.setSession(null);
                            stateMachine.transitionTo(SessionState.IDLE);
                            if (unsupported) {
                                notifyLoadUnsupportedOnce();
                            } else {
                                events.sessionError(getMessage(SessionManager.class, "ERR_LoadSessionFailed",
                                        SessionErrors.rootMessage(ex)));
                            }
                            // Re-sync session list from server so the dropdown reflects
                            // the actual server state and loads the most recent session.
                            refreshSessions();
                        }
                        return null;
                    })
                    .whenComplete((v, ex) -> explicitSessionOps.decrementAndGet());
        } catch (Exception ex) {
            explicitSessionOps.decrementAndGet();
            LOG.severe("Failed to load session", ex);
            this.currentSessionId = null;
            TempImageDir.setSession(null);
            stateMachine.transitionTo(SessionState.IDLE);
            events.sessionError(getMessage(SessionManager.class, "ERR_LoadSessionFailed",
                    SessionErrors.rootMessage(ex)));
            refreshSessions();
        }
        return true;
    }

    @Override
    public void renameSession(String sessionId, String newTitle) {
        if (isBlank(newTitle)) {
            return;
        }
        setCustomTitle(sessionId, newTitle.trim());
        renameOnServer(sessionId, newTitle.trim());
        // Update the cached session title so in-memory state is consistent
        Session s = cacheManager.getCachedSession(sessionId);
        if (s != null) {
            Session updated = s.toBuilder().title(newTitle).build();
            cacheManager.cacheSession(updated);
            // Refresh the cached list to include the updated session
            List<Session> cached = cacheManager.getCachedSessions();
            List<Session> updatedList = new ArrayList<>(cached);
            for (int i = 0; i < updatedList.size(); i++) {
                if (sessionId.equals(updatedList.get(i).id())) {
                    updatedList.set(i, updated);
                    break;
                }
            }
            cacheManager.setCachedSessions(updatedList, agentName(), tracksSessionsLocally());
        }
        events.sessionRenamed(sessionId);
    }

    /**
     * ACP has no rename, so a harness that can retitle keeps the old name until the IDE
     * restarts and the {@code /title} prompt's refresh is the only other path. Send the
     * harness its name when it implements goose's extension; the local title is already
     * applied, so a failure only leaves the two out of step until the next list.
     */
    private void renameOnServer(String sessionId, String title) {
        if (!processManager.getCapabilities().supportsSessionRename()) {
            return;
        }
        rpcClient.renameSession(sessionId, title).whenComplete((res, ex) -> {
            if (ex != null) {
                LOG.warn("Failed to rename session {0} on the server: {1}",
                        sessionId, ExceptionUtils.getMessage(ex));
            }
        });
    }

    @Override
    public boolean canDeleteSession() {
        return processManager.isSessionDeleteSupported();
    }

    @Override
    public boolean canForkSession() {
        return processManager.isSessionForkSupported();
    }

    @Override
    public CompletableFuture<String> forkSession(String sessionId) {
        if (isBlank(sessionId)) {
            return CompletableFuture.completedFuture(null);
        }
        if (!processManager.isSessionForkSupported()) {
            LOG.info("Harness does not advertise session/fork; not forking {0}", sessionId);
            return CompletableFuture.completedFuture(null);
        }
        String cwd = cachedSessionCwd(sessionId);
        return rpcClient.forkSession(sessionId, cwd).handle((res, ex) -> {
            if (ex != null) {
                LOG.warn("Failed to fork session {0}: {1}",
                        sessionId, ExceptionUtils.getMessage(ex));
                return null;
            }
            String forkedId = res != null && res.hasNonNull("sessionId")
                    ? res.get("sessionId").asText() : null;
            if (forkedId == null) {
                LOG.warn("session/fork for {0} returned no sessionId", sessionId);
                return null;
            }
            registerForkedSession(sessionId, forkedId, res, cwd);
            // The dropdown must know the new row before it is selected.
            refreshSessions();
            return forkedId;
        });
    }

    /**
     * Puts a fork into the local session list. A harness without {@code session/list}
     * cannot report the fork later, so the next list refresh would drop it and switch
     * the user away; the metadata row also gives the load path its cwd.
     */
    private void registerForkedSession(String parentId, String forkedId, JsonNode response, String cwd) {
        if (!tracksSessionsLocally()) {
            return;
        }
        Session parent = cacheManager.getCachedSession(parentId);
        String parentTitle = parent != null && !isBlank(parent.title()) ? parent.title() : parentId;
        String title = getMessage(SessionManager.class, "LBL_ForkTitle", parentTitle);
        String directory = cwd != null ? cwd : parent != null ? parent.effectiveDirectory() : null;
        Session reported = null;
        try {
            reported = MAPPER.treeToValue(response, Session.class);
        } catch (Exception e) {
            LOG.fine("Fork response is not a session: {0}", ExceptionUtils.getMessage(e));
        }
        Session forked = Session.builder()
                .id(forkedId)
                .title(title)
                .cwd(directory)
                .parentID(parentId)
                .updatedAt(reported != null ? reported.updatedAt() : null)
                .mcpServers(reported != null ? reported.mcpServers() : null)
                .configOptions(reported != null ? reported.configOptions() : null)
                .models(reported != null ? reported.models() : null)
                .modes(reported != null ? reported.modes() : null)
                .build();
        cacheManager.addLocallyCreated(forked, agentName());
        metadata.update(forkedId, m -> new SessionMetadata(title, m.usage(), m.hidden(), directory));
    }

    /** Cached working directory for a session, or null when the cache has no entry. */
    private String cachedSessionCwd(String sessionId) {
        Session cached = cacheManager.getCachedSession(sessionId);
        return cached != null ? cached.cwd() : null;
    }

    @Override
    public boolean canReportContext() {
        return processManager.getCapabilities().supportsContextReport();
    }

    @Override
    public CompletableFuture<ContextReport> reportContext(String sessionId) {
        if (isBlank(sessionId) || !canReportContext()) {
            return CompletableFuture.completedFuture(null);
        }
        return rpcClient.reportContext(sessionId)
                .thenApply(SessionManager::toContextReport)
                .exceptionally(ex -> {
                    LOG.warn("Failed to read the context report: {0}",
                            ExceptionUtils.getMessage(ex));
                    return null;
                });
    }

    /** Maps goose's {@code context/report} response; unknown fields are ignored. */
    static ContextReport toContextReport(JsonNode res) {
        if (res == null || !res.isObject()) {
            return null;
        }
        JsonNode model = res.path("model");
        List<ContextReport.Segment> segments = new ArrayList<>();
        for (JsonNode segment : res.path("segments")) {
            segments.add(new ContextReport.Segment(
                    segment.path("category").asText(""),
                    segment.path("label").asText(""),
                    segment.hasNonNull("source") ? segment.get("source").asText() : null,
                    segment.path("tokenCount").asLong(0)));
        }
        return new ContextReport(
                model.hasNonNull("provider") ? model.get("provider").asText() : null,
                model.path("modelName").asText(""),
                model.path("contextLimit").asLong(0),
                res.path("totalTokens").asLong(0),
                segments,
                res.path("providerManagesContext").asBoolean(false),
                res.path("autoCompactionPending").asBoolean(false));
    }

    @Override
    public boolean canChangeWorkingDirectory() {
        return processManager.getCapabilities().supportsWorkingDirUpdate();
    }

    @Override
    public CompletableFuture<Boolean> changeWorkingDirectory(String sessionId, String directory) {
        if (isBlank(sessionId) || isBlank(directory) || !canChangeWorkingDirectory()) {
            return CompletableFuture.completedFuture(false);
        }
        return rpcClient.updateWorkingDirectory(sessionId, directory).handle((res, ex) -> {
            if (ex != null) {
                LOG.warn("Failed to change working directory of {0} to {1}: {2}",
                        sessionId, directory, ExceptionUtils.getMessage(ex));
                return false;
            }
            Session cached = cacheManager.getCachedSession(sessionId);
            if (cached != null) {
                Session moved = cached.toBuilder().cwd(directory).build();
                cacheManager.cacheSession(moved);
                List<Session> updatedList = new ArrayList<>(cacheManager.getCachedSessions());
                for (int i = 0; i < updatedList.size(); i++) {
                    if (sessionId.equals(updatedList.get(i).id())) {
                        updatedList.set(i, moved);
                        break;
                    }
                }
                cacheManager.setCachedSessions(updatedList, agentName(), tracksSessionsLocally());
            }
            metadata.update(sessionId, m -> new SessionMetadata(m.title(), m.usage(), m.hidden(), directory));
            return true;
        });
    }

    @Override
    public CompletableFuture<Boolean> deleteSession(String sessionId) {
        if (isBlank(sessionId)) {
            return CompletableFuture.completedFuture(false);
        }
        if (!processManager.isSessionDeleteSupported()) {
            LOG.info("Harness does not advertise session/delete; not deleting {0}", sessionId);
            return CompletableFuture.completedFuture(false);
        }
        return rpcClient.deleteSession(sessionId).handle((res, ex) -> {
            if (ex != null) {
                LOG.warn("Failed to delete session {0}: {1}",
                        sessionId, ExceptionUtils.getMessage(ex));
                return false;
            }
            dropSessionLocally(sessionId);
            return true;
        });
    }

    /**
     * Removes a session the server no longer has: close it when it is the active one, and
     * rebuild the dropdown from the cache minus the row. A stale row would otherwise stay
     * until the next {@code session/list}.
     */
    private void dropSessionLocally(String sessionId) {
        loadedSessions.forget(sessionId);
        metadata.clearLastViewedSessionIdIfMatches(sessionId);
        boolean wasCurrent = sessionId.equals(currentSessionId);
        if (wasCurrent) {
            closeSession();
        } else {
            events.sessionEvicted(sessionId);
        }
        MessageTypeRegistry.invalidateSession(sessionId);
        List<Session> remaining = cacheManager.getCachedSessions().stream()
                .filter(s -> !sessionId.equals(s.id()))
                .toList();
        cacheManager.setCachedSessions(remaining, agentName(), tracksSessionsLocally());
        events.sessionListUpdated(remaining);
    }

    @SuppressWarnings("unused") // parameter required by the Consumer<String> listener
    private void handleProjectOpened(String openedDir) {
        projectRefreshTask.schedule();
    }

    private void handleProjectClosed(String closedDir) {
        // If the active session belongs to the closed project, close it first
        // so the UI and state machine are reset.
        if (closedDir.equals(getCurrentSessionDirectory())) {
            closeSession();
        }
        // Refresh the session list — it only shows sessions for open projects,
        // so sessions for the closed project will disappear from the dropdown.
        projectRefreshTask.schedule();
        ProjectQuery projectQuery = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] remaining = projectQuery == null ? new Project[0] : projectQuery.getAllOpenProjects();
        if (remaining == null || remaining.length == 0) {
            events.allProjectsClosed();
        }
    }

    private CompletableFuture<JsonNode> sendAssistantPrompt(String sessionId, String text, String label) {
        boolean internalTurnStarted = turnLifecycle.startInternalTurn(sessionId);
        events.internalMessageSent(sessionId);

        Map<String, Object> annotations = Map.of("audience", List.of("assistant"));
        CompletableFuture<JsonNode> request;
        if (processManager.isAcpV2()) {
            request = processManager.sendMessage(sessionId, text,
                    Map.of("annotations", annotations));
        } else {
            Map<String, Object> textBlock = new HashMap<>();
            textBlock.put("type", "text");
            textBlock.put("text", text);
            textBlock.put("annotations", annotations);
            Map<String, Object> params = new HashMap<>();
            params.put("sessionId", sessionId);
            params.put("prompt", List.of(textBlock));
            request = processManager.sendRequest("session/prompt", params);
        }
        return request
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to send {0}: {1}", label, ExceptionUtils.getRootCauseMessage(ex));
                        events.sessionError(getMessage(SessionManager.class, "ERR_SendFailed",
                                label, ExceptionUtils.getRootCauseMessage(ex)));
                    }
                    if (internalTurnStarted) {
                        turnLifecycle.endInternalTurn(sessionId);
                    }
                    events.internalMessageDone(sessionId);
                });
    }

    @Override
    public void closeSession() {
        String sessionId = this.currentSessionId;
        turnLifecycle.clearTurnState();

        // The id is nulled UNCONDITIONALLY: a close must always drop it.
        // getCurrentSessionDirectory() then reports null (e.g. to auto-backup
        // or context capture).
        this.currentSessionId = null;
        TempImageDir.setContext(agentName(), null);

        if (stateMachine.transitionTo(SessionState.IDLE)) {
            events.sessionLoading(false);
        }

        if (sessionId != null) {
            MessageTypeRegistry.invalidateSession(sessionId);
            events.sessionEvicted(sessionId);
        }
    }

    /** Resets prompt, session state, and session caches before a manual server restart. */
    public void resetForServerRestart() {
        transcriptExports.abort(new IllegalStateException("the server was restarted"));
        loadedSessions.clear();
        turnLifecycle.clearTurnState();
        if (stateMachine.getState() != SessionState.IDLE
                && stateMachine.transitionTo(SessionState.IDLE)) {
            LOG.info("resetForServerRestart: transitioning to IDLE");
            events.sessionLoading(false);
        }
        events.serverRestarted();
    }

    /** Release resources and unregister from ProcessManager SSE stream. */
    public void dispose() {
        processManager.removeSseListener(sseListener);
    }

    /** Validates the request and dispatches the cancel off the EDT; package-private for tests. */
    void dispatchStop(TurnLifecycleController.StopRequest stop) {
        turnLifecycle.dispatchStop(stop);
    }

    /** Package-private for the stale-request test. */
    TurnLifecycleController.StopRequest markTurnStopping() {
        return turnLifecycle.markTurnStopping();
    }

    /** Package-private for the stop-timeout test. */
    void expireStop(TurnLifecycleController.StopRequest stop) {
        turnLifecycle.expireStop(stop);
    }

    /** Test seam: whether a turn is currently in flight. */
    boolean isTurnInFlight() {
        return turnLifecycle.isTurnInFlight();
    }

    @Override
    public void stopCurrentMessage() {
        turnLifecycle.stopCurrentMessage();
    }

    @Override
    public void onTurnStarted() {
        turnLifecycle.onTurnStarted();
    }

    @Override
    public void onTurnStarted(String sessionId) {
        turnLifecycle.onTurnStarted(sessionId);
    }

    @Override
    public void onTurnEnded() {
        turnLifecycle.onTurnEnded();
    }

    @Override
    public void onTurnEnded(String sessionId) {
        turnLifecycle.onTurnEnded(sessionId);
    }

    /**
     * Publishes the MCP receipt for a just-created session: the accepted request's servers plus
     * the facts that explain an empty list. Runs off the EDT; listeners marshal their own UI work.
     */
    private void publishMcpStatus(String sessionId) {
        try {
            ToolExecutor tools = processManager.getToolExecutor();
            if (tools == null) {
                LOG.warn("MCP status receipt skipped for {0}: no tool executor", sessionId);
                return;
            }
            Harness caps = processManager.getCapabilities();
            List<Map<String, Object>> accepted = SessionRpcClient.filterMcpServersByTransport(
                    tools.getServerConfig(), processManager.supportsMcpHttp(),
                    processManager.supportsMcpSse());
            events.mcpServersStatus(McpSessionStatusBuilder.build(
                    sessionId,
                    accepted,
                    tools.embeddedServerStatus(),
                    ExtraMcpServers.parseStored(PluginSettings.getExtraMcpServers()),
                    caps != null && caps.sendsMcpServerConfig(),
                    retryCoordinator.wasMcpRejected(),
                    tools.isDisabled(),
                    PluginSettings.isMcpServerEnabled()));
        } catch (Exception e) {
            LOG.warn("MCP status receipt failed for {0}: {1}", sessionId, ExceptionUtils.getMessage(e));
        }
    }

    /** Test hook: shrinks the model-restore retry budget so tests need not stall. */
    void setModelRestoreRetryBudgetForTest(long budgetMs) {
        retryCoordinator.setModelRestoreRetryBudgetForTest(budgetMs);
    }

    /**
     * Shows the unsupported-load message once per server process: a failed
     * auto-select can try several sessions, and a dialog per attempt buries the
     * one message the user needs.
     */
    private void notifyLoadUnsupportedOnce() {
        long generation = processManager.serverGeneration();
        if (loadUnsupportedNoticeGeneration == generation) {
            return;
        }
        loadUnsupportedNoticeGeneration = generation;
        events.sessionError(getMessage(SessionManager.class, "ERR_LoadSessionUnsupported"));
    }
}
