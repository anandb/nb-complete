package github.anandb.netbeans.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;
import github.anandb.netbeans.model.ConfigOptionConverter;
import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.contract.SessionStore;
import github.anandb.netbeans.model.ModelsInfo;

import github.anandb.netbeans.model.ModesInfo;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.contract.RpcFailure;
import org.apache.commons.lang3.StringUtils;
import org.netbeans.api.project.Project;

import javax.swing.SwingUtilities;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import org.openide.util.NbBundle;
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
import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.contract.UpdateDispatcher;
import github.anandb.netbeans.manager.strategy.StrategyRegistry;
import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.ContextReport;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.TurnState;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.ModelIdNormalizer;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.support.SessionTimestamps;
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
 * {@code StrategyRegistry.handle()} for type-based routing. See
 * {@code strategy/StrategyRegistry.java} for the dispatch chain.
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

    /**
     * Model id per session, learned from the {@code model} config option. Harnesses
     * that report the model as a config option (goose-style, e.g. omp) send neither
     * a {@code models} object nor {@code session/set_model}, so the session record
     * alone cannot answer {@link #getSessionModelId}.
     */
    private final Map<String, String> modelBySession = new ConcurrentHashMap<>();
    /** Sessions whose bootstrap model was already requested (one request per session). */
    private final Set<String> bootstrapModelRequested = ConcurrentHashMap.newKeySet();

    private final SessionMetadataStore metadata = new SessionMetadataStore(SessionManager::agentName);

    private static final Logger LOG = Logger.from(SessionManager.class);

    /** Stop-recovery timer; a named processor keeps it off the shared default pool. */
    private static final RequestProcessor STOP_RECOVERY_RP =
            new RequestProcessor("ACP-StopRecovery", 1);
    private static final RequestProcessor STOP_REQUEST_RP =
            new RequestProcessor("ACP-StopRequest", 1);
    private static final RequestProcessor SESSION_REFRESH_RP =
            new RequestProcessor("ACP-SessionRefresh", 1);
    /** Delayed session timers and retries; keeps them off the shared default pool. */
    private static final RequestProcessor TIMER_RP = new RequestProcessor("ACP-Timers", 2);
    /** Replay conversion for a transcript export; a large drain must not delay timers. */
    private static final RequestProcessor TRANSCRIPT_RP = new RequestProcessor("ACP-TranscriptExport", 1);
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

    /**
     * True between a fresh server process finishing its {@code initialize}
     * handshake and the first session it actually opens. Only while this holds
     * do {@code session/list} and {@code session/load} retry a failed call: a
     * harness that has just been started (or switched to) answers them with a
     * generic internal error until its own CLI/SDK, plugin and skill activation
     * has finished (opencode#57204, claude-agent-acp bootstrap). Once the
     * harness has opened a session it is warm, so later failures are real and
     * must surface at once instead of being retried.
     */
    private volatile boolean harnessStartupPending;

    /** Wall-clock end of the startup window opened by the ready handler. */
    private volatile long harnessStartupDeadlineNanos;

    /** How long after a fresh handshake a session call may still be retried. */
    private static final long HARNESS_STARTUP_WINDOW_MS = 60_000;

    /** The dropdown shows the first page only; goose pages at 50, so cap the list at 20 rows. */
    private static final int SESSION_LIST_LIMIT = 20;

    /**
     * Delays before each startup retry. Startup activation can take tens of
     * seconds on a large skill/plugin set, so the attempts are spread out rather
     * than fired rapidly; nothing here runs on the EDT.
     */
    private volatile long[] startupRetryDelaysMs = {2_000, 4_000, 8_000};

    /**
     * Model-restore retries for OMP. Its model catalogue can arrive a few seconds after
     * {@code initialize}; a session whose saved model is not there yet can be restored
     * once the catalogue settles. The three waits cover ~10 s, then the real failure is
     * reported. No other harness retries this answer — theirs is permanent.
     */
    private volatile long[] modelRestoreRetryDelaysMs = {2_000, 3_000, 5_000};

    /**
     * Wall-clock cap for one model-restore retry chain. The per-attempt {@code orTimeout}
     * bounds a single RPC; this bounds their sum, so a hanging server cannot turn the
     * ~10 s window into attempts × 2 min. Only binds when attempts themselves stall.
     */
    private volatile long modelRestoreRetryBudgetMs = 60_000;

    /** OMP harness id, resolved once: the retry chain must not pay a catalog lookup per attempt. */
    private static final String OMP_HARNESS_ID = "omp";

    private final SessionStateMachine stateMachine = new SessionStateMachine();
    private final TurnStateMachine turnStateMachine = new TurnStateMachine();
    private volatile String turnSessionId;
    /** Turn identity for deferred Stop work; guarded by {@link #turnAdmissionLock}. */
    private long turnEpoch;
    private volatile String currentSessionId;
    /** Server generation whose unsupported-load notice was already shown. */
    private volatile long loadUnsupportedNoticeGeneration = -1;
    private volatile String lastProjectDir;
    private final SessionCacheManager cacheManager = new SessionCacheManager();
    private final Consumer<SessionUpdate> sseListener = this::handleSseUpdate;
    private final ProcessManager processManager;
    private final SessionRpcClient rpcClient;
    private final SlidingTask projectRefreshTask = new SlidingTask(
            SESSION_REFRESH_RP, PROJECT_REFRESH_DELAY_MS, this::refreshSessions);
    private final PreambleSender preambleSender;
    /** True if a manual reconnect was initiated by the user. */
    private volatile boolean manualReconnectPending;
    /**
     * True when the {@code session/new} or load currently in flight was rejected for its MCP
     * config and retried without servers. Resets per request: the {@code ToolExecutor} latch
     * persists for the process, this does not.
     */
    private volatile boolean lastSessionRejectedMcp;
    /**
     * Sessions opened by the server process of {@link #loadedSessionGeneration}.
     * {@link #loadedSessionId} tracks the most recently active session (for
     * same-session {@code session/resume} on {@link #loadSession});
     * {@link #loadedSessionIds} tracks every session opened on this generation (for
     * {@code session/close} before reload and cached-panel session switches).
     */
    private final Object loadedSessionsLock = new Object();
    private volatile String loadedSessionId;
    private final Set<String> loadedSessionIds = ConcurrentHashMap.newKeySet();
    private volatile long loadedSessionGeneration = -1;
    /** Last resolved config options per session for the current server generation. */
    private final Map<String, LoadedOptions> lastOptionsBySession = new ConcurrentHashMap<>();
    /** Sessions activated from the UI cache without a {@code session/resume} round-trip. */
    private final Set<String> provisionalCachedSessionIds = ConcurrentHashMap.newKeySet();

    /**
     * Active background transcript capture, or null. While set, replayed
     * {@code session/update} notifications for its session are collected for
     * export and never routed to the display pipeline.
     */
    private final AtomicReference<TranscriptCapture> transcriptCapture = new AtomicReference<>();
    private volatile long transcriptCaptureMaxDrainMs = TranscriptCapture.DRAIN_MAX_MS;
    private volatile long transcriptCaptureTimeoutMs = TimeUnit.MINUTES.toMillis(2);
    private volatile boolean turnInFlight;
    private final Object turnAdmissionLock = new Object();

    /** Returns the harness id configured for the current agent, or null. */
    @Override
    public String getHarnessId() {
        return agentName();
    }

    /** Returns the model id currently in force for the session, or null. */
    @Override
    public String getSessionModelId(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        // Prefer the explicitly recorded model: it is updated on every model
        // switch, whereas models()/configOptions() carry the snapshot taken at
        // session/new or session/load and go stale after set_model.
        String modelId = modelBySession.get(sessionId);
        Session session = getSession(sessionId);
        if (isBlank(modelId) && session != null && session.models() != null) {
            modelId = session.models().currentModelId();
        }
        // Harnesses that expose the model as a "model" config option (goose-style,
        // e.g. omp) never populate models() nor call session/set_model.
        if (isBlank(modelId) && session != null) {
            modelId = modelIdFromOptions(session.configOptions());
        }
        // Deliberately no process-global fallback: a model belongs to a session,
        // and answering for one session from another's last choice would stamp a
        // captured usage row with the wrong model. Null here is rendered as
        // "(not attributed)", which is the honest answer.
        return isBlank(modelId) ? null : modelId;
    }

    /**
     * Returns the {@code currentValue} of the model option, or null. The model
     * option is identified by id/category {@code "model"} or the name {@code "Model"}
     * — harnesses vary in which of the three they set.
     *
     * <p>The value is canonicalised, because harnesses report the same model with
     * either separator ({@code provider:model} or {@code provider/model}) and the
     * stored rows use the canonical form — a caller comparing the two would
     * otherwise see a mismatch.</p>
     */
    static String modelIdFromOptions(List<SessionConfigOption> options) {
        if (options == null) {
            return null;
        }
        for (SessionConfigOption option : options) {
            if (option == null) {
                continue;
            }
            boolean isModel = "model".equals(option.id()) || "model".equals(option.category())
                    || "Model".equalsIgnoreCase(option.name());
            String value = option.currentValue();
            if (isModel && !isBlank(value)) {
                return ModelIdNormalizer.normalize(value);
            }
        }
        return null;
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

    private static List<String> openProjectDirectories() {
        ProjectQuery projectQuery = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] openProjects = projectQuery == null
                ? new Project[0] : projectQuery.getAllOpenProjects();
        List<String> dirs = Arrays.stream(openProjects)
                .filter(Objects::nonNull)
                .map(ProjectPaths::nativePath)
                .distinct()
                .toList();
        return dirs;
    }

    /**
     * Keeps sessions whose cwd (or directory) matches one of the open project roots
     * after canonical/native-form normalization (and WSL mount-path matching when WSL
     * mode is enabled on Windows). Used for both locally-tracked harnesses and
     * {@code session/list} harnesses that ignore the {@code cwd} query parameter.
     */
    static List<Session> retainSessionsForDirectories(List<Session> sessions, List<String> directories) {
        if (sessions == null || sessions.isEmpty()
                || directories == null || directories.isEmpty()) {
            return new ArrayList<>();
        }
        Set<String> allowed = ProjectPaths.normalizedDirectorySet(directories);
        if (allowed.isEmpty()) {
            return new ArrayList<>();
        }
        List<Session> retained = new ArrayList<>();
        for (Session s : sessions) {
            String cwd = s.effectiveDirectory();
            String normalized = ProjectPaths.normalizeDirectoryForMatch(cwd);
            if (normalized != null && allowed.contains(normalized)) {
                retained.add(s);
            }
        }
        return retained;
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
        modelRestoreRetryDelaysMs = delaysMs;
    }

    /** Test hook: marks the startup window without going through a handshake. */
    void setHarnessStartupPendingForTest(boolean pending) {
        harnessStartupPending = pending;
        harnessStartupDeadlineNanos = pending
                ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HARNESS_STARTUP_WINDOW_MS) : 0L;
    }

    /** Test hook: shrinks the startup retry delays so tests need not wait. */
    void setStartupRetryDelaysForTest(long[] delaysMs) {
        startupRetryDelaysMs = delaysMs;
    }

    /** Test hook for exercising the capture drain deadline without waiting ten seconds. */
    void setTranscriptCaptureMaxDrainMsForTest(long maxDrainMs) {
        transcriptCaptureMaxDrainMs = maxDrainMs;
    }

    /** Test hook for exercising the whole-capture timeout without waiting two minutes. */
    void setTranscriptCaptureTimeoutMsForTest(long timeoutMs) {
        transcriptCaptureTimeoutMs = timeoutMs;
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
        this.preambleSender = new PreambleSender(events, this::sendAssistantPrompt);

        // Register for SSE updates to route them to the active session
        processManager.addSseListener(sseListener);
        this.rpcClient = new SessionRpcClient(processManager);

        // Reset state machine and notify UI when server crashes
        processManager.setCrashHandler(() -> {
            clearLoadedSessionCaches();
            clearTurnState();
            stateMachine.transitionTo(SessionState.IDLE);
            events.serverRestarted();
            events.sessionError(NbBundle.getMessage(SessionManager.class, "ERR_ServerDisconnected"));
        });

        // Reset sticky session state on EVERY manual server restart (Restart
        // Server button, global-config flow, executable-path preference change).
        // The crash handler resets state on disconnect; this hook does the same before manual restarts.
        processManager.setPreRestartHandler(this::resetForServerRestart);

        // Flush loaded-session caches and UI thread snapshots whenever the server
        // process stops directly (including project-switch rebinds that bypass
        // preRestartHandler and can complete readyFuture before readyHandler runs).
        processManager.setServerStopHandler(() -> {
            clearLoadedSessionCaches();
            events.serverRestarted();
        });

        // Auto-reload last session after successful reconnect
        processManager.setReadyHandler(() -> {
            // A new process (first start, restart, harness switch) has to finish
            // its own startup before it can answer session calls; open the retry
            // window the session/list and session/load paths consult.
            harnessStartupPending = true;
            harnessStartupDeadlineNanos = System.nanoTime()
                    + TimeUnit.MILLISECONDS.toNanos(HARNESS_STARTUP_WINDOW_MS);
            if (clearLoadedSessionCachesIfGenerationChanged()) {
                events.serverRestarted();
            }
            TempImageDir.setHarness(agentName());
            String sid = currentSessionId;
            if (sid != null && explicitSessionOps.get() == 0) {
                SwingUtilities.invokeLater(() -> loadSession(sid));
            }
        });

        stateMachine.addListener(newState -> events.sessionLoading(newState == SessionState.LOADING));
        turnStateMachine.addListener(events::turnStateChanged);
    }

    private void handleSseUpdate(SessionUpdate update) {
        if (update.update() != null && update.update().sessions() != null) {
            update.update().sessions().forEach(cacheManager::cacheSession);
        }

        String updateSessionId = update.params() != null ? update.params().sessionId() : null;
        if (updateSessionId != null) {
            provisionalCachedSessionIds.remove(updateSessionId);
        }
        applySessionTitle(update, updateSessionId);
        mergeConfigOptionUpdate(update, updateSessionId);

        // A background transcript capture owns the replay stream for its session:
        // collect it for export instead of routing it to the display pipeline.
        TranscriptCapture capture = transcriptCapture.get();
        if (capture != null) {
            if (capture.serverGeneration() != processManager.serverGeneration()) {
                // A new server process owns the stream now: the captured replay
                // is dead, and its orphan load must not leak to the display.
                abortTranscriptCapture(new IllegalStateException("the server was restarted"));
            } else if (capture.accepts(updateSessionId)) {
                capture.collect(update);
                return;
            }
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

    /**
     * Keeps {@link #lastOptionsBySession} current when a harness pushes a live
     * {@code config_option_update} (which may carry a subset of options), so a
     * later cached-panel switch restores the latest selections.
     */
    private void mergeConfigOptionUpdate(SessionUpdate update, String sessionId) {
        SessionUpdate.UpdateData data = update.update();
        if (data == null || data.type() != MessageType.config_option_update
                || data.configOptions() == null || data.configOptions().isEmpty() || sessionId == null) {
            return;
        }
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            if (loadedSessionGeneration != gen) {
                return;
            }
            LoadedOptions existing = lastOptionsBySession.get(sessionId);
            if (existing == null || existing.options() == null) {
                return;
            }
            Map<String, SessionConfigOption> merged = new LinkedHashMap<>();
            for (SessionConfigOption opt : existing.options()) {
                if (opt != null && opt.id() != null) {
                    merged.put(opt.id(), opt);
                }
            }
            for (SessionConfigOption opt : data.configOptions()) {
                if (opt != null && opt.id() != null) {
                    merged.put(opt.id(), opt);
                }
            }
            lastOptionsBySession.put(sessionId,
                    new LoadedOptions(List.copyOf(merged.values()), existing.configOptionsOnWire()));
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
        return lastProjectDir;
    }

    @Override
    public SessionState getCurrentState() {
        return stateMachine.getState();
    }

    @Override
    public TurnState getTurnState() {
        return turnStateMachine.getState();
    }

    @Override
    public boolean isTurnActive() {
        String sid = turnSessionId;
        return stateMachine.getState() == SessionState.STREAMING && sid != null
                && sid.equals(currentSessionId) && turnStateMachine.getState().isActive();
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
        String sid = turnSessionId;
        return stateMachine.getState() == SessionState.STREAMING && sid != null
                && sid.equals(currentSessionId) && turnStateMachine.getState() == TurnState.RUNNING;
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
        return withStartupRetry("session/list", () -> getSessionsOnce(directory), 0);
    }

    private CompletableFuture<List<Session>> getSessionsOnce(String directory) {
        LOG.log(Level.FINE, "getSessions: called with directory={0}", directory);
        return processManager.whenReady()
                .thenCompose(v -> processManager.getToolExecutor().waitForReady())
                .orTimeout(60, TimeUnit.SECONDS)
                .thenCompose(v -> rpcClient.getSessions(directory, null))
                .thenApply(res -> parseSessionPage(res, directory))
                .thenApply(SessionManager::distinctById)
                .thenApply(SessionManager::rootSessionsOnly)
                .thenApply(sessions -> isBlank(directory)
                        ? sessions : retainSessionsForDirectories(sessions, List.of(directory)))
                .thenApply(SessionManager::sortByUpdatedAtDesc)
                .thenApply(SessionManager::limitSessions);
    }

    /**
     * Sorts sessions newest-first by {@code updatedAt}. Uses stable TimSort so rows with
     * equal or absent ({@code 0L}) timestamps preserve their existing order (for example
     * locally-tracked sessions ordered newest-first by {@link SessionStore}).
     */
    static List<Session> sortByUpdatedAtDesc(List<Session> sessions) {
        List<Session> sorted = new ArrayList<>(sessions);
        sorted.sort((s1, s2) -> Long.compare(
                SessionTimestamps.parseNanos(s2.updatedAt()),
                SessionTimestamps.parseNanos(s1.updatedAt())));
        return sorted;
    }

    /** A paging server can repeat a row on a page boundary; one dropdown entry per id. */
    private static List<Session> distinctById(List<Session> sessions) {
        Map<String, Session> byId = new LinkedHashMap<>();
        for (Session s : sessions) {
            byId.putIfAbsent(s.id(), s);
        }
        return new ArrayList<>(byId.values());
    }

    /**
     * The dropdown loads the first {@code session/list} page only and shows at most
     * {@link #SESSION_LIST_LIMIT} rows. A harness paginates (goose at 50 per page), so the first
     * page alone already holds more than the dropdown should list.
     */
    private static List<Session> limitSessions(List<Session> sessions) {
        if (sessions.size() <= SESSION_LIST_LIMIT) {
            return sessions;
        }
        return new ArrayList<>(sessions.subList(0, SESSION_LIST_LIMIT));
    }

    private List<Session> parseSessionPage(JsonNode res, String directory) {
        try {
            if (res == null) {
                LOG.warn("getSessions: null response");
                return new ArrayList<>();
            }
            JsonNode sessionsNode = res.has("sessions") ? res.get("sessions") : res.has("data") ? res.get("data") : res;
            if (!sessionsNode.isArray()) {
                LOG.warn("getSessions: sessionsNode is not an array: {0}", sessionsNode);
                return new ArrayList<>();
            }
            List<Session> rawSessions = MAPPER.readValue(sessionsNode.traverse(), new TypeReference<List<Session>>() {});
            List<Session> sessions = new ArrayList<>();
            for (int i = 0; i < rawSessions.size(); i++) {
                Session s = rawSessions.get(i);
                // Some adapters list subagent sessions as roots and put the hierarchy in
                // `_meta` instead of a top-level parentID; lift it so descendants resolve.
                String metaParent = metaParentId(sessionsNode.get(i));
                if (s.parentID() == null && metaParent != null) {
                    s = new Session(s.id(), s.title(), s.cwd(), s.directory(), metaParent,
                                    s.updatedAt(), s.mcpServers(), s.configOptions(),
                                    s.models(), s.modes());
                }
                Session resolved = s;
                if (s.effectiveDirectory() == null) {
                    // Preserve models/modes — session/load has no configOptions for
                    // Hermes-style agents and falls back to this cached session.
                    resolved = new Session(s.id(), s.title(), directory, directory,
                                           s.parentID(), s.updatedAt(), s.mcpServers(),
                                           s.configOptions(), s.models(), s.modes());
                }
                // Use session ID as title when the server omits it, so the dropdown
                // shows the GUID instead of null.
                if (isBlank(resolved.title())) {
                    resolved = new Session(resolved.id(), resolved.id(),
                            resolved.cwd(), resolved.directory(),
                            resolved.parentID(), resolved.updatedAt(),
                            resolved.mcpServers(), resolved.configOptions(),
                            resolved.models(), resolved.modes());
                }
                sessions.add(resolved);
                cacheManager.cacheSession(resolved);
            }
            LOG.fine("getSessions: deserialized {0} sessions", sessions.size());
            for (Session s : sessions) {
                LOG.fine("getSessions: id={0}, title=''{1}'', directory={2}",
                        s.id(), s.title(), s.effectiveDirectory());
            }
            return sessions;
        } catch (IOException e) {
            LOG.warn("getSessions: failed to deserialize: {0}", ExceptionUtils.getMessage(e), e);
            return new ArrayList<>();
        }
    }

    /**
     * Parent id from an adapter's child-session marker (opencode
     * {@code _meta["opencode/child-session"]}), or null when the row is a root.
     */
    static String metaParentId(JsonNode node) {
        JsonNode child = node != null ? node.path("_meta").path("opencode/child-session") : null;
        if (child == null || !child.isObject()) {
            return null;
        }
        String parent = child.path("parentID").asText("");
        return isBlank(parent) ? null : parent;
    }

    /** Subagent sessions stay in the id-keyed cache for descendant lookups, but they are
     *  not dropdown rows: the picker lists root sessions only. */
    private static List<Session> rootSessionsOnly(List<Session> sessions) {
        List<Session> roots = new ArrayList<>(sessions.size());
        for (Session s : sessions) {
            if (s.parentID() == null) {
                roots.add(s);
            }
        }
        return roots;
    }

    public CompletableFuture<List<Session>> getSessionsForDirectories(List<String> directories) {
        if (directories == null || directories.isEmpty()) {
            return CompletableFuture.completedFuture(new ArrayList<>());
        }
        LOG.fine("getSessionsForDirectories: querying {0} directories: {1}", directories.size(), directories);
        return getSessionsBatched(directories, 2, 0)
                .thenApply(SessionManager::distinctById)
                .thenApply(SessionManager::sortByUpdatedAtDesc)
                .orTimeout(3, TimeUnit.MINUTES);
    }

    private CompletableFuture<List<Session>> getSessionsBatched(List<String> dirs, int batchSize, int startIndex) {
        if (startIndex >= dirs.size()) {
            return CompletableFuture.completedFuture(new ArrayList<>());
        }
        int endIndex = Math.min(startIndex + batchSize, dirs.size());
        List<String> batch = dirs.subList(startIndex, endIndex);

        List<CompletableFuture<List<Session>>> futures = batch.stream()
                .map(dir -> getSessions(dir))
                .toList();

        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenCompose(v -> {
                    List<Session> currentBatch = new ArrayList<>();
                    for (CompletableFuture<List<Session>> f : futures) {
                        currentBatch.addAll(f.join());
                    }
                    return getSessionsBatched(dirs, batchSize, endIndex)
                            .thenApply(nextBatch -> {
                                currentBatch.addAll(nextBatch);
                                return currentBatch;
                            });
                });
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
        return withMcpFallback("session/new",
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
                    harnessStartupPending = false;
                    try {
                        Session s = MAPPER.treeToValue(res, Session.class);
                        LOG.info("session/new extracted sessionId: {0}, title: {1}", s.id(), s.title());

                        // Use session ID as title if server didn't provide one.
                        // Preserve models/modes — Hermes reports them in session/new
                        // and sends no title, so this branch always ran for it.
                        if (StringUtils.isBlank(s.title())) {
                            s = new Session(s.id(), s.id(), s.cwd(), s.directory(),
                                    s.parentID(), s.updatedAt(), s.mcpServers(),
                                    s.configOptions(), s.models(), s.modes());
                            LOG.info("session/new: using sessionId as title");
                        }

                        if (s.effectiveDirectory() == null) {
                            LOG.fine("session/new: effectiveDirectory is null, " +
                                    "reconstructing with finalCwd: {0}", finalCwd);
                            s = new Session(s.id(), s.title(), finalCwd, finalCwd,
                                    s.parentID(), s.updatedAt(), s.mcpServers(),
                                    s.configOptions(), s.models(), s.modes());
                            LOG.info("session/new reconstructed session, id is now: {0}", s.id());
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
                        recordLoadedSession(s.id());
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

    /** A load's resolved options plus whether the response carried a configOptions array. */
    private record LoadedOptions(List<SessionConfigOption> options, boolean configOptionsOnWire) {}

    /**
     * @param forceLoad   when true, always use {@code session/load} so the harness
     *                    replays the full history; {@code session/resume} is never used.
     * @param forceResume when true, always use {@code session/resume} (used after the UI
     *                    restores a session's bubbles from the thread cache).
     */
    private CompletableFuture<LoadedOptions> loadSessionFromServer(
            String sessionId, String cwd, boolean forceLoad, boolean forceResume) {
        LOG.fine("loadSessionFromServer: called with {0}, cwd={1}, forceLoad={2}, forceResume={3}",
                sessionId, cwd, forceLoad, forceResume);
        final String targetCwd = ProjectPaths.nativeForm(cwd);
        final long start = System.nanoTime();
        final boolean resume = forceResume || (!forceLoad && shouldResumeExisting(sessionId, targetCwd));
        final String operation = resume ? "session/resume" : "session/load";
        CompletableFuture<LoadedOptions> attempt = withMcpFallback(operation,
                () -> withStartupRetry(operation,
                        () -> withModelRestoreRetry(operation,
                                retry -> sendLoadSessionRequest(sessionId, targetCwd, start,
                                        forceLoad, false, retry == 0, forceResume),
                                0, start),
                        0), start, false);
        return attempt.handle((res, ex) -> {
                    if (ex != null && isLostTurn(ex)) {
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
                            : CompletableFuture.<LoadedOptions>failedFuture(ex);
                })
                .thenCompose(f -> f)
                .handle((res, ex) -> {
                    if (ex == null) {
                        return res;
                    }
                    if (forceResume) {
                        LOG.fine("{0}: failure stack", operation, ex);
                        LOG.warn("{0}: error for cached session {1}: {2}", operation, sessionId, rootMessage(ex));
                        throw (ex instanceof RuntimeException runtime) ? runtime : new CompletionException(ex);
                    }
                    if (!resume && isMethodNotFound(ex)) {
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
                    LOG.warn("{0}: error: {1}", operation, rootMessage(ex));
                    events.sessionLoadFailed(sessionId, rootMessage(ex));
                    return null;
                });
    }

    private void recordLoadedSession(String sessionId) {
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            if (loadedSessionGeneration != gen) {
                loadedSessionIds.clear();
                lastOptionsBySession.clear();
                provisionalCachedSessionIds.clear();
                loadedSessionGeneration = gen;
            }
            loadedSessionId = sessionId;
            if (sessionId != null) {
                loadedSessionIds.add(sessionId);
                provisionalCachedSessionIds.remove(sessionId);
            }
        }
    }

    private boolean isSessionLoadedOnServer(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            return loadedSessionGeneration == gen && loadedSessionIds.contains(sessionId);
        }
    }

    private void forgetLoadedSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        synchronized (loadedSessionsLock) {
            loadedSessionIds.remove(sessionId);
            provisionalCachedSessionIds.remove(sessionId);
            if (sessionId.equals(loadedSessionId)) {
                loadedSessionId = null;
            }
            lastOptionsBySession.remove(sessionId);
        }
    }

    private void clearLoadedSessionCaches() {
        synchronized (loadedSessionsLock) {
            loadedSessionId = null;
            loadedSessionIds.clear();
            lastOptionsBySession.clear();
            provisionalCachedSessionIds.clear();
            loadedSessionGeneration = -1;
        }
    }

    /** Clears caches if a new server generation started (e.g. project-switch rebind); returns true if anything was cleared. */
    private boolean clearLoadedSessionCachesIfGenerationChanged() {
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            if (loadedSessionGeneration != -1 && loadedSessionGeneration != gen) {
                loadedSessionId = null;
                loadedSessionIds.clear();
                lastOptionsBySession.clear();
                provisionalCachedSessionIds.clear();
                loadedSessionGeneration = -1;
                return true;
            }
            return false;
        }
    }

    private void rememberSessionOptions(String sessionId, List<SessionConfigOption> options,
                                        boolean configOptionsOnWire) {
        if (sessionId == null || options == null) {
            return;
        }
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            if (loadedSessionGeneration != gen) {
                loadedSessionIds.clear();
                lastOptionsBySession.clear();
                provisionalCachedSessionIds.clear();
                loadedSessionGeneration = gen;
            }
            lastOptionsBySession.put(sessionId, new LoadedOptions(List.copyOf(options), configOptionsOnWire));
        }
    }

    private LoadedOptions cachedOptionsFor(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            return loadedSessionGeneration == gen ? lastOptionsBySession.get(sessionId) : null;
        }
    }

    private void updateCachedOptionValue(String sessionId, String optionId, String category, String newValue) {
        if (sessionId == null || newValue == null || (optionId == null && category == null)) {
            return;
        }
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            if (loadedSessionGeneration != gen) {
                return;
            }
            LoadedOptions existing = lastOptionsBySession.get(sessionId);
            if (existing == null || existing.options() == null || existing.options().isEmpty()) {
                return;
            }
            boolean hasExactId = optionId != null && existing.options().stream()
                    .anyMatch(o -> o != null && optionId.equals(o.id()));
            boolean changed = false;
            boolean fallbackMatched = false;
            List<SessionConfigOption> updated = new ArrayList<>(existing.options().size());
            for (SessionConfigOption opt : existing.options()) {
                boolean match;
                if (opt == null) {
                    match = false;
                } else if (hasExactId) {
                    match = optionId.equals(opt.id());
                } else {
                    match = !fallbackMatched
                            && ((category != null && category.equals(opt.category()))
                            || ("model".equals(category) && "Model".equalsIgnoreCase(opt.name())));
                    if (match) {
                        fallbackMatched = true;
                    }
                }
                if (match) {
                    updated.add(new SessionConfigOption(
                            opt.id(), opt.name(), opt.description(), opt.category(),
                            opt.type(), newValue, opt.options()));
                    changed = true;
                } else {
                    updated.add(opt);
                }
            }
            if (changed) {
                lastOptionsBySession.put(sessionId,
                        new LoadedOptions(List.copyOf(updated), existing.configOptionsOnWire()));
            }
        }
    }

    /**
     * True when {@code sessionId} was opened by the current server process.
     * Only then does cancel/close-before-load make sense; for any other
     * target both operations refer to a session the process never opened.
     */
    private boolean shouldCloseBeforeLoad(String sessionId) {
        return isSessionLoadedOnServer(sessionId);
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
        long gen = processManager.serverGeneration();
        synchronized (loadedSessionsLock) {
            return sessionId.equals(loadedSessionId) && loadedSessionGeneration == gen;
        }
    }

    private CompletableFuture<LoadedOptions> sendLoadSessionRequest(
            String sessionId, String cwd, long start, boolean forceLoad, boolean readOnlyRetry,
            boolean allowClose, boolean forceResume) {
        boolean resumeExisting = forceResume || (!forceLoad && shouldResumeExisting(sessionId, cwd));
        // The wire-level request future, so a cancel of the returned chain can
        // reach the RPC instead of abandoning it as an orphan load.
        AtomicReference<CompletableFuture<JsonNode>> rpc = new AtomicReference<>();
        CompletableFuture<LoadedOptions> future = processManager.whenReady()
                .thenCompose(v -> processManager.getToolExecutor().waitForReady())
                .orTimeout(2, TimeUnit.MINUTES)
                // Only close a session this server generation already loaded:
                // cancelling or closing an unknown session can cancel the load
                // that follows.
                .thenCompose(v -> {
                    if (!resumeExisting && !readOnlyRetry && allowClose && shouldCloseBeforeLoad(sessionId)) {
                        forgetLoadedSession(sessionId);
                        return rpcClient.closeBeforeLoad(sessionId);
                    }
                    return CompletableFuture.completedFuture(null);
                })
                .thenCompose(v -> {
                    CompletableFuture<JsonNode> request = resumeExisting
                            ? rpcClient.resumeSession(sessionId, cwd, !readOnlyRetry)
                            : rpcClient.loadSessionFromServer(sessionId, cwd, !readOnlyRetry);
                    rpc.set(request);
                    return request;
                })
                .thenApply(res -> {
                    long durationMs = (System.nanoTime() - start) / 1_000_000;
                    // Record only on success: this thenApply is skipped on error.
                    harnessStartupPending = false;
                    recordLoadedSession(sessionId);
                    LOG.info("{0} completed in {1}ms",
                            resumeExisting ? "session/resume" : "session/load", durationMs);
                    LOG.fine("loadSessionFromServer: got response {0}", res);
                    if (res != null && res.has("configOptions")) {
                        try {
                            return new LoadedOptions(MAPPER.convertValue(res.get("configOptions"),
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
                                return new LoadedOptions(resolved, false);
                            }
                        } catch (Exception e) {
                            LOG.warn("Failed to parse models/modes from session/load: {0}",
                                    ExceptionUtils.getMessage(e), e);
                        }
                    }
                    return new LoadedOptions(null, false);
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
        return transcriptCapture.get() != null;
    }

    @Override
    public boolean isTranscriptCaptureActive(String sessionId) {
        TranscriptCapture capture = transcriptCapture.get();
        return capture != null && sessionId != null && sessionId.equals(capture.sessionId());
    }


    /**
     * Replays the current session's full transcript through a background
     * {@code session/load} and returns it as {@link ProcessedMessage}s. The
     * replay never reaches the display: {@link #handleSseUpdate} routes it to
     * the capture's collector for the drain window, and the collected updates
     * are dispatched through the {@link UpdateDispatcher} with a collecting
     * {@link UIHandler} once the replay goes quiet. No session events are
     * fired, so the thread keeps its trimmed state, scroll position and pins.
     * <p>
     * The load cancels/closes the session on the server first, so a turn in
     * flight would be killed: the caller gates on turn-idle, the send pipeline
     * refuses prompts while a capture is active, and a turn that starts anyway
     * aborts it in {@link #onTurnStarted()}.
     */
    @Override
    public CompletableFuture<List<ProcessedMessage>> captureTranscript(String sessionId) {
        if (isBlank(sessionId) || !sessionId.equals(currentSessionId)) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "only the current session can be exported in the background"));
        }
        if (processManager.isSessionLoadUnsupported()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "the harness does not implement session/load"));
        }
        if (!stateMachine.canLoadSession()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "the session is busy (state " + stateMachine.getState() + ")"));
        }
        if (turnInFlight || isTurnActive()) {
            return CompletableFuture.failedFuture(new IllegalStateException("a prompt is still active"));
        }
        TranscriptCapture existing = transcriptCapture.get();
        if (existing != null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "a transcript export is already running"));
        }

        String workingCwd = getSessionDirectory(sessionId);
        if (isBlank(workingCwd)) {
            workingCwd = lastProjectDir;
        }
        if (isBlank(workingCwd)) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "no working directory known for the session"));
        }

        final String targetCwd = ProjectPaths.nativeForm(workingCwd);
        final long start = System.nanoTime();
        // Replay tool calls reuse the live session's message ids; without this
        // the tool-call cache would drop them as already completed.
        TranscriptCapture capture = new TranscriptCapture(sessionId, processManager.serverGeneration(),
                sid -> cacheManager.isDescendantOfCurrent(sid, sessionId), transcriptCaptureMaxDrainMs);
        synchronized (turnAdmissionLock) {
            if (turnInFlight || isTurnActive()) {
                return CompletableFuture.failedFuture(new IllegalStateException("a prompt is still active"));
            }
            if (!transcriptCapture.compareAndSet(null, capture)) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "a transcript export is already running"));
            }
            // Replay tool calls reuse live message ids, so invalidate only after
            // this capture has won admission.
            StrategyRegistry.invalidateSession(sessionId);
        }

        TIMER_RP.post(() -> {
            // Cancel the load too: a deadline that only fails the future leaves
            // the server replaying into the display pipeline and the usage DB.
            if (transcriptCapture.get() == capture) {
                abortTranscriptCapture(new TimeoutException(
                        "transcript export exceeded capture deadline"));
            }
        }, AgentUtils.clampMillis(transcriptCaptureTimeoutMs));

        explicitSessionOps.incrementAndGet();
        CompletableFuture<LoadedOptions> loadFuture = withMcpFallback("session/load (export)",
                () -> withStartupRetry("session/load (export)",
                        () -> sendExportLoad(capture, sessionId, targetCwd, start, false), 0), start, false)
                .handle((res, ex) -> {
                    if (ex != null && isLostTurn(ex)) {
                        // Same recovery as a display load: re-attach read-only so
                        // the transcript still loads (Hermes unknown_execution).
                        LOG.info("session/load (export): lost turn blocks the attach for {0}, "
                                + "retrying without editor MCP servers", sessionId);
                        return withMcpFallback("session/load (export retry)",
                                () -> withStartupRetry("session/load (export retry)",
                                        () -> sendExportLoad(capture, sessionId, targetCwd, start, true), 0), start,
                                false);
                    }
                    return ex == null ? CompletableFuture.completedFuture(res)
                            : CompletableFuture.<LoadedOptions>failedFuture(ex);
                })
                .thenCompose(f -> f);
        loadFuture.whenComplete((res, ex) -> {
                    if (ex != null && isMethodNotFound(ex)) {
                        processManager.markSessionLoadUnsupported();
                    }
                    if (ex != null) {
                        LOG.warn("session/load (export) failed: {0}", rootMessage(ex));
                        abortTranscriptCapture(ex);
                        return;
                    }
                    if (processManager.isSessionLoadUnsupported()) {
                        abortTranscriptCapture(new IllegalStateException(
                                "the harness does not implement session/load"));
                        return;
                    }
                    capture.markResponseReceived();
                    waitForQuietDrain(capture);
                });

        return capture.result().whenComplete((messages, ex) -> explicitSessionOps.decrementAndGet());
    }

    /**
     * Issues the export load and registers the raw RPC future so an abort can cancel it.
     * A retry wrapper re-invokes this supplier, so it is also the abort and retry
     * boundary: an aborted capture never issues another load, and every attempt
     * starts with an empty collector — a retry replays the whole transcript, so
     * updates collected by the failed attempt must not survive into the next.
     */
    private CompletableFuture<LoadedOptions> sendExportLoad(TranscriptCapture capture,
            String sessionId, String cwd, long start, boolean readOnlyRetry) {
        if (capture.isAborted()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "the transcript export was cancelled"));
        }
        capture.resetForRetry();
        CompletableFuture<LoadedOptions> raw =
                sendLoadSessionRequest(sessionId, cwd, start, true, readOnlyRetry, true, false);
        capture.setLoadFuture(raw);
        return raw;
    }

    /**
     * Polls until the replay has been quiet for {@link TranscriptCapture#DRAIN_QUIET_MS}
     * (harnesses stream replay notifications around and after the load response),
     * then converts the collected updates to messages and completes the capture.
     */
    private void waitForQuietDrain(TranscriptCapture capture) {
        TIMER_RP.post(() -> {
            if (transcriptCapture.get() != capture) {
                // Aborted elsewhere (session switch, load failure); the
                // aborting side already failed the future.
                return;
            }
            if (capture.isExhausted()) {
                // Aborting, not just failing: the in-flight load must be
                // cancelled or its replay leaks into the display pipeline.
                if (transcriptCapture.get() == capture) {
                    abortTranscriptCapture(new TimeoutException(
                            "session replay exceeded export drain deadline"));
                }
                return;
            }
            if (!capture.isQuiet()) {
                waitForQuietDrain(capture);
                return;
            }
            // Unregister before draining: an update landing between the snapshot
            // and the unregistration would be swallowed by a spent collector.
            // After the CAS a straggler falls through to the display path
            // instead of being silently lost from the export.
            if (!transcriptCapture.compareAndSet(capture, null)) {
                return;
            }
            // Convert off the timer processor: a large replay must not postpone retries
            // or the export capture deadline that share this executor.
            TRANSCRIPT_RP.post(() -> {
                try {
                    capture.succeed(dispatchCaptured(capture.drain()));
                } catch (RuntimeException e) {
                    LOG.warn("Transcript capture dispatch failed: {0}",
                            ExceptionUtils.getMessage(e), e);
                    capture.fail(e);
                }
            });
        }, AgentUtils.clampMillis(TranscriptCapture.DRAIN_POLL_MS));
    }

    /**
     * Replays the captured updates through the shared dispatch logic (noise
     * filtering, tool-call accumulation, steer-echo suppression) with a
     * collecting handler, so the export sees exactly what the display would.
     */
    private List<ProcessedMessage> dispatchCaptured(List<SessionUpdate> updates) {
        UpdateDispatcher dispatcher = Lookup.getDefault().lookup(UpdateDispatcher.class);
        if (dispatcher == null) {
            throw new IllegalStateException("UpdateDispatcher not found in Lookup");
        }
        List<ProcessedMessage> collected = new ArrayList<>(updates.size());
        UIHandler collector = new UIHandler() {
            @Override
            public void displayMessage(ProcessedMessage pm) {
                collected.add(pm);
            }

            @Override
            public void updateConfig(List<SessionConfigOption> options) {
            }

            @Override
            public void refreshSessions() {
            }

            @Override
            public void updateUsage(long used, long size) {
            }

            @Override
            public void updatePlan(List<PlanEntry> entries) {
            }
        };
        for (SessionUpdate update : updates) {
            dispatcher.handle(update, collector);
        }
        return collected;
    }

    /** Fails and unregisters the active capture, if any. */
    private void abortTranscriptCapture(Throwable cause) {
        TranscriptCapture capture = transcriptCapture.getAndSet(null);
        if (capture != null) {
            capture.cancelLoad();
            capture.fail(cause);
        }
    }

    @Override
    public CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, String value) {
        Harness caps = processManager.getCapabilities();
        // Hermes-style agents expose model switching as a dedicated RPC; a
        // "model" config option is silently stored there (acp_adapter
        // set_config_option) without switching the model. Route it to
        // session/set_model here so every UI call site (combo selection,
        // pre-selected values, send-current selections) is covered. This check
        // runs BEFORE the set_config_option guard: a harness may support
        // session/set_model without session/set_config_option, and the guard
        // would otherwise swallow the "model" switch silently.
        if (caps != null && caps.supportsSessionSetModel() && "model".equals(configId)) {
            LOG.fine("Routing model config to session/set_model for harness {0}", caps.id());
            return setSessionModel(sessionId, value);
        }
        if (caps != null && !caps.supportsSessionSetConfigOption()) {
            LOG.fine("Harness does not support session/set_config_option, skipping config {0}", configId);
            return CompletableFuture.completedFuture(null);
        }
        return rpcClient.setSessionConfigOption(sessionId, configId, value)
                .thenApply(res -> applyConfigOptionResponse(sessionId, configId, value, res))
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        // A rejected config value is an expected, recoverable outcome
                        // (e.g. the server does not accept the selected effort level).
                        // Log the message WITHOUT the Throwable — passing it routes the
                        // record to NetBeans' Exceptions/Notifications panel.
                        LOG.warn("Failed to set config {0}: {1}", configId, rootMessage(ex));
                    }
                });
    }

    /**
     * Sets a boolean config option with the ACP {@code {type:"boolean", value:bool}}
     * payload. Never routes through {@code session/set_model}; booleans are toggles.
     */
    @Override
    public CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, boolean value) {
        Harness caps = processManager.getCapabilities();
        if (caps != null && !caps.supportsSessionSetConfigOption()) {
            LOG.fine("Harness does not support session/set_config_option, skipping config {0}", configId);
            return CompletableFuture.completedFuture(null);
        }
        return rpcClient.setSessionConfigOption(sessionId, configId, value)
                .thenApply(res -> applyConfigOptionResponse(sessionId, configId, Boolean.toString(value), res))
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to set config {0}: {1}", configId, rootMessage(ex));
                    }
                });
    }

    /** Applies the config snapshot a {@code session/set_config_option} response carries. */
    private Void applyConfigOptionResponse(String sessionId, String configId, String value, JsonNode res) {
        if (res != null && res.has("configOptions")) {
            try {
                List<SessionConfigOption> configOptions = MAPPER.convertValue(
                        res.get("configOptions"), new TypeReference<List<SessionConfigOption>>() {});
                rememberSessionOptions(sessionId, configOptions, true);
                if (sessionId.equals(currentSessionId)) {
                    notifySessionLoaded(sessionId, configOptions, false, true);
                }
            } catch (Exception e) {
                LOG.warn("Failed to parse configOptions from set_config_option: {0}", ExceptionUtils.getMessage(e), e);
            }
        } else {
            updateCachedOptionValue(sessionId, configId, null, value);
        }
        return null;
    }

    @Override
    public CompletableFuture<Void> setSessionMode(String sessionId, String modeId) {
        return rpcClient.setSessionMode(sessionId, modeId)
                .thenApply(res -> {
                    if (!isBlank(modeId)) {
                        updateCachedOptionValue(sessionId, "mode", "mode", modeId);
                    }
                    return (Void) null;
                })
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to set mode {0}: {1}", modeId, ExceptionUtils.getMessage(ex));
                    }
                });
    }

    @Override
    public CompletableFuture<Void> setSessionModel(String sessionId, String modelId) {
        return rpcClient.setSessionModel(sessionId, modelId)
                .thenApply(res -> {
                    if (!isBlank(modelId)) {
                        // Record only on success, so a rejected switch does not
                        // misattribute usage; the session snapshot stays stale.
                        // Stored canonically, matching what the store writes.
                        modelBySession.put(sessionId, ModelIdNormalizer.normalize(modelId));
                        updateCachedOptionValue(sessionId, "model", "model", modelId);
                    }
                    return (Void) null;
                })
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to set model {0}: {1}", modelId, ExceptionUtils.getMessage(ex));
                    }
                });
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
                        List<String> openDirs = openProjectDirectories();
                        List<Session> local = retainSessionsForDirectories(
                                cacheManager.getLocallyCreatedSessions(agentName()), openDirs);
                        // Do not preserve: loadLocallyCreatedSessions already put
                        // closed-project rows in the cache; merge would undo the filter.
                        cacheManager.setCachedSessions(local, agentName(), false);
                        return CompletableFuture.completedFuture(local);
                    }
                    List<String> openProjectDirs = openProjectDirectories();
                    LOG.info("refreshSessions: starting refresh for {0} unique projects", openProjectDirs.size());
                    if (openProjectDirs.isEmpty()) {
                        return CompletableFuture.completedFuture(new ArrayList<Session>());
                    }
                    return getSessionsForDirectories(openProjectDirs);
                })
                .thenAccept(sessions -> {
                    List<Session> filteredSessions = sortByUpdatedAtDesc(sessions);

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
        clearTurnState();

        if (explicitCwd == null) {
            stateMachine.transitionTo(SessionState.IDLE);
            return;
        }

        lastSessionRejectedMcp = false;
        events.sessionStarted(null);
        events.sessionProgress(10);

        events.sessionProgress(30);
        try {
            createSession(explicitCwd)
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
                        this.lastProjectDir = session.effectiveDirectory();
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
                        notifySessionLoaded(session.id(), resolvedOptions, true,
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
                        events.sessionError(rootMessage(ex));
                        return null;
                    });
        } catch (Exception ex) {
            LOG.severe("Failed to create session", ex);
            stateMachine.transitionTo(SessionState.IDLE);
            events.sessionError(rootMessage(ex));
        }
    }

    @Override
    public boolean loadSession(String sessionId) {
        return loadSession(sessionId, false, false);
    }

    /** Replays a session's full history via session/load, even when resume is available. */
    @Override
    public boolean reloadSession(String sessionId) {
        return loadSession(sessionId, false, true);
    }

    @Override
    public boolean canLoadSessions() {
        return !processManager.isSessionLoadUnsupported();
    }

    @Override
    public boolean canActivateCachedSession(String sessionId) {
        if (isBlank(sessionId) || processManager.isSessionLoadUnsupported()) {
            return false;
        }
        if (!stateMachine.canLoadSession()) {
            return false;
        }
        if (!isSessionLoadedOnServer(sessionId)) {
            return false;
        }
        String workingCwd = resolveWorkingCwd(sessionId, false);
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
        if (isBlank(sessionId) || !provisionalCachedSessionIds.remove(sessionId)) {
            return false;
        }
        forgetLoadedSession(sessionId);
        events.sessionEvicted(sessionId);
        if (sessionId.equals(this.currentSessionId)) {
            return loadSession(sessionId);
        }
        return false;
    }

    @Override
    public boolean activateCachedSession(String sessionId) {
        if (!canActivateCachedSession(sessionId)) {
            return false;
        }
        abortTranscriptCapture(new IllegalStateException("the session was switched"));
        if (!stateMachine.transitionTo(SessionState.LOADING)) {
            LOG.warn("Cannot activate cached session in state {0}", stateMachine.getState());
            return false;
        }
        clearTurnState();
        String workingCwd = resolveWorkingCwd(sessionId, true);
        this.currentSessionId = sessionId;
        TempImageDir.setContext(agentName(), sessionId);
        if (workingCwd != null) {
            this.lastProjectDir = workingCwd;
        }

        boolean resumeSupported = workingCwd != null && processManager.isSessionResumeSupported();
        if (!resumeSupported) {
            recordLoadedSession(sessionId);
            provisionalCachedSessionIds.add(sessionId);
            LoadedOptions cached = cachedOptionsFor(sessionId);
            stateMachine.transitionTo(SessionState.STREAMING);
            notifySessionLoaded(sessionId,
                    cached == null ? null : cached.options(), false,
                    cached != null && cached.configOptionsOnWire());
            if (manualReconnectPending) {
                manualReconnectPending = false;
                sendAssistantPrompt(sessionId, NbBundle.getMessage(SessionManager.class,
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
                            LoadedOptions effective = (outcome != null && outcome.options() != null)
                                    ? outcome : cachedOptionsFor(sessionId);
                            stateMachine.transitionTo(SessionState.STREAMING);
                            notifySessionLoaded(sessionId,
                                    effective == null ? null : effective.options(), false,
                                    effective != null && effective.configOptionsOnWire());
                            if (manualReconnectPending) {
                                manualReconnectPending = false;
                                sendAssistantPrompt(sessionId, NbBundle.getMessage(SessionManager.class,
                                        "MSG_ReconnectPrompt"), "reconnect prompt");
                            }
                        }
                    })
                    .exceptionally(ex -> {
                        LOG.warn("Cached session/resume failed for {0} ({1}); falling back to full session/load",
                                sessionId, rootMessage(ex));
                        forgetLoadedSession(sessionId);
                        events.sessionEvicted(sessionId);
                        if (sessionId.equals(this.currentSessionId)) {
                            this.currentSessionId = null;
                            TempImageDir.setSession(null);
                            stateMachine.transitionTo(SessionState.IDLE);
                            if (!loadSession(sessionId)) {
                                events.sessionError(NbBundle.getMessage(SessionManager.class,
                                        "ERR_LoadSessionFailed", rootMessage(ex)));
                                refreshSessions();
                            }
                        }
                        return null;
                    })
                    .whenComplete((v, ex) -> explicitSessionOps.decrementAndGet());
        } catch (Exception ex) {
            explicitSessionOps.decrementAndGet();
            LOG.warn("Failed to initiate cached session/resume for {0}: {1}",
                    sessionId, rootMessage(ex));
            forgetLoadedSession(sessionId);
            events.sessionEvicted(sessionId);
            this.currentSessionId = null;
            TempImageDir.setSession(null);
            stateMachine.transitionTo(SessionState.IDLE);
            return false;
        }
        return true;
    }

    private String resolveWorkingCwd(String sessionId, boolean updateLogger) {
        String sessionCwd = cacheManager.getCachedSessions().stream()
                .filter(s -> s.id().equals(sessionId))
                .findFirst()
                .map(s -> {
                    if (updateLogger) {
                        Logger.setSession(s.id(), s.title());
                    }
                    return s.cwd() != null ? s.cwd() : s.directory();
                })
                .orElse(null);

        String workingCwd = sessionCwd != null ? sessionCwd : lastProjectDir;
        if (workingCwd == null) {
            List<String> openDirs = openProjectDirectories();
            if (openDirs.size() == 1) {
                workingCwd = openDirs.get(0);
            }
        }
        return workingCwd;
    }

    private boolean requiresServerRestartForCwd(String targetCwd) {
        if (!PluginSettings.isProjectSwitchRestartEnabled()) {
            return false;
        }
        if (targetCwd == null || lastProjectDir == null) {
            return true;
        }
        return !ProjectPaths.nativeForm(targetCwd).equals(ProjectPaths.nativeForm(lastProjectDir));
    }

    @Override
    public boolean loadSession(String sessionId, boolean isStartup) {
        return loadSession(sessionId, isStartup, false);
    }

    private boolean loadSession(String sessionId, boolean isStartup, boolean forceLoad) {
        // A display load replays the same session/update stream the capture
        // collector is swallowing; hand the replay back to the display by
        // failing the capture first.
        abortTranscriptCapture(new IllegalStateException("the session was reloaded"));
        if (processManager.isSessionLoadUnsupported()) {
            // Discovered on a previous call; do not clear the current session or
            // re-issue a request the process already answered with -32601. Announce
            // it once per server process: a failed auto-select can walk several
            // sessions, and a dialog per attempt buries the real message.
            notifyLoadUnsupportedOnce();
            return false;
        }
        StrategyRegistry.invalidateSession(sessionId);
        if (!stateMachine.transitionTo(SessionState.LOADING)) {
            LOG.warn("Cannot load session in state {0}", stateMachine.getState());
            return false;
        }
        // The load takes ownership of the session: a turn still marked in flight
        // for its previous view must not block later transcript exports.
        clearTurnState();
        // Prefer the cached cwd; fall back to the last known project dir, then
        // to the single open project. Gemini's session/load REQUIRES a cwd
        // string — omitting it makes the server reject the request with
        // invalid_type (JSON-RPC "Internal error"). Harnesses that implement
        // session/list accept load without cwd (SessionRpcClient omits a null).
        String workingCwd = resolveWorkingCwd(sessionId, true);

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
            events.sessionError(NbBundle.getMessage(SessionManager.class,
                    "ERR_LoadSessionNoCwd", sessionId));
            return false;
        }

        if (workingCwd != null) {
            this.lastProjectDir = workingCwd;
        }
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
                            notifySessionLoaded(sessionId,
                                    outcome == null ? null : outcome.options(), isStartup,
                                    outcome != null && outcome.configOptionsOnWire());

                            if (manualReconnectPending) {
                                manualReconnectPending = false;
                                sendAssistantPrompt(sessionId, NbBundle.getMessage(SessionManager.class,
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
                                events.sessionError(NbBundle.getMessage(SessionManager.class, "ERR_LoadSessionFailed",
                                        rootMessage(ex)));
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
            events.sessionError(NbBundle.getMessage(SessionManager.class, "ERR_LoadSessionFailed", rootMessage(ex)));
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
            Session updated = new Session(s.id(), newTitle, s.cwd(), s.directory(),
                    s.parentID(), s.updatedAt(), s.mcpServers(), s.configOptions(),
                    s.models(), s.modes());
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
        String title = NbBundle.getMessage(SessionManager.class, "LBL_ForkTitle", parentTitle);
        String directory = cwd != null ? cwd : parent != null ? parent.effectiveDirectory() : null;
        Session reported = null;
        try {
            reported = MAPPER.treeToValue(response, Session.class);
        } catch (Exception e) {
            LOG.fine("Fork response is not a session: {0}", ExceptionUtils.getMessage(e));
        }
        Session forked = new Session(forkedId, title, directory, directory, parentId,
                reported != null ? reported.updatedAt() : null,
                reported != null ? reported.mcpServers() : null,
                reported != null ? reported.configOptions() : null,
                reported != null ? reported.models() : null,
                reported != null ? reported.modes() : null);
        cacheManager.addLocallyCreated(forked, agentName());
        metadata.update(forkedId, m -> new SessionMetadata(title, m.usage(), m.hidden(), directory));
    }

    /** Cached working directory for a session, falling back to the last project dir. */
    private String cachedSessionCwd(String sessionId) {
        return cacheManager.getCachedSessions().stream()
                .filter(s -> s.id().equals(sessionId))
                .findFirst()
                .map(s -> s.cwd() != null ? s.cwd() : s.directory())
                .orElse(lastProjectDir);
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
                Session moved = new Session(cached.id(), cached.title(), directory, directory,
                        cached.parentID(), cached.updatedAt(), cached.mcpServers(),
                        cached.configOptions(), cached.models(), cached.modes());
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
        forgetLoadedSession(sessionId);
        metadata.clearLastViewedSessionIdIfMatches(sessionId);
        boolean wasCurrent = sessionId.equals(currentSessionId);
        if (wasCurrent) {
            closeSession();
        } else {
            events.sessionEvicted(sessionId);
        }
        StrategyRegistry.invalidateSession(sessionId);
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
        if (closedDir.equals(lastProjectDir)) {
            closeSession();
        }
        // Refresh the session list — it only shows sessions for open projects,
        // so sessions for the closed project will disappear from the dropdown.
        projectRefreshTask.schedule();
        // Reset lastProjectDir when no more open projects remain, preventing
        // stale path matches from a prior session that was never set via a project.
        ProjectQuery projectQuery = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] remaining = projectQuery == null ? new Project[0] : projectQuery.getAllOpenProjects();
        if (remaining == null || remaining.length == 0
                || (remaining.length == 1 && remaining[0] != null
                && ProjectPaths.nativePath(remaining[0]).equals(closedDir))) {
            lastProjectDir = "";
            if (remaining == null || remaining.length == 0) {
                events.allProjectsClosed();
            }
        }
    }

    private CompletableFuture<JsonNode> sendAssistantPrompt(String sessionId, String text, String label) {
        boolean internalTurnStarted = startInternalTurn(sessionId);
        events.internalMessageSent(sessionId);

        Map<String, Object> textBlock = new HashMap<>();
        textBlock.put("type", "text");
        textBlock.put("text", text);
        textBlock.put("annotations", Map.of("audience", List.of("assistant")));

        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        params.put("prompt", List.of(textBlock));

        return processManager.sendRequest("session/prompt", params)
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to send {0}: {1}", label, ExceptionUtils.getRootCauseMessage(ex));
                        events.sessionError(NbBundle.getMessage(SessionManager.class, "ERR_SendFailed",
                                label, ExceptionUtils.getRootCauseMessage(ex)));
                    }
                    if (internalTurnStarted) {
                        endInternalTurn(sessionId);
                    }
                    events.internalMessageDone(sessionId);
                });
    }

    @Override
    public void closeSession() {
        String sessionId = this.currentSessionId;
        clearTurnState();

        // The id is nulled UNCONDITIONALLY: a close must always drop it.
        // Drop the stale project-dir fallback so that
        // getCurrentSessionDirectory() no longer reports the closed
        // session's directory (e.g. to auto-backup or context capture).
        this.currentSessionId = null;
        this.lastProjectDir = null;
        TempImageDir.setContext(agentName(), null);

        if (stateMachine.transitionTo(SessionState.IDLE)) {
            events.sessionLoading(false);
        }

        if (sessionId != null) {
            StrategyRegistry.invalidateSession(sessionId);
            events.sessionEvicted(sessionId);
        }
    }

    /** Resets prompt, session state, and session caches before a manual server restart. */
    public void resetForServerRestart() {
        abortTranscriptCapture(new IllegalStateException("the server was restarted"));
        clearLoadedSessionCaches();
        clearTurnState();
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

    /** The turn a Stop request belongs to; a newer turn must not inherit its deferred cancel. */
    record StopRequest(String sessionId, long epoch, long serverGeneration) {
    }

    @Override
    public void stopCurrentMessage() {
        StopRequest stop = markTurnStopping();
        if (stop == null) {
            return;
        }
        LOG.info("stopCurrentMessage: transitioning turn to STOPPING, scheduling 5s recovery");
        scheduleStopRecovery(stop);
        STOP_REQUEST_RP.post(() -> dispatchStop(stop));
    }

    /** Validates the request and dispatches the cancel off the EDT; package-private for tests. */
    void dispatchStop(StopRequest stop) {
        synchronized (turnAdmissionLock) {
            if (stop.epoch() != turnEpoch
                    || !stop.sessionId().equals(turnSessionId)
                    || turnStateMachine.getState() != TurnState.STOPPING
                    || processManager.serverGeneration() != stop.serverGeneration()) {
                return;
            }
            try {
                // Queued under the lock so a prompt cannot start between the epoch check
                // and the session-scoped cancel. ProcessManager only enqueues the write.
                processManager.stopMessage(stop.sessionId());
            } catch (Exception e) {
                LOG.warn("Failed to send cancel for {0}: {1}",
                        stop.sessionId(), ExceptionUtils.getMessage(e), e);
            }
        }
    }

    /** Package-private for the stale-request test. */
    StopRequest markTurnStopping() {
        synchronized (turnAdmissionLock) {
            String sessionId = turnSessionId;
            if (sessionId == null || !sessionId.equals(currentSessionId)
                    || stateMachine.getState() != SessionState.STREAMING
                    || !turnStateMachine.transitionToIf(TurnState.RUNNING, TurnState.STOPPING)) {
                return null;
            }
            return new StopRequest(sessionId, turnEpoch, processManager.serverGeneration());
        }
    }

    private void scheduleStopRecovery(StopRequest stop) {
        STOP_RECOVERY_RP.post(() -> expireStop(stop), 5000);
    }

    /**
     * Clears only the turn being stopped. The capture admission marker stays: an unanswered
     * prompt is still live, and a transcript capture would cancel it server-side.
     */
    void expireStop(StopRequest stop) {
        synchronized (turnAdmissionLock) {
            if (stop.epoch() != turnEpoch
                    || !stop.sessionId().equals(turnSessionId)
                    || !turnStateMachine.transitionToIf(TurnState.STOPPING, TurnState.IDLE)) {
                return;
            }
            turnSessionId = null;
            LOG.info("Stop safety timeout fired: cleared turn for {0}", stop.sessionId());
        }
    }

    private void clearTurnState() {
        synchronized (turnAdmissionLock) {
            turnInFlight = false;
            turnSessionId = null;
            if (turnStateMachine.getState() != TurnState.IDLE) {
                turnStateMachine.transitionTo(TurnState.IDLE);
            }
        }
    }


    @Override
    public void onTurnStarted() {
        onTurnStarted(currentSessionId);
    }

    @Override
    public void onTurnStarted(String sessionId) {
        String sid = sessionId != null ? sessionId : currentSessionId;
        if (sid == null) {
            return;
        }
        synchronized (turnAdmissionLock) {
            abortTranscriptCapture(new IllegalStateException("a user turn started"));
            turnInFlight = true;
            startTurnLocked(sid);
        }
    }

    private void startTurnLocked(String sessionId) {
        TurnState state = turnStateMachine.getState();
        if (state != TurnState.IDLE && !sessionId.equals(turnSessionId)) {
            turnSessionId = null;
            turnStateMachine.transitionTo(TurnState.IDLE);
            state = TurnState.IDLE;
        }
        if (state == TurnState.IDLE) {
            turnEpoch++;
            turnSessionId = sessionId;
            turnStateMachine.transitionTo(TurnState.RUNNING);
        } else if (state == TurnState.STOPPING) {
            turnEpoch++;
            turnStateMachine.transitionTo(TurnState.RUNNING);
        }
    }

    private boolean startInternalTurn(String sessionId) {
        synchronized (turnAdmissionLock) {
            if (sessionId == null) {
                return false;
            }
            TurnState state = turnStateMachine.getState();
            if (state != TurnState.IDLE && !sessionId.equals(turnSessionId)) {
                turnSessionId = null;
                turnStateMachine.transitionTo(TurnState.IDLE);
                state = TurnState.IDLE;
            }
            if (state != TurnState.IDLE) {
                return false;
            }
            turnEpoch++;
            turnSessionId = sessionId;
            return turnStateMachine.transitionTo(TurnState.RUNNING);
        }
    }

    private void endInternalTurn(String sessionId) {
        synchronized (turnAdmissionLock) {
            if (turnInFlight || !Objects.equals(turnSessionId, sessionId)) {
                return;
            }
            turnSessionId = null;
            if (turnStateMachine.getState() != TurnState.IDLE) {
                turnStateMachine.transitionTo(TurnState.IDLE);
            }
        }
    }

    @Override
    public void onTurnEnded() {
        onTurnEnded(turnSessionId != null ? turnSessionId : currentSessionId);
    }

    @Override
    public void onTurnEnded(String sessionId) {
        synchronized (turnAdmissionLock) {
            if (turnSessionId == null) {
                turnInFlight = false;
                return;
            }
            if (sessionId != null && !sessionId.equals(turnSessionId)) {
                return;
            }
            turnInFlight = false;
            turnSessionId = null;
            if (turnStateMachine.getState() != TurnState.IDLE) {
                turnStateMachine.transitionTo(TurnState.IDLE);
            }
        }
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
                    lastSessionRejectedMcp,
                    tools.isDisabled(),
                    PluginSettings.isMcpServerEnabled()));
        } catch (Exception e) {
            LOG.warn("MCP status receipt failed for {0}: {1}", sessionId, ExceptionUtils.getMessage(e));
        }
    }

    private void notifySessionLoaded(String sessionId, List<SessionConfigOption> options,
                                     boolean isStartup, boolean configOptionsOnWire) {
        // A config response may omit the model row; do not replace a model the user
        // already selected with the catalog default.
        if (!modelBySession.containsKey(sessionId)) {
            List<SessionConfigOption> resolved = withBootstrapModel(
                    processManager.getCapabilities(), options);
            if (resolved != options) {
                // Select it now, before the user can send the first prompt: a loaded
                // Junie session rejects that prompt with -32002 until set_model runs.
                requestBootstrapModel(sessionId, processManager.getCapabilities());
            }
            options = resolved;
        }
        // Stamp what this response proved about the harness (set_config_option support,
        // model/agent dropdowns). Skipped when nothing was learned: a load that reported
        // neither options nor models/modes must not downgrade an earlier session/new stamp.
        if (options != null || configOptionsOnWire) {
            processManager.applySessionConfigCapabilities(options, configOptionsOnWire);
        }
        rememberSessionOptions(sessionId, options, configOptionsOnWire);
        // Remember the effective model for attribution. session/new, session/load
        // and set_config_option all funnel through here, and a harness may report
        // the model only as a config option (see getSessionModelId).
        String modelId = modelIdFromOptions(options);
        if (modelId != null) {
            modelBySession.put(sessionId, modelId);
        }
        metadata.setLastViewedSessionId(sessionId);
        events.sessionLoaded(sessionId, options, isStartup);
    }

    /** Sends the bootstrap model once per session; a failure leaves the prompt error visible. */
    private void requestBootstrapModel(String sessionId, Harness harness) {
        if (harness == null || isBlank(harness.bootstrapModelId())
                || !bootstrapModelRequested.add(sessionId)) {
            return;
        }
        rpcClient.setSessionModel(sessionId, harness.bootstrapModelId())
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        bootstrapModelRequested.remove(sessionId);
                        LOG.warn("Bootstrap model selection failed for {0}: {1}", sessionId,
                                ExceptionUtils.getMessage(ex));
                    }
                });
    }

    /**
     * Adds the catalog's bootstrap model as a synthetic option when a harness omits
     * its model option. Junie answers every prompt with
     * {@code -32002 model_not_available} until the client selects a model, and only
     * then sends its grouped {@code model} config option. The caller also sends
     * {@code session/set_model} for this row ({@code supportsSessionSetModel}), so a
     * loaded session can prompt immediately; the harness then publishes the
     * account's own model list, which replaces the row. Harnesses with no bootstrap
     * keep their options untouched.
     */
    static List<SessionConfigOption> withBootstrapModel(Harness harness,
                                                        List<SessionConfigOption> options) {
        if (harness == null || isBlank(harness.bootstrapModelId()) || hasModelOption(options)) {
            return options;
        }
        List<SessionConfigOption> merged = options == null
                ? new ArrayList<>() : new ArrayList<>(options);
        String model = harness.bootstrapModelId();
        String name = isBlank(harness.bootstrapModelName()) ? model : harness.bootstrapModelName();
        merged.add(0, new SessionConfigOption("model", "Model", "Select the AI model",
                "model", "select", model,
                List.of(new SessionConfigSelectOption(model, name, null))));
        return merged;
    }

    /** True when the options already declare a model row, by id, category or name. */
    private static boolean hasModelOption(List<SessionConfigOption> options) {
        if (options == null) {
            return false;
        }
        for (SessionConfigOption option : options) {
            if (option != null && ("model".equals(option.id()) || "model".equals(option.category())
                    || "Model".equalsIgnoreCase(option.name()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Executes a request function with automatic retry on InvalidParams errors
     * by disabling MCP server support and retrying once.
     *
     * @param reportRejection when true, a rejection arms the session-start receipt flag;
     *                        only session/new passes true. Load paths must not touch it:
     *                        a background export retry would otherwise stamp the flag for
     *                        an unrelated later session.
     */
    private <T> CompletableFuture<T> withMcpFallback(
            String operationName,
            Supplier<CompletableFuture<T>> requestFn,
            long startNanos,
            boolean reportRejection) {
        return requestFn.get().handle((res, ex) -> {
            if (ex == null) return CompletableFuture.completedFuture(res);
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            if (ex instanceof TimeoutException) {
                LOG.warn("{0} timed out after {1}ms", operationName, durationMs);
            } else {
                LOG.warn("{0} failed after {1}ms: {2}", operationName, durationMs, ExceptionUtils.getMessage(ex));
            }
            Throwable cause = (ex instanceof CompletionException) ? ex.getCause() : ex;
            if (isInvalidParamsError(cause) && !processManager.getToolExecutor().isDisabled()) {
                LOG.warn("{0} failed with Invalid Params, retrying without MCP", operationName);
                if (reportRejection) {
                    lastSessionRejectedMcp = true;
                }
                processManager.getToolExecutor().disable();
                return requestFn.get();
            }
            return CompletableFuture.<T>failedFuture(ex);
        }).thenCompose(f -> f);
    }

    /**
     * Retries {@code session/load} when OMP reports that its model catalogue has not
     * caught up with a stored session yet ({@code Could not restore model <id>}). The
     * catalogue is populated asynchronously after {@code initialize}, so the same load
     * succeeds seconds later; other harnesses never get this retry. Bounded by
     * {@link #modelRestoreRetryDelaysMs} (~10 s) so a genuinely deleted model still
     * reaches {@code onSessionLoadFailed} promptly. Nothing here runs on the EDT.
     */
    private <T> CompletableFuture<T> withModelRestoreRetry(
            String operationName, IntFunction<CompletableFuture<T>> requestFn, int attempt,
            long startNanos) {
        return withModelRestoreRetry(operationName, requestFn, attempt, startNanos,
                modelRestoreRetryDelaysMs, modelRestoreRetryBudgetMs);
    }

    /** Test hook: shrinks the model-restore retry budget so tests need not stall. */
    void setModelRestoreRetryBudgetForTest(long budgetMs) {
        modelRestoreRetryBudgetMs = budgetMs;
    }

    private <T> CompletableFuture<T> withModelRestoreRetry(
            String operationName, IntFunction<CompletableFuture<T>> requestFn, int attempt,
            long startNanos, long[] delaysMs, long budgetMs) {
        return requestFn.apply(attempt).handle((res, ex) -> {
            if (ex == null) {
                return CompletableFuture.completedFuture(res);
            }
            if (modelRestoreFailure(ex) == null
                    || !OMP_HARNESS_ID.equals(getHarnessId())
                    || attempt >= delaysMs.length) {
                return CompletableFuture.<T>failedFuture(ex);
            }
            long delayMs = delaysMs[attempt];
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            if (elapsedMs + delayMs > budgetMs) {
                return CompletableFuture.<T>failedFuture(ex);
            }
            LOG.fine("{0} failed because OMP''s model catalogue was still loading, "
                    + "retrying in {1}ms (retry {2} of {3}): {4}",
                    operationName, delayMs, attempt + 1, delaysMs.length,
                    ExceptionUtils.getMessage(ex));
            return retryAfter(delayMs,
                    () -> withModelRestoreRetry(operationName, requestFn, attempt + 1,
                            startNanos, delaysMs, budgetMs));
        }).thenCompose(f -> f);
    }

    /**
     * Retries a session call that failed while the harness was still starting.
     * A freshly started agent answers {@code session/list} and
     * {@code session/load} with a generic internal error until its own CLI/SDK,
     * plugin and skill activation has finished (opencode#57204); the identical
     * request succeeds seconds later. Only the startup window retries — once the
     * harness has opened a session, a failure is real and propagates unchanged.
     * The retry itself is bounded by {@link #startupRetryDelaysMs} and by the
     * {@link #HARNESS_STARTUP_WINDOW_MS} window opened at the handshake.
     */
    private <T> CompletableFuture<T> withStartupRetry(
            String operationName,
            Supplier<CompletableFuture<T>> requestFn,
            int attempt) {
        return requestFn.get().handle((res, ex) -> {
            if (ex == null) {
                return CompletableFuture.completedFuture(res);
            }
            if (!harnessStartupPending
                    || System.nanoTime() > harnessStartupDeadlineNanos
                    || attempt >= startupRetryDelaysMs.length
                    || !isStartupRetryable(ex)) {
                return CompletableFuture.<T>failedFuture(ex);
            }
            long delayMs = startupRetryDelaysMs[attempt];
            LOG.log(Level.INFO, "{0} failed while the harness was still starting, "
                    + "retrying in {1}ms (attempt {2}): {3}",
                    operationName, delayMs, attempt + 2, ExceptionUtils.getMessage(ex));
            return retryAfter(delayMs,
                    () -> withStartupRetry(operationName, requestFn, attempt + 1));
        }).thenCompose(f -> f);
    }

    /** Runs {@code next} on the timer processor after {@code delayMs}, off the shared default pool. */
    private <T> CompletableFuture<T> retryAfter(long delayMs, Supplier<CompletableFuture<T>> next) {
        CompletableFuture<T> result = new CompletableFuture<>();
        TIMER_RP.post(() -> {
            try {
                next.get().whenComplete((value, ex) -> {
                    if (ex != null) {
                        result.completeExceptionally(ex);
                    } else {
                        result.complete(value);
                    }
                });
            } catch (Throwable ex) {
                result.completeExceptionally(ex);
            }
        }, AgentUtils.clampMillis(delayMs));
        return result;
    }

    /**
     * True for the failures a harness emits before it can serve sessions: a
     * generic internal error, or the connection dropping while the process is
     * still booting. A missing method ({@code -32601}) and invalid params are
     * permanent answers and are never retried.
     */
    private static boolean isStartupRetryable(Throwable ex) {
        // A stored session whose saved model is gone fails identically on every
        // attempt; the OMP-only model-restore retry above owns that case, and
        // retrying it here too would only delay telling the user why.
        if (modelRestoreFailure(ex) != null) {
            return false;
        }
        // A lost turn is settled or discarded by the user, never by waiting:
        // the read-only attach is the recovery this retry would otherwise delay.
        if (isLostTurn(ex)) {
            return false;
        }
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof AcpRpcException rpc) {
                return rpc.code() == AcpRpcException.INTERNAL_ERROR;
            }
            if (cause instanceof IOException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /** True when the harness rejected the call because a session's saved model no longer resolves. */
    private static boolean isUnrestorableModel(RpcFailure failure) {
        String details = failure.dataField("details");
        return details != null && details.startsWith("Could not restore model");
    }

    /**
     * The model-restore failure when {@code ex} wraps one, else {@code null}. Single
     * predicate shared by both retry paths, so a wrapped answer cannot slip between
     * the startup retry's manual cause-walk and this path's {@code RpcFailure.find}.
     */
    private static RpcFailure modelRestoreFailure(Throwable ex) {
        RpcFailure failure = RpcFailure.find(ex);
        return failure != null && isUnrestorableModel(failure) ? failure : null;
    }

    /**
     * True when Hermes' gateway answered {@code -32603 with data.details=unknown_execution}:
     * the session holds a turn lost when the gateway restarted, so every session mutation
     * (including the editor-MCP binding of an attach) is refused until it is discarded.
     */
    private static boolean isLostTurn(Throwable ex) {
        RpcFailure failure = RpcFailure.find(ex);
        return failure != null && "unknown_execution".equals(failure.dataField("details"));
    }

    /**
     * Unwrap the cause chain and return the root error message, appending the
     * harness's {@code error.data.details} (or its textual {@code error.data}) when it
     * sent one — a generic "Internal error" alone hides the actual cause, such as an
     * unstorable model or goose's missing provider key.
     */
    static String rootMessage(Throwable ex) {
        Throwable cause = ex;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String msg = ExceptionUtils.getMessage(cause);
        if (msg == null) {
            msg = ExceptionUtils.getMessage(ex);
        }
        if (cause instanceof RpcFailure failure) {
            String details = failure.serverDetail();
            if (details != null && (msg == null || !msg.contains(details))) {
                return msg == null ? details : msg + ": " + details;
            }
        }
        return msg;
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
        events.sessionError(NbBundle.getMessage(SessionManager.class, "ERR_LoadSessionUnsupported"));
    }

    /** True when the cause chain contains a JSON-RPC "Method not found" error. */
    private static boolean isMethodNotFound(Throwable ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof AcpRpcException acpRpcException) {
                if (acpRpcException.isMethodNotFound()) {
                    return true;
                }
            }
            cause = cause.getCause();
        }
        return false;
    }

    private boolean isInvalidParamsError(Throwable t) {
        if (t == null) {
            return false;
        }
        String msg = ExceptionUtils.getMessage(t);
        return msg != null && msg.contains("Invalid params");
    }
}
