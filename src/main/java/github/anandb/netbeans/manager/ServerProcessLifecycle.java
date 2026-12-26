package github.anandb.netbeans.manager;

import static org.openide.util.NbBundle.getMessage;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.lang3.exception.ExceptionUtils;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.io.File;
import java.io.IOException;

import org.apache.commons.exec.CommandLine;
import org.openide.util.NbPreferences;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.contract.RpcFailure;
import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.ProcessTerminator;
import github.anandb.netbeans.support.InterjectSupport;
import github.anandb.netbeans.support.SteerEchoes;
import github.anandb.netbeans.support.KiroSteerRequest;
import github.anandb.netbeans.support.WhisperRequest;
import github.anandb.netbeans.model.AcpProtocolVersion;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.McpAuthMode;

/**
 * Extracted server lifecycle methods from ProcessManager.
 * Manages start, stop, restart, and protocol initialization of the ACP server process.
 */
class ServerProcessLifecycle {
    private static final Logger LOG = Logger.from(ServerProcessLifecycle.class);

    /** Kiro's account-level notice channel (rate limits, quota pauses). */
    private static final String KIRO_SYSTEM_NOTIFY = "_kiro/system/notify";

    /** Delayed initialize handshake; a named processor keeps it off the shared default pool. */
    private static final RequestProcessor STARTUP_RP = new RequestProcessor("ACP-Startup", 1);

    private final AtomicReference<AcpProtocolClient> rpcClient;
    private final ToolExecutor toolExecutor;
    private final Runnable onReady;
    private final Consumer<SessionUpdate> onNotify;
    private final AcpV2UpdateProjector v2Projector;
    private final Runnable onDisconnection;
    private final Consumer<String> onConnectionError;
    private final RequestHandler onReadTextFile;
    private final RequestHandler onWriteTextFile;
    private final RequestHandler onRequestPermission;
    private final RequestHandler onCreateElicitation;

    private volatile Process serverProcess;

    /**
     * Bumped for every server process this lifecycle starts. Sessions loaded by a
     * previous process are unknown to the new one, so callers compare this before
     * cancelling/closing a session ahead of a load.
     */
    private final AtomicLong generation = new AtomicLong();

    /** Working directory the server process is bound to ({@code null} = inherited IDE directory). */
    private volatile File spawnWorkDir;
    private volatile CompletableFuture<Void> readyFuture = new CompletableFuture<>();
    private volatile boolean isClosing = false;
    private volatile boolean serverStarted = false;

    /** Resolved harness with capability flags. */
    private volatile Harness capabilities = HarnessCatalog.UNKNOWN;

    /** ACP version selected for the current server generation. */
    private volatile AcpProtocolVersion protocolVersion = AcpProtocolVersion.V1;

    /**
     * Harness resolved at spawn time for the current server generation. The delayed
     * {@code initialize} handshake gates vendor {@code _meta} opt-ins on this snapshot,
     * not on the live preference, which may flip during the spawn grace.
     */
    private volatile Harness launchedHarness = HarnessCatalog.UNKNOWN;

    /**
     * Whether this agent advertised {@code sessionCapabilities.close} in the
     * {@code initialize} response. Per connection, not part of the static
     * catalog: ACP forbids calling {@code session/close} on an agent that did
     * not advertise it, so every close is gated on this.
     */
    private volatile boolean sessionCloseSupported;

    /**
     * Whether this agent advertised {@code sessionCapabilities.delete}. Like {@code close},
     * it is per connection, so a delete is gated on the handshake rather than the catalog.
     */
    private volatile boolean sessionDeleteSupported;

    /** Whether this agent advertised {@code sessionCapabilities.fork}, per connection. */
    private volatile boolean sessionForkSupported;

    /** Whether this agent advertised {@code sessionCapabilities.resume}, per connection. */
    private volatile boolean sessionResumeSupported;

    /**
     * Set when a {@code session/load} request fails with JSON-RPC
     * {@code -32601}. Some agents advertise {@code loadSession} but do not
     * implement the method; the flag is per server process and stops the client
     * from clearing and re-issuing a load it knows cannot succeed.
     */
    private volatile boolean sessionLoadUnsupported;

    /** Whether the agent advertised {@code promptCapabilities.embeddedContext}. */
    private volatile boolean embeddedContextSupported;

    /** Whether the agent advertised {@code promptCapabilities.image}. */
    private volatile boolean imageSupported;

    /** Whether the agent advertised {@code promptCapabilities.audio}. */
    private volatile boolean audioSupported;

    /** Whether the agent advertised {@code mcpCapabilities.http}. */
    private volatile boolean mcpHttpSupported;

    /** Whether the agent advertised {@code mcpCapabilities.sse}. */
    private volatile boolean mcpSseSupported;

    /** Whether the agent advertised standard client-provided {@code systemPrompt} support. */
    private volatile boolean systemPromptSupported;

    /** Whether the agent advertised Antigravity's {@code _meta.antigravity.systemPrompt.append}. */
    private volatile boolean antigravitySystemPromptSupported;

    /**
     * Whether this agent advertised the {@code _session/steering} extension at
     * {@code _meta.steering.supported} in the {@code initialize} response. Per connection,
     * like {@code sessionCapabilities.close}: it decides whether a mid-turn message is
     * injected into the running turn instead of being queued.
     */
    private volatile boolean sessionSteeringSupported;

    /**
     * Whether Dirac advertised {@code dev.dirac/whisper} at
     * {@code agentCapabilities._meta} in the {@code initialize} response. Per connection:
     * older builds ignore the notification, so mid-turn input queues until it is advertised.
     */
    private volatile boolean whisperSteeringSupported;
    private volatile boolean kiroSteerSupported;

    /** Listener fired once the harness is resolved after the initialize handshake. */
    private volatile Consumer<Harness> harnessListener;

    /** Hook run whenever {@link #stopServer()} tears down the active server process. */
    private volatile Runnable onServerStop;
    private RequestProcessor reconnectRP;
    private RequestProcessor.Task reconnectTask;

    /**
     * Wait between the process spawn and the first ACP write. A harness that boots
     * its own runtime may need seconds before its stdin is attached; the reader is
     * already running, so only the handshake is deferred. A negative value follows
     * the user-configured {@link PluginSettings#getProcessWarmupSeconds()}; the test
     * hook overrides it so a unit test need not wait five seconds.
     */
    private volatile long startupGraceMs = -1L;

    ServerProcessLifecycle(AtomicReference<AcpProtocolClient> rpcClient,
                           ToolExecutor toolExecutor,
                           Runnable onReady,
                           Consumer<SessionUpdate> onNotify,
                           Runnable onDisconnection,
                            Consumer<String> onConnectionError,
                            RequestHandler onReadTextFile,
                            RequestHandler onWriteTextFile,
                            RequestHandler onRequestPermission,
                            RequestHandler onCreateElicitation) {
        this.rpcClient = rpcClient;
        this.toolExecutor = toolExecutor;
        this.onReady = onReady;
        this.onNotify = onNotify;
        this.v2Projector = new AcpV2UpdateProjector(onNotify);
        this.onDisconnection = onDisconnection;
        this.onConnectionError = onConnectionError;
        this.onReadTextFile = onReadTextFile;
        this.onWriteTextFile = onWriteTextFile;
        this.onRequestPermission = onRequestPermission;
        this.onCreateElicitation = onCreateElicitation;
    }

    /** Registers a hook invoked every time {@link #stopServer()} runs. */
    void setOnServerStop(Runnable onServerStop) {
        this.onServerStop = onServerStop;
    }

    /** Returns the resolved harness with capability flags. */
    Harness getCapabilities() {
        return capabilities;
    }

    /** True when this connection negotiated ACP v2. */
    boolean isAcpV2() {
        return protocolVersion.isV2();
    }

    void expectV2LocalUserEcho(String sessionId) {
        v2Projector.expectLocalUserEcho(sessionId);
    }

    void recordV2PromptAck(String sessionId, JsonNode result) {
        v2Projector.recordPromptAck(sessionId, result);
    }

    void cancelV2PromptExpectation(String sessionId) {
        v2Projector.cancelLocalEchoExpectation(sessionId);
    }

    /** Whether the agent advertised {@code sessionCapabilities.close}. */
    boolean isSessionCloseSupported() {
        return sessionCloseSupported;
    }

    /** Whether the agent advertised the {@code _session/steering} extension
     *  ({@code _meta.steering.supported}). */
    boolean isSessionSteeringSupported() {
        return sessionSteeringSupported;
    }

    /** Whether the agent advertised Dirac's {@code dev.dirac/whisper} guidance notification. */
    boolean isWhisperSteeringSupported() {
        return whisperSteeringSupported;
    }

    boolean isKiroSteerSupported() {
        return kiroSteerSupported;
    }

    /** Whether the agent advertised {@code sessionCapabilities.delete}. */
    boolean isSessionDeleteSupported() {
        return sessionDeleteSupported;
    }

    /** Whether the agent advertised {@code sessionCapabilities.fork}. */
    boolean isSessionForkSupported() {
        return sessionForkSupported;
    }

    /** Whether the agent advertised {@code sessionCapabilities.resume}. */
    boolean isSessionResumeSupported() {
        return sessionResumeSupported;
    }

    /** True once {@code session/load} was rejected as an unknown method. */
    boolean isSessionLoadUnsupported() {
        return sessionLoadUnsupported;
    }

    /** Marks {@code session/load} unsupported for this server process. */
    void markSessionLoadUnsupported() {
        sessionLoadUnsupported = true;
    }

    /** Whether the agent advertised {@code promptCapabilities.embeddedContext}. */
    boolean isEmbeddedContextSupported() {
        return embeddedContextSupported;
    }

    /** Whether the agent advertised {@code promptCapabilities.image}. */
    boolean isImageSupported() {
        return imageSupported;
    }

    /** Whether the agent advertised {@code promptCapabilities.audio}. */
    boolean isAudioSupported() {
        return audioSupported;
    }

    /** Whether the agent advertised {@code mcpCapabilities.http}. */
    boolean isMcpHttpSupported() {
        return mcpHttpSupported;
    }

    /** Whether the agent advertised {@code mcpCapabilities.sse}. */
    boolean isMcpSseSupported() {
        return mcpSseSupported;
    }

    /** Whether the agent advertised standard client-provided {@code systemPrompt} support. */
    boolean isStandardSystemPromptSupported() {
        return systemPromptSupported;
    }

    /** Whether the agent advertised Antigravity's {@code _meta.antigravity.systemPrompt.append}. */
    boolean isAntigravitySystemPromptSupported() {
        return antigravitySystemPromptSupported;
    }

    /** Whether the agent advertised any client-provided {@code systemPrompt} transport. */
    boolean isSystemPromptSupported() {
        return systemPromptSupported || antigravitySystemPromptSupported;
    }

    /** Generation of the current (or most recent) server process; 0 before the first start. */
    long generation() {
        return generation.get();
    }

    /** Registers a listener fired (on the initialize completion thread) when the
     *  harness is resolved from stored preferences. */
    void setHarnessListener(Consumer<Harness> listener) {
        this.harnessListener = listener;
    }

    synchronized void ensureStarted() {
        if (!serverStarted) {
            serverStarted = true;
            startServer();
        }
    }

    /**
     * Ensures the server serves sessions from {@code workDir}: starts it bound
     * to the directory, restarts it when bound to a different one (one ACP
     * process serves one working directory for its whole life), and does
     * nothing when already bound to it.
     *
     * <p>A {@code null} or missing directory leaves a live server's binding
     * untouched — there is nothing to rebind to. When no server is running it
     * clears any previous binding, so the next process starts unbound instead
     * of inheriting a directory that no longer exists on disk.</p>
     *
     * <p>Rebinding restarts the process, which terminates every session the
     * current process serves: switching a session to another project ends the
     * previous project's in-flight turns by construction.</p>
     *
     * <p>The whole binding is gated by the experimental
     * {@code projectSwitchRestart.enabled} setting. While disabled the server is
     * started without a working directory and a live server keeps whatever
     * binding it has — exactly the behaviour before cwd binding was added.</p>
     */
    synchronized void ensureStartedIn(File workDir) {
        boolean bindCwd = PluginSettings.isProjectSwitchRestartEnabled();
        File target = bindCwd && workDir != null && workDir.isDirectory()
                ? workDir.getAbsoluteFile() : null;
        if (serverProcess != null && serverProcess.isAlive()) {
            if (shouldRebind(target, spawnWorkDir)) {
                LOG.warn("ACP server bound to {0}; restarting to serve {1}", spawnWorkDir, target);
                spawnWorkDir = target;
                restartServer();
            } else if (bindCwd && target != null && !sameDirectory(target, spawnWorkDir)) {
                LOG.fine("Project-switch rebind disabled; keeping ACP server bound to {0} (requested {1})",
                        spawnWorkDir, target);
            }
            return;
        }
        // Always assign: keeping a deleted directory here makes every later
        // ProcessBuilder.start() fail with "No such file or directory". When the
        // feature is off this also clears any binding left from an earlier run.
        spawnWorkDir = target;
        ensureStarted();
    }

    /**
     * Working directory to spawn the server in, or {@code null} to inherit the
     * IDE's. Gated by the experimental setting so a binding left over from when
     * the feature was enabled is not reused after the user turns it off
     * (v1.27.0 behaviour: the server starts unbound).
     */
    File spawnDirectory() {
        return PluginSettings.isProjectSwitchRestartEnabled() ? spawnWorkDir : null;
    }

    /**
     * True when a live server must be restarted to serve {@code target}: the
     * directories differ and the experimental project-switch rebind setting is
     * enabled. Kept as a pure decision so the gate is testable without a process.
     */
    static boolean shouldRebind(File target, File current) {
        return target != null && !sameDirectory(target, current)
                && PluginSettings.isProjectSwitchRestartEnabled();
    }

    /**
     * Absolute-path equality that also resolves symlinks and {@code ..}, so a
     * project reachable through two paths does not trigger a pointless restart.
     * The stored spawn directory stays as given; only the comparison is canonical.
     */
    static boolean sameDirectory(File a, File b) {
        if (a == null || b == null) {
            return a == b;
        }
        try {
            return a.getCanonicalFile().equals(b.getCanonicalFile());
        } catch (IOException ex) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }

    synchronized void startServer() {
        if (isClosing || (serverProcess != null && serverProcess.isAlive())) {
            return;
        }

        // Cancel any pending reconnect task
        if (reconnectTask != null) {
            reconnectTask.cancel();
            reconnectTask = null;
        }
        if (reconnectRP == null) {
            reconnectRP = new RequestProcessor("ACP-Reconnect", 1, true);
        }
        isClosing = false;
        // A new process has no loaded sessions: invalidate the previous generation.
        generation.incrementAndGet();
        // Interject support is probed per process; a new build may differ.
        InterjectSupport.reset();
        if (readyFuture == null || readyFuture.isDone()) {
            readyFuture = new CompletableFuture<>();
        }

        // The embedded MCP server advertises and enforces the auth mode the
        // configured harness can carry (none, URL query, or Bearer). Must be set
        // BEFORE the MCP server starts so there is no wrong-mode window.
        toolExecutor.setMcpAuthMode(mcpAuthMode());
        toolExecutor.start();

        LOG.info("Starting ACP server...");
        try {
            String args = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR).get("processArguments", "acp");

            // Wrap with WSL on Windows when available; otherwise launch natively.
            List<String> cmdStrings;
            if (BinaryResolver.isWslAvailable()) {
                // Tokenize once (no shell interpolation); buildWslArgs passes
                // the tokens as separate argv to a fixed 'exec "$0" "$@"' script
                // so user arguments cannot inject shell commands.
                String[] tokens = BinaryResolver.tokenizeArgs(args);
                cmdStrings = List.of(BinaryResolver.buildWslArgs(tokens));
                LOG.info("Executing via WSL: {0}", String.join(" ", cmdStrings));
            } else {
                String executable = BinaryResolver.resolveExecutablePath();
                CommandLine cmd = new CommandLine(executable);
                cmd.addArguments(args, true);
                cmdStrings = Arrays.asList(cmd.toStrings());
                LOG.info("Executing: {0}", cmd);
            }

            ProcessBuilder pb = new ProcessBuilder(cmdStrings);
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);

            Map<String, String> env = pb.environment();
            System.getenv().forEach(env::putIfAbsent);
            // OpenHands prints its ASCII banner to stdout before the ACP stream; the
            // streaming JSON parser cannot skip that leading text. Pin the documented
            // switch so the handshake starts on a clean pipe.
            if (configuredHarness() == HarnessCatalog.OPENHANDS) {
                env.put("OPENHANDS_SUPPRESS_BANNER", "1");
            }

            // The process is bound to one working directory for its whole life:
            // harnesses that resolve paths relative to their cwd (e.g. a
            // container workspace derived from it) need it fixed before the
            // process starts. The directory is the project the user picked for
            // a session (set by ensureStartedIn); there is no pre-session
            // guess. Before the first session the server inherits the IDE dir.
            File bindDir = spawnDirectory();
            if (bindDir != null) {
                pb.directory(bindDir);
                LOG.info("ACP server working directory: {0}", bindDir);
            } else {
                LOG.fine("ACP server inherits IDE working directory (cwd binding disabled or unbound)");
            }

            this.serverProcess = pb.start();

            // Seed the harness name from preferences so the wire log is named
            // correctly from the first write, before the initialize response
            // carries the full agentInfo.
            AcpSessionInfo.getInstance().setHarnessInfo(
                    BinaryResolver.resolveBinaryName(), null);
            // A restart may land on a different harness, which must not inherit
            // the previous one's advertised capabilities.
            sessionCloseSupported = false;
            sessionDeleteSupported = false;
            sessionForkSupported = false;
            sessionResumeSupported = false;
            sessionLoadUnsupported = false;
            embeddedContextSupported = false;
            imageSupported = false;
            audioSupported = false;
            mcpHttpSupported = false;
            mcpSseSupported = false;
            systemPromptSupported = false;
            antigravitySystemPromptSupported = false;
            sessionSteeringSupported = false;
            whisperSteeringSupported = false;
            kiroSteerSupported = false;
            // Register handlers below with this connection's version, not the
            // previous connection's: initializeProtocol sets the same value
            // again, but only after registration has already happened.
            launchedHarness = configuredHarness();
            protocolVersion = launchedHarness.protocolVersion();

            AcpProtocolClient client = new AcpProtocolClient(serverProcess);
            this.rpcClient.set(client);
            client.start();
            client.setDisconnectionHandler(onDisconnection);
            client.setConnectionErrorHandler(t -> {
                // Write failures (broken pipe) should also trigger reconnection.
                // The reader thread may be stuck on blocking I/O and not detect
                // the server death promptly. Guard with isClosing to avoid
                // reconnection during intentional shutdown.
                if (!isClosing) {
                    LOG.warn("Connection error detected, triggering reconnection: {0}", ExceptionUtils.getMessage(t));
                    if (onConnectionError != null) {
                        onConnectionError.accept(ExceptionUtils.getMessage(t));
                    }
                    onDisconnection.run();
                }
            });

            registerClientRequestHandlers(client, protocolVersion, onReadTextFile, onWriteTextFile,
                    onRequestPermission, onCreateElicitation);

            // Listen for session updates
            client.onNotification("session/update", params -> {
                if (protocolVersion.isV2()) {
                    v2Projector.handle(params);
                    return;
                }
                SessionUpdate update = SessionUpdateDecoder.decode(params);
                if (update != null) {
                    onNotify.accept(update);
                }
            });

            // Goose's parallel custom channel; enabled by the initialize _meta opt-in.
            client.onNotification("_goose/unstable/session/update", params -> {
                SessionUpdate update = SessionUpdateDecoder.decodeCustom(params);
                if (update != null) {
                    onNotify.accept(update);
                }
            });

            // Grok Build never sends a standard usage_update; per-turn usage arrives
            // in _x.ai/session_notification turn_completed frames (and the prompt result _meta).
            client.onNotification("_x.ai/session_notification", GrokUsageCapture::onNotification);

            // Dirac confirms an accepted whisper here (queued, then sent). Log at FINE and
            // surface a session-scoped status notice so the user sees that guidance landed.
            client.onNotification(WhisperRequest.STATUS_METHOD, params -> {
                LOG.fine("Dirac steering status {0} for session {1}",
                        new Object[]{params.path("status").asText(""), params.path("sessionId").asText("")});
                SessionUpdate statusUpdate = decodeDiracSteeringStatus(params);
                if (statusUpdate != null) {
                    onNotify.accept(statusUpdate);
                }
            });

            // Kiro reports account-level pauses here (rate limits, quota warnings). The prompt
            // stays open while Kiro waits, so the notice must reach the thread instead of being
            // dropped: otherwise the panel sits in Sending/Stop with no explanation.
            client.onNotification(KIRO_SYSTEM_NOTIFY, params -> {
                SessionUpdate notice = decodeKiroSystemNotice(params);
                if (notice == null) {
                    LOG.fine("Ignoring empty Kiro system notice");
                    return;
                }
                onNotify.accept(notice);
            });

            // Wait before the first write: a harness that boots its own runtime may
            // not have attached its stdio yet. The reader is already running above,
            // so nothing sent by the agent during the wait is lost.
            scheduleInitialize();

            LOG.fine("ACP server process started successfully");
        } catch (Exception e) {
            if (e instanceof IllegalStateException && ExceptionUtils.getMessage(e) != null && ExceptionUtils.getMessage(e).contains("not found")) {
                LOG.warn("Failed to start ACP server: {0}", ExceptionUtils.getMessage(e));
            } else {
                LOG.severe("CRITICAL: Failed to start ACP server", e);
            }
            readyFuture.completeExceptionally(e);
            // Reset so ensureStarted() can retry.
            serverStarted = false;

            // Clean up the partially-started process first: close() waits for a writer
            // blocked in flush(), and killing the process is what breaks that pipe.
            if (serverProcess != null) {
                if (serverProcess.isAlive()) {
                    serverProcess.destroyForcibly();
                }
                serverProcess = null;
            }
            AcpProtocolClient client = rpcClient.getAndSet(null);
            if (client != null) {
                client.close();
            }
        }
    }

    static void registerClientRequestHandlers(AcpProtocolClient client, AcpProtocolVersion version,
                                              RequestHandler onReadTextFile, RequestHandler onWriteTextFile,
                                              RequestHandler onRequestPermission,
                                              RequestHandler onCreateElicitation) {
        if (!version.isV2()) {
            // ACP v1 filesystem request names; these client execution APIs were removed in v2.
            client.onRequest("fs/readTextFile", onReadTextFile);
            client.onRequest("fs/read_text_file", onReadTextFile);
            client.onRequest("fs/writeTextFile", onWriteTextFile);
            client.onRequest("fs/write_text_file", onWriteTextFile);
        }
        client.onRequest("session/request_permission", onRequestPermission);
        client.onRequest("elicitation/create", onCreateElicitation);
    }

    /**
     * File-system capabilities advertised in {@code initialize}. Reads are
     * always advertised; {@code writeTextFile} is advertised only when the
     * policy permits a write. A policy change applies on the next harness
     * start, which is what this handshake reflects.
     */
    static Map<String, Object> fsCapabilities(AcpFsPolicy policy) {
        Map<String, Object> fsCaps = new HashMap<>();
        fsCaps.put("readTextFile", true);
        fsCaps.put("writeTextFile", policy == AcpFsPolicy.ALLOW
                || policy == AcpFsPolicy.READ_ANY_WRITE_PROJECT);
        return fsCaps;
    }

    /**
     * Decodes Kiro's {@code _kiro/system/notify} params ({@code {level, message}}) into the
     * update the UI renders as an info bubble. Returns {@code null} for an empty message so the
     * caller can ignore it; a missing level is allowed.
     */
    static SessionUpdate decodeKiroSystemNotice(JsonNode params) {
        if (params == null) {
            return null;
        }
        String message = params.path("message").asText("");
        if (message.isBlank()) {
            return null;
        }
        return SessionUpdate.syntheticSystemNotice(params.path("level").asText(""), message);
    }

    /**
     * Decodes Dirac's {@code dev.dirac/steering_status} notification ({@code queued} or
     * {@code sent}) into a session-scoped {@code status_message} update for the composer status
     * bar. Returns {@code null} when the session id is missing or the status is unrecognized.
     */
    static SessionUpdate decodeDiracSteeringStatus(JsonNode params) {
        if (params == null) {
            return null;
        }
        String sessionId = params.path("sessionId").asText("");
        String status = params.path("status").asText("").trim().toLowerCase(Locale.ROOT);
        if (sessionId.isBlank() || status.isEmpty()) {
            return null;
        }
        String bundleKey = switch (status) {
            case "queued" -> "STATUS_DiracWhisperQueued";
            case "sent" -> "STATUS_DiracWhisperSent";
            default -> null;
        };
        if (bundleKey == null) {
            return null;
        }
        return SessionUpdate.syntheticStatusMessage(sessionId,
                getMessage(ProcessManager.class, bundleKey));
    }

    /** Identifies this plugin to the agent during the {@code initialize} handshake. */
    static Map<String, Object> clientInfo() {
        return Map.of(
                "name", "beanbot",
                "title", "BeanBot",
                "version", AgentUtils.getVersion()
        );
    }

    /**
     * Full {@code clientCapabilities} for the {@code initialize} handshake. The
     * {@code _meta.goose.customNotifications} flag is what makes goose emit its
     * parallel {@code _goose/unstable/session/update} channel (per-message usage,
     * live status notices); without it those notifications are never sent.
     */
    static Map<String, Object> initializeParamsV2() {
        Map<String, Object> caps = new HashMap<>();
        caps.put("elicitation", Map.of("form", Map.of(), "url", Map.of()));
        caps.put("session", Map.of(
                "compaction", Map.of(),
                "notices", Map.of()));
        Map<String, Object> params = new HashMap<>();
        params.put("protocolVersion", 2);
        params.put("info", clientInfo());
        params.put("capabilities", caps);
        return params;
    }

    Map<String, Object> clientCapabilities(AcpFsPolicy policy) {
        Map<String, Object> caps = new HashMap<>();
        caps.put("fs", fsCapabilities(policy));
        caps.put("terminal", false);
        // Advertise both elicitation modes: form mode renders the requested schema, url mode
        // shows the address and opens it only after the user clicks (see ADR 0051).
        caps.put("elicitation", Map.of("form", Map.of(), "url", Map.of()));
        // Compaction, notices and boolean config options are capabilities the plugin can
        // render: the agent compacts or advises, the plugin renders the entry/bubble/toggle.
        // Keyed plan_update/plan_removed are advertised at the top level of the capabilities
        // object. Never advertise what the dispatcher/UI cannot handle.
        caps.put("sessionCapabilities", Map.of(
                "compaction", Map.of(),
                "notices", Map.of(),
                "configOptions", Map.of("boolean", Map.of())));
        caps.put("plan", Map.of());
        // Goose-only vendor opt-in for _goose/unstable/session/update; never
        // advertise another harness's vendor _meta namespace. Gated on the
        // spawn-time snapshot, with the resolved executable's binary name as a
        // fallback for auto-detected Goose under an explicit unknown harness id.
        if (isGooseLaunch(launchedHarness,
                BinaryResolver.binaryNameFromPath(BinaryResolver.findExecutablePathOrNull()))) {
            caps.put("_meta", Map.of("goose", Map.of("customNotifications", true)));
        }
        return caps;
    }

    /**
     * True when this connection launched Goose, by its spawn-time harness snapshot
     * or by the resolved executable's normalized binary name. The binary fallback
     * covers an explicit {@code unknown} stored id, which short-circuits the
     * snapshot to {@link HarnessCatalog#UNKNOWN} before the binary check.
     */
    static boolean isGooseLaunch(Harness launched, String binaryName) {
        return launched == HarnessCatalog.GOOSE || HarnessCatalog.GOOSE.matchesBinary(binaryName);
    }

    /** Captures the prompt-content, MCP transport, and system-prompt capabilities from initialize. */
    void capturePromptAndMcpCapabilities(JsonNode res) {
        if (protocolVersion.isV2()) {
            JsonNode sessionCaps = res == null ? null : res.path("capabilities").path("session");
            JsonNode promptCaps = sessionCaps == null ? null : sessionCaps.path("prompt");
            embeddedContextSupported = hasObjectMarker(promptCaps, "embeddedContext");
            imageSupported = hasObjectMarker(promptCaps, "image");
            audioSupported = hasObjectMarker(promptCaps, "audio");
            JsonNode mcpCaps = sessionCaps == null ? null : sessionCaps.path("mcp");
            mcpHttpSupported = hasObjectMarker(mcpCaps, "http");
            mcpSseSupported = false;
            systemPromptSupported = hasObjectMarker(sessionCaps, "systemPrompt");
            antigravitySystemPromptSupported = false;
            return;
        }
        JsonNode agentCaps = res == null ? null : res.path("agentCapabilities");
        JsonNode promptCaps = agentCaps == null ? null : agentCaps.path("promptCapabilities");
        embeddedContextSupported = promptCaps != null
                && promptCaps.path("embeddedContext").asBoolean(false);
        imageSupported = promptCaps != null && promptCaps.path("image").asBoolean(false);
        audioSupported = promptCaps != null && promptCaps.path("audio").asBoolean(false);
        JsonNode mcpCaps = agentCaps == null ? null : agentCaps.path("mcpCapabilities");
        mcpHttpSupported = mcpCaps != null && mcpCaps.path("http").asBoolean(false);
        mcpSseSupported = mcpCaps != null && mcpCaps.path("sse").asBoolean(false);
        JsonNode sessionCaps = agentCaps == null ? null : agentCaps.path("sessionCapabilities");
        JsonNode sysPrompt = sessionCaps == null ? null : sessionCaps.get("systemPrompt");
        systemPromptSupported = sysPrompt != null && !sysPrompt.isNull()
                && (sysPrompt.isObject() || sysPrompt.asBoolean(false));
        antigravitySystemPromptSupported = agentCaps != null
                && agentCaps.path("_meta").path("antigravity").path("systemPrompt")
                        .path("append").asBoolean(false);
    }

    /** v2 support markers are present objects; absent or null means unsupported. */
    private static boolean hasObjectMarker(JsonNode parent, String field) {
        if (parent == null || parent.isMissingNode() || parent.isNull()) {
            return false;
        }
        JsonNode value = parent.get(field);
        return value != null && value.isObject();
    }

    /**
     * Probes Grok Build's {@code x.ai/interject}, which is not advertised in the handshake.
     * A bogus-session interject answers {@code -32601 Method not found} when the running
     * build predates the method and {@code invalid_params} when it exists. The answer gates
     * the steer route; until it arrives, mid-turn input queues.
     */
    private void probeInterject(AcpProtocolClient client) {
        Map<String, Object> params = Map.of("sessionId", "__beanbot_interject_probe__", "text", "");
        client.sendRequest("x.ai/interject", params, 10, TimeUnit.SECONDS)
                .thenAccept(ignored -> InterjectSupport.set(true))
                .exceptionally(ex -> {
                    InterjectSupport.set(!isMethodNotFound(ex));
                    return null;
                });
    }

    /** True when the RPC failure (or a wrapped cause) is JSON-RPC's {@code -32601}. */
    private static boolean isMethodNotFound(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof RpcFailure failure) {
                return failure.code() == -32601;
            }
        }
        return false;
    }

    /**
     * Starts the {@code initialize} handshake after {@link #startupGraceMs}. The
     * client and ready future are captured now so a task that outlives a restart
     * or shutdown cannot initialize a process it does not own.
     */
    void scheduleInitialize() {
        AcpProtocolClient client = rpcClient.get();
        CompletableFuture<Void> generation = readyFuture;
        if (client == null) {
            LOG.severe("Cannot initialize protocol — rpcClient is null");
            generation.completeExceptionally(new IllegalStateException("rpcClient not set"));
            return;
        }
        long graceMs = startupGraceMs >= 0
                ? startupGraceMs
                : TimeUnit.SECONDS.toMillis(PluginSettings.getProcessWarmupSeconds());
        int delayMs = AgentUtils.clampMillis(graceMs);
        STARTUP_RP.post(() -> initializeProtocol(client, generation), delayMs);
    }

    /** Test hook: shrinks the post-spawn wait so a test need not wait five seconds. */
    void setStartupGraceMsForTest(long graceMs) {
        startupGraceMs = graceMs;
    }

    /** Test hook: sets the spawn-time harness snapshot without mutating the global preference. */
    void setLaunchedHarnessForTest(Harness harness) {
        launchedHarness = harness;
    }

    private void initializeProtocol(AcpProtocolClient client, CompletableFuture<Void> generation) {
        if (isClosing || !isCurrentGeneration(client, generation)) {
            LOG.fine("Skipping initialize for a closed or superseded server generation");
            return;
        }
        AcpProtocolVersion requestedVersion = configuredHarness().protocolVersion();
        protocolVersion = requestedVersion;
        Map<String, Object> params = requestedVersion.isV2()
                ? initializeParamsV2()
                : Map.of(
                        "protocolVersion", 1,
                        "clientCapabilities", clientCapabilities(PluginSettings.getAcpFsPolicy()),
                        "clientInfo", clientInfo());
        client.sendRequest("initialize", params)
                // Exception to the no-orTimeout rule: initialize must complete fast
                // and does not stream long-running data.
                .orTimeout(30, TimeUnit.SECONDS)
                .thenAccept(res -> {
                    if (!isCurrentGeneration(client, generation)) {
                        LOG.fine("Ignoring initialize response from a superseded server generation");
                        generation.completeExceptionally(
                                new IllegalStateException("ACP server generation superseded during initialize"));
                        return;
                    }
                    if (res != null) {
                        if (protocolVersion.isV2()) {
                            int selected = res.path("protocolVersion").asInt(0);
                            if (selected != 2) {
                                throw new IllegalStateException("Agent selected unsupported ACP version " + selected);
                            }
                        }
                        // Store harness info from initialize response
                        JsonNode agentInfo = protocolVersion.isV2() ? res.get("info") : res.get("agentInfo");
                        // Reported agent version, kept for the version-dependent
                        // capability delta applied after the harness is resolved.
                        String agentVersion = null;
                        if (agentInfo != null) {
                            String name = agentInfo.has("name") ? agentInfo.get("name").asText() : null;
                            agentVersion = agentInfo.has("version") ? agentInfo.get("version").asText() : null;
                            if (name != null && !name.isBlank()) {
                                // Only a named agent may replace the name seeded from
                                // preferences above: that seed is what names the wire
                                // log and stamps harness attribution, and an unnamed
                                // agentInfo must not wipe it back to "unknown".
                                AcpSessionInfo.getInstance().setHarnessInfo(name, agentVersion);
                            }
                        }
                        // session/close is advertised per agent by the handshake,
                        // not by the static catalog, so it is captured here.
                        // ACP forbids calling session/close on an agent that did
                        // not advertise it.
                        JsonNode sessionCaps;
                        if (protocolVersion.isV2()) {
                            JsonNode v2Session = res.path("capabilities").path("session");
                            boolean baseline = v2Session.isObject();
                            if (baseline) {
                                sessionCloseSupported = true;
                                sessionResumeSupported = true;
                                sessionDeleteSupported = hasObjectMarker(v2Session, "delete");
                                sessionForkSupported = hasObjectMarker(v2Session, "fork");
                            }
                            // No session capabilities object: keep catalog/default values.
                            sessionCaps = null;
                        } else {
                            sessionCaps = res.get("agentCapabilities") == null
                                    ? null : res.get("agentCapabilities").get("sessionCapabilities");
                            if (sessionCaps != null) {
                                sessionCloseSupported = sessionCaps.has("close");
                                sessionDeleteSupported = sessionCaps.has("delete");
                                sessionForkSupported = sessionCaps.has("fork");
                                sessionResumeSupported = sessionCaps.has("resume");
                            }
                            // Session capabilities absent: keep catalog/default values.
                        }
                        // `_session/steering` is advertised per agent at the top level of the
                        // handshake (`_meta.steering`), a sibling of agentCapabilities, so it is
                        // captured here like session/close rather than read from the catalog.
                        sessionSteeringSupported = res.path("_meta").path("steering")
                                .path("supported").asBoolean(false);
                        // Dirac nests its vendor capability inside agentCapabilities._meta,
                        // not at the top level, and only a build that advertises whisper
                        // accepts the guidance notification.
                        whisperSteeringSupported = WhisperRequest.advertised(res);
                        kiroSteerSupported = KiroSteerRequest.advertised(res);
                        // Prompt and MCP capabilities decide how outbound content and
                        // server configs are shaped; the schema defaults are false.
                        capturePromptAndMcpCapabilities(res);
                        // Resolve harness from stored preferences, ignoring the
                        // agent name from the initialize response.
                        capabilities = configuredHarness();
                        // Version-dependent deltas win over the static catalog entry, but the
                        // steering advertisement wins over both: OpenCode 2.x only queues when
                        // it does not offer `_session/steering` (before 2.2.7).
                        capabilities = HarnessCatalog.forAgentVersion(
                                capabilities, agentVersion, sessionSteeringSupported);
                        // session/list is stamped per connection like close/delete: the
                        // handshake is authoritative, the catalog default only fills the
                        // window before the response arrives.
                        if (protocolVersion.isV2()) {
                            if (res.path("capabilities").path("session").isObject()) {
                                capabilities = capabilities.withSessionList(true);
                            }
                        } else if (sessionCaps != null) {
                            capabilities = capabilities.withSessionList(sessionCaps.has("list"));
                        }
                        if (capabilities != null && capabilities.supportsInterject()) {
                            probeInterject(client);
                        }
                        toolExecutor.checkServerSupport(capabilities);
                        LOG.info("Harness resolved: {0} ({1})", capabilities.id(), capabilities.displayName());
                        Consumer<Harness> listener = harnessListener;
                        if (listener != null) {
                            listener.accept(capabilities);
                        }
                    }
                    generation.complete(null);
                    LOG.fine("ACP initialized successfully");
                    // Guard: stopServer() may have been called during the async
                    // initialize window. Do not fire the ready callback if the
                    // server is shutting down — it would operate on dead resources.
                    if (onReady != null && !isClosing) {
                        try {
                            onReady.run();
                        } catch (Exception ex) {
                            LOG.warn("Ready handler failed", ex);
                        }
                    }
                })
                .exceptionally(ex -> {
                    // Unblock this generation's waiters first, even when superseded.
                    generation.completeExceptionally(ex);
                    if (!isCurrentGeneration(client, generation)) {
                        // A restart or shutdown replaced the process: never reset
                        // the new generation's state or stop its server from here.
                        LOG.fine("Ignoring failed initialize from a superseded server generation: {0}",
                                ExceptionUtils.getMessage(ex));
                        return null;
                    }
                    LOG.severe("Failed to initialize ACP", ex);
                    synchronized (ServerProcessLifecycle.this) {
                        serverStarted = false;
                    }
                    stopServer();
                    return null;
                });
    }

    /**
     * How the embedded MCP server authenticates the configured harness. Purely
     * the catalog's {@code mcpAuth}; an unknown binary keeps the default
     * ({@link McpAuthMode#BEARER}).
     */
    private static McpAuthMode mcpAuthMode() {
        return configuredHarness().mcpAuth();
    }

    /**
     * Stamps the flags the session response can prove onto the resolved harness:
     * whether a {@code configOptions} array was on the wire ({@code session/set_config_option}
     * is the contract for anything it contains), and whether model and agent-mode rows with
     * selectable values exist. Idempotent per response; the latest answer wins, which matches
     * one harness per process. Test hook: {@link #deriveSessionFlags}.
     */
    void applySessionConfigCapabilities(List<SessionConfigOption> options,
                                        boolean configOptionsOnWire) {
        Harness stamped = deriveSessionFlags(capabilities, options, configOptionsOnWire);
        if (stamped != capabilities) {
            capabilities = stamped;
        }
    }

    /**
     * Derives the session-response capability stamps. Package-private static for tests:
     * a {@code configOptions} array on the wire means {@code session/set_config_option} is
     * honored; a model or mode row with selectable values enables that dropdown. Returns
     * the same instance when nothing would change.
     */
    static Harness deriveSessionFlags(Harness current, List<SessionConfigOption> options,
                                      boolean configOptionsOnWire) {
        if (current == null) {
            return null;
        }
        boolean modelSelectable = hasSelectableOption(options, "model");
        boolean agentSelectable = hasSelectableOption(options, "mode");
        if (current.supportsSessionSetConfigOption() == configOptionsOnWire
                && current.supportsModelSelection() == modelSelectable
                && current.supportsAgentList() == agentSelectable) {
            return current;
        }
        return current.withSessionDerivedFlags(configOptionsOnWire, modelSelectable, agentSelectable);
    }

    /** True when {@code options} carry a row of the given category with selectable values. */
    private static boolean hasSelectableOption(List<SessionConfigOption> options, String category) {
        if (options == null) {
            return false;
        }
        return options.stream().anyMatch(option ->
                category.equals(option.category())
                        && option.options() != null && !option.options().isEmpty());
    }

    /** Configured harness before the handshake: stored id, then binary name, then {@link HarnessCatalog#UNKNOWN}. */
    private static Harness configuredHarness() {
        String harnessId = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR)
                .get(PreferenceKeys.ACP_HARNESS_ID, null);
        boolean explicitUnknown = HarnessCatalog.UNKNOWN.id().equals(harnessId);
        Harness harness = explicitUnknown
                ? HarnessCatalog.UNKNOWN
                : harnessId == null || harnessId.isEmpty() ? null : HarnessCatalog.byId(harnessId);
        if (harness == null || (harness == HarnessCatalog.UNKNOWN && !explicitUnknown)) {
            harness = HarnessCatalog.byBinaryName(BinaryResolver.resolveBinaryName());
        }
        return harness;
    }

    /** True when {@code client}/{@code generation} still own the lifecycle state. */
    private boolean isCurrentGeneration(AcpProtocolClient client, CompletableFuture<Void> generation) {
        return rpcClient.get() == client && readyFuture == generation;
    }

    synchronized void restartServer() {
        LOG.fine("Manual restart of ACP server requested...");
        // A restart starts a new generation. Install its ready future BEFORE the
        // old client is closed: initialize callbacks capture the future they
        // started with, so the old generation can only complete its own future
        // and can never poison the new one or stop the new process.
        CompletableFuture<Void> previous = readyFuture;
        readyFuture = new CompletableFuture<>();
        stopServer();
        // Reset all state so startServer() proceeds cleanly
        isClosing = false;
        serverStarted = true;
        startServer();
        // Unblock waiters of the previous generation. That future is normally
        // already failed by stopServer() closing the client; a waiter that
        // grabbed it before any server existed would otherwise wait forever.
        if (previous != null && !previous.isDone()) {
            previous.completeExceptionally(new IOException("ACP server restarting"));
        }
    }

    synchronized void stopServer() {
        isClosing = true;

        // Run ids and pending steer echoes belong to the process being replaced. Clear
        // them here rather than in ProcessManager.restartServer(): a project-switch
        // rebind calls restartServer() directly, and a stale expectedRunId would make
        // the first steer after the rebind fail.
        ActiveRunTracker.clear();
        SteerEchoes.clear();
        InterjectSupport.reset();
        v2Projector.reset();
        Runnable stopHook = this.onServerStop;
        if (stopHook != null) {
            stopHook.run();
        }

        // Cancel any pending reconnect task
        if (reconnectTask != null) {
            reconnectTask.cancel();
            reconnectTask = null;
        }
        if (reconnectRP != null) {
            reconnectRP.stop();
            reconnectRP = null;
        }

        toolExecutor.stop();

        // Terminate the process FIRST, then close the client. The previous order
        // (close client, then kill process) could hang the entire restart: if the
        // server stopped draining its stdin (wedged thread/pipe buffer full),
        // writer.flush() blocks forever inside the writer monitor and close()
        // (which synchronizes on the same monitor) never returns — so the
        // process is never killed and startServer() never runs again.
        // Killing the process first breaks the pipes, unblocking the flush.
        if (serverProcess != null && serverProcess.isAlive()) {
            LOG.fine("Stopping ACP server (PID: {0})...", serverProcess.pid());
            ProcessTerminator.terminate(serverProcess);
        }

        AcpProtocolClient client = rpcClient.getAndSet(null);
        if (client != null) {
            client.close();
        }

        serverProcess = null;
        capabilities = HarnessCatalog.UNKNOWN;
        protocolVersion = AcpProtocolVersion.V1;
    }

    // Getters for fields ProcessManager still needs
    Process serverProcess() { return serverProcess; }

    /** Working directory the current (or next) server process is bound to. */
    File boundWorkDir() { return spawnWorkDir; }

    boolean isClosing() { return isClosing; }

    boolean serverStarted() { return serverStarted; }

    CompletableFuture<Void> readyFuture() { return readyFuture; }

    RequestProcessor reconnectRP() { return reconnectRP; }

    synchronized void setReconnectTask(RequestProcessor.Task t) { this.reconnectTask = t; }
}
