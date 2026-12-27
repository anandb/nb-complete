package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;

import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.ConfigOptionConverter;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.support.ExtraMcpServers;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.support.TempImageDir;

/**
 * Creates sessions: the {@code session/new} RPC round-trip ({@link #createSession})
 * and the UI-facing new-session flow ({@link #createNewSession}) that adopts the
 * created session as current, notifies loaded options, publishes MCP status, and
 * sends the preamble. Extracted from {@code SessionManager}, which keeps the load
 * path and delegates creation here.
 */
final class SessionCreator {

    private static final Logger LOG = Logger.from(SessionCreator.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private final ProcessManager processManager;
    private final SessionRpcClient rpcClient;
    private final SessionRetryCoordinator retryCoordinator;
    private final SessionCacheManager cacheManager;
    private final LoadedSessionRegistry loadedSessions;
    private final SessionMetadataStore metadata;
    private final SessionEventBus events;
    private final SessionStateMachine stateMachine;
    private final TurnLifecycleController turnLifecycle;
    private final SessionOptionsCoordinator sessionOptions;
    private final PreambleSender preambleSender;
    private final AtomicInteger explicitSessionOps;
    private final Function<String, CompletableFuture<Void>> prepareServerBind;
    private final Consumer<String> currentSessionSetter;
    private final BooleanSupplier tracksSessionsLocally;
    private final Supplier<String> agentName;

    SessionCreator(ProcessManager processManager,
                   SessionRpcClient rpcClient,
                   SessionRetryCoordinator retryCoordinator,
                   SessionCacheManager cacheManager,
                   LoadedSessionRegistry loadedSessions,
                   SessionMetadataStore metadata,
                   SessionEventBus events,
                   SessionStateMachine stateMachine,
                   TurnLifecycleController turnLifecycle,
                   SessionOptionsCoordinator sessionOptions,
                   PreambleSender preambleSender,
                   AtomicInteger explicitSessionOps,
                   Function<String, CompletableFuture<Void>> prepareServerBind,
                   Consumer<String> currentSessionSetter,
                   BooleanSupplier tracksSessionsLocally,
                   Supplier<String> agentName) {
        this.processManager = processManager;
        this.rpcClient = rpcClient;
        this.retryCoordinator = retryCoordinator;
        this.cacheManager = cacheManager;
        this.loadedSessions = loadedSessions;
        this.metadata = metadata;
        this.events = events;
        this.stateMachine = stateMachine;
        this.turnLifecycle = turnLifecycle;
        this.sessionOptions = sessionOptions;
        this.preambleSender = preambleSender;
        this.explicitSessionOps = explicitSessionOps;
        this.prepareServerBind = prepareServerBind;
        this.currentSessionSetter = currentSessionSetter;
        this.tracksSessionsLocally = tracksSessionsLocally;
        this.agentName = agentName;
    }

    CompletableFuture<Session> createSession(String cwd) {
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
        CompletableFuture<Void> prepared = prepareServerBind.apply(finalCwd);
        return prepared
                // Gate on the ACP server's readiness: MCP's waitForReady() returns
                // immediately when the embedded MCP server is disabled, which let
                // session/new race ahead of process startup ("Server not started").
                .thenCompose(v -> processManager.whenReady())
                .thenCompose(v -> processManager.getToolExecutor().waitForReady())
                // CHECKSTYLE:SUPPRESS: NoCompletableFutureOrTimeout — startup readiness cap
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
                        if (tracksSessionsLocally.getAsBoolean()) {
                            cacheManager.addLocallyCreated(s, agentName.get());
                        }
                        return s;
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    void createNewSession(String explicitCwd) {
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
                        currentSessionSetter.accept(session.id());
                        Logger.setSession(session.id(), session.title());
                        TempImageDir.setContext(agentName.get(), session.id());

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
}
