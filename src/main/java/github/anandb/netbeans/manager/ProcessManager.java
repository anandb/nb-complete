package github.anandb.netbeans.manager;

import static org.openide.util.NbBundle.getMessage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;
import java.util.prefs.Preferences;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import org.openide.util.NbPreferences;
import org.openide.LifecycleManager;

import com.fasterxml.jackson.databind.JsonNode;

import org.openide.util.Lookup;
import org.openide.util.lookup.ServiceProvider;

import github.anandb.netbeans.contract.PermissionHandler;
import github.anandb.netbeans.contract.SlashCommandInterceptor;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.pattern.EditorContextSelectionPattern;
import github.anandb.netbeans.support.CommandNames;
import github.anandb.netbeans.support.PreferenceKeys;

import static org.apache.commons.lang3.StringUtils.isNotBlank;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.InterjectRequest;
import github.anandb.netbeans.support.SteerEchoes;
import github.anandb.netbeans.support.SteerRequest;
import github.anandb.netbeans.support.SteeringRequest;
import github.anandb.netbeans.support.KiroSteerRequest;
import github.anandb.netbeans.support.WhisperRequest;
import github.anandb.netbeans.contract.ToolExecutor;
import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.RpcFailure;

import github.anandb.netbeans.mcp.McpToolAdapter;
import github.anandb.netbeans.mcp.McpManager;
import github.anandb.netbeans.support.LanguageResolver;
import github.anandb.netbeans.support.XmlUtils;
import java.io.File;
import org.openide.awt.NotificationDisplayer;
import github.anandb.netbeans.model.Harness;

/**
 * Spawns and owns the ACP server subprocess; central request
 * dispatch hub for all ACP JSON-RPC calls.
 *
 * <h3>Server Lifecycle</h3>
 * <ul>
 *   <li>{@link #ensureStarted()} &mdash; idempotent, starts the server once.</li>
 *   <li>{@link #restartServer()} &mdash; stops, resets state, restarts fresh
 *       and clears the reconnect throttle.</li>
 *   <li>{@link #shutdown()} &mdash; guarded by {@code isClosing()} to prevent
 *       double-stop.</li>
 * </ul>
 *
 * <h3>Request Routing</h3>
 * {@link #sendRequest(String, Object)} delegates to
 * {@link AcpProtocolClient#sendRequest(String, Object, long, java.util.concurrent.TimeUnit)}.
 * Streaming requests ({@code session/prompt}) use per-request <em>idle</em>
 * timeouts tied to the connection's {@code lastDataTime} &mdash; not absolute
 * deadlines. Startup RPCs ({@code initialize}, {@code session/list}) use
 * {@link java.util.concurrent.CompletableFuture#orTimeout(long, java.util.concurrent.TimeUnit)}.
 *
 * <h3>Reconnection</h3>
 * On server disconnection, delegates to {@link AcpReconnectManager} which
 * retries up to 3 times within a 5-minute sliding window with linear backoff
 * (3s, 6s, 9s). On exhaustion, gives up until manual restart.
 *
 * <h3>Handlers</h3>
 * Crash, ready, and connection error handlers are wired at startup in
 * {@link ServerProcessLifecycle}. The crash handler resets
 * {@code SessionManager} to {@code IDLE} state and notifies the UI.
 */
@ServiceProvider(service = ProcessControl.class)
public class ProcessManager implements ProcessControl {
    private static final Logger LOG = Logger.from(ProcessManager.class);
    private static volatile ProcessManager INSTANCE;
    private final SlashCommandInterceptor slashCommandInterceptor = new DefaultSlashCommandInterceptor();

    private final AtomicReference<AcpProtocolClient> rpcClient = new AtomicReference<>();
    private final List<Consumer<SessionUpdate>> sseListeners = new CopyOnWriteArrayList<>();
    private final PreferenceChangeListener preferenceChangeListener;
    private final ToolExecutor toolExecutor = new McpToolAdapter(new McpManager());

    // Extracted helpers (non-final: cross-referenced in constructor lambdas)
    private ServerProcessLifecycle serverLifecycle;
    private AcpReconnectManager reconnectManager;
    private final FileAccessEscalationCache fileAccessEscalationCache = new FileAccessEscalationCache();
    private final AcpRequestRouter requestRouter;

    private volatile Consumer<String> statusListener;
    private volatile List<SessionUpdate.AvailableCommand> availableCommands = List.of();
    private volatile Runnable crashHandler;
    private volatile Runnable readyHandler;

    /** Runs just before ANY manual server restart (button, global-config flow,
     *  executable-path preference change). Lets SessionManager reset sticky
     *  session state that otherwise survives the restart and wedges the UI
     *  until the whole IDE is restarted. See SessionManager#resetForServerRestart. */
    private volatile Runnable preRestartHandler;

    /** Runs whenever {@link ServerProcessLifecycle#stopServer()} tears down the active
     *  server process (including project-switch rebinds that bypass {@code preRestartHandler}). */
    private volatile Runnable serverStopHandler;

    /** Debounce timer for preference-triggered restarts — avoids restarting with
     *  stale values when {@code ACPOptionsPanel.store()} writes multiple
     *  preferences in sequence. */
    private final Timer prefRestartTimer;

    public ProcessManager() {
        toolExecutor.start();
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        preferenceChangeListener = this::onPreferenceChanged;
        prefs.addPreferenceChangeListener(preferenceChangeListener);

        // Debounce timer: fires restart after 300ms of preference silence.
        // This ensures all preference writes from ACPOptionsPanel.store()
        // complete before the server reads them during startServer().
        prefRestartTimer = new Timer(300, e -> doRestartServer());
        prefRestartTimer.setRepeats(false);

        // Wire helpers with callbacks
        requestRouter = new AcpRequestRouter(fileAccessEscalationCache);

        serverLifecycle = new ServerProcessLifecycle(
            rpcClient, toolExecutor,
            () -> {
                Runnable handler = readyHandler;
                if (handler != null) {
                    handler.run();
                }
            },
            this::notifyListeners,
            () -> reconnectManager.handleDisconnection(serverLifecycle::startServer),
            reason -> reconnectManager.setLastDisconnectReason(reason),
            requestRouter::handleReadTextFile,
            requestRouter::handleWriteTextFile,
            requestRouter::handleRequestPermission,
            requestRouter::handleCreateElicitation
        );
        serverLifecycle.setOnServerStop(() -> {
            fileAccessEscalationCache.clearAll();
            Runnable handler = serverStopHandler;
            if (handler != null) {
                try {
                    handler.run();
                } catch (Exception e) {
                    LOG.warn("Server stop handler failed", e);
                }
            }
        });

        reconnectManager = new AcpReconnectManager(
            serverLifecycle::isClosing,
            serverLifecycle::serverProcess,
            rpcClient,
            () -> { if (crashHandler != null) crashHandler.run(); },
            () -> statusListener,
            serverLifecycle::reconnectRP,
            serverLifecycle::setReconnectTask
        );
    }

    @Override
    public SlashCommandInterceptor getSlashCommandInterceptor() {
        return slashCommandInterceptor;
    }

    @Override
    public ToolExecutor getToolExecutor() {
        return toolExecutor;
    }

    private void onPreferenceChanged(PreferenceChangeEvent evt) {
        String key = evt.getKey();
        if (!PreferenceKeys.ACP_EXECUTABLE_PATH.equals(key)
                && !PreferenceKeys.PROCESS_ARGUMENTS.equals(key)
                && !PreferenceKeys.ACP_HARNESS_ID.equals(key)
                && !PreferenceKeys.MCP_SERVER_ENABLED.equals(key)) {
            return;
        }
        LOG.fine("Preference changed: {0} — showing IDE restart notification", key);
        // PreferenceChangeEvent arrives on Preferences' background event thread;
        // construct and display Swing notification components on the EDT.
        Runnable showNotification = () -> NotificationDisplayer.getDefault().notify(
                getMessage(ProcessManager.class, "MSG_RestartRequired"),
                NotificationDisplayer.Priority.HIGH.getIcon(),
                createIdeRestartDetails(),
                createIdeRestartDetails(),
                NotificationDisplayer.Priority.HIGH);
        if (SwingUtilities.isEventDispatchThread()) {
            showNotification.run();
        } else {
            SwingUtilities.invokeLater(showNotification);
        }
    }

    /** Clickable "Restart IDE now" link for the binary-path change notification.
     *  Mirrors the LafPanel theme-switch restart action (LifecycleManager). */
    private static JComponent createIdeRestartDetails() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setOpaque(false);
        JLabel msg = new JLabel(getMessage(ProcessManager.class,
                "MSG_BinaryPathChanged"));
        panel.add(msg, BorderLayout.NORTH);
        JLabel link = new JLabel("<html><a href=\"#\">"
                + getMessage(ProcessManager.class, "LNK_RestartIdeNow") + "</a></html>");
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                LifecycleManager.getDefault().markForRestart();
                LifecycleManager.getDefault().exit();
            }
        });
        panel.add(link, BorderLayout.SOUTH);
        return panel;
    }

    public static ProcessManager getInstance() {
        ProcessManager pm = INSTANCE;
        if (pm == null) {
            synchronized (ProcessManager.class) {
                pm = INSTANCE;
                if (pm == null) {
                    // @ServiceProvider registers under ProcessControl.class,
                    // not ProcessManager.class — look up the interface.
                    ProcessControl pc = Lookup.getDefault().lookup(ProcessControl.class);
                    if (pc instanceof ProcessManager mgr) {
                        pm = mgr;
                    } else {
                        pm = new ProcessManager();
                    }
                    INSTANCE = pm;
                }
            }
        }
        return pm;
    }

    public CompletableFuture<JsonNode> sendRequest(String method, Object params) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            return CompletableFuture.failedFuture(new RuntimeException(operationalError()));
        }
        return client.sendRequest(method, params);
    }

    public CompletableFuture<JsonNode> sendRequest(String method, Object params, long timeout, TimeUnit unit) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            return CompletableFuture.failedFuture(new RuntimeException(operationalError()));
        }
        return client.sendRequest(method, params, timeout, unit);
    }



    public void sendNotification(String method, Object params) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            LOG.warn("sendNotification called with null rpcClient");
            return;
        }
        client.sendNotification(method, params);
    }

    @Override
    public synchronized void ensureStarted() {
        serverLifecycle.ensureStarted();
    }

    /**
     * Ensures the server serves sessions from {@code workDir}: starts it bound
     * to the directory, restarts it when bound to a different one, and does
     * nothing when already bound to it.
     *
     * <p>A {@code null} or missing directory leaves a live server's binding
     * untouched. When no server is running it clears any previous binding, so
     * the next process starts unbound rather than inheriting a deleted path.</p>
     *
     * <p>Rebinding restarts the process and therefore terminates every session
     * it currently serves; this is inherent to one process serving one cwd.</p>
     */
    public synchronized void ensureStartedIn(File workDir) {
        serverLifecycle.ensureStartedIn(workDir);
    }

    @Override
    public void shutdown() {
        if (serverLifecycle.isClosing()) {
            return;
        }
        prefRestartTimer.stop();
        Preferences prefs = NbPreferences.forModule(PreferenceKeys.MODULE_ANCHOR);
        prefs.removePreferenceChangeListener(preferenceChangeListener);
        fileAccessEscalationCache.clearAll();
        serverLifecycle.stopServer();
    }

    @Override
    public synchronized void restartServer() {
        // Cancel any pending debounced restart — manual restart takes precedence.
        prefRestartTimer.stop();
        doRestartServer();
    }

    /** Performs the actual server restart (stop + start). Called from both the
     *  debounce timer (preference changes, on the EDT) and the public
     *  {@link #restartServer()} method (manual restarts). Synchronized so a
     *  timer-driven restart cannot interleave with ensureStarted()/restartServer()
     *  on other threads. */
    private synchronized void doRestartServer() {
        // Reset sticky session/UI state BEFORE the process is torn down: a
        // state machine stuck in LOADING/STOPPING blocks the post-restart
        // session reload, and an unanswered permission request blocks every
        // new send. Neither is cleared by stopServer()/startServer() alone.
        Runnable handler = preRestartHandler;
        if (handler != null) {
            try {
                handler.run();
            } catch (Exception e) {
                LOG.warn("Pre-restart handler failed", e);
            }
        }
        // Run ids, pending steer echoes and file-access escalation state are cleared
        // by stopServer() itself, so paths that restart the lifecycle directly
        // (such as a project-switch rebind) cannot leave stale state behind.
        serverLifecycle.restartServer();
        reconnectManager.resetThrottle();
    }

    public void setPreRestartHandler(Runnable handler) {
        this.preRestartHandler = handler;
    }

    public void setServerStopHandler(Runnable handler) {
        this.serverStopHandler = handler;
    }

    public void addSseListener(Consumer<SessionUpdate> listener) {
        sseListeners.add(listener);
    }

    public void removeSseListener(Consumer<SessionUpdate> listener) {
        sseListeners.remove(listener);
    }

    private void notifyListeners(SessionUpdate update) {
        // Update available commands if present
        if (update.update() != null && "available_commands_update".equals(update.type())) {
            if (update.update().availableCommands() != null) {
                Map<String, SessionUpdate.AvailableCommand> unique = new LinkedHashMap<>();
                for (SessionUpdate.AvailableCommand c : update.update().availableCommands()) {
                    String key = CommandNames.key(c.name());
                    if (!key.isEmpty()) {
                        unique.putIfAbsent(key, new SessionUpdate.AvailableCommand(
                                CommandNames.stripSlashes(c.name()), c.description(), c.input()));
                    }
                }
                availableCommands = List.copyOf(unique.values());
            }
        }
        // A config_option_update proves session/set_config_option and reports the
        // options it carries; re-derive the model/agent stamps from them (Junie
        // publishes its model row this way after the bootstrap).
        if (update.update() != null && "config_option_update".equals(update.type())
                && update.update().configOptions() != null) {
            serverLifecycle.applySessionConfigCapabilities(
                    update.update().configOptions(), true);
        }
        for (Consumer<SessionUpdate> listener : sseListeners) {
            try {
                listener.accept(update);
            } catch (Exception e) {
                LOG.warn("SSE listener {0} threw exception, continuing with remaining listeners",
                        listener.getClass().getName(), e);
            }
        }
    }

    @Override
    public void touchConnection() {
        AcpProtocolClient client = rpcClient.get();
        if (client != null) {
            client.touch();
        }
    }

    @Override
    public CompletableFuture<JsonNode> sendMessage(String sessionId, String text, Map<String, Object> context) {
        return sendMessage(sessionId, text, context, null);
    }

    @Override
    public CompletableFuture<JsonNode> sendMessage(String sessionId, String text, Map<String, Object> context,
                                                   List<Map<String, Object>> additionalBlocks) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            return CompletableFuture.failedFuture(new RuntimeException(operationalError()));
        }

        List<Map<String, Object>> promptBlocks = new ArrayList<>();

        if (context != null && getCapabilities().injectsEditorContext()) {
            String filePath = (String) context.get("filePath");
            if (isNotBlank(filePath)) {
                File file = new File(filePath);
                String lang = LanguageResolver.fromPath(filePath);
                String fileName = file.getName();

                StringBuilder xml = new StringBuilder();
                xml.append("<metadata>\n");
                xml.append("  <purpose>reference</purpose>\n");
                xml.append("  <note>The file path, cursor, and selection below are reference-only")
                   .append(" context about the user's editor state. The user's text message")
                   .append(" that follows is the primary instruction.</note>\n");
                xml.append("  <language>").append(XmlUtils.escapeXml(lang)).append("</language>\n");
                xml.append("  <file_path>").append(XmlUtils.escapeXml(filePath)).append("</file_path>\n");

                Object cursorObj = context.get("cursor");
                if (cursorObj != null) {
                    xml.append("  <cursor>").append(XmlUtils.escapeXml(cursorObj.toString())).append("</cursor>\n");
                }

                Object selObj = context.get("selection");
                if (selObj != null) {
                    xml.append("  <selection>").append(XmlUtils.escapeXml(selObj.toString())).append("</selection>\n");
                }
                xml.append("</metadata>");

                Map<String, Object> metadataPart = new HashMap<>();
                metadataPart.put("type", "text");
                metadataPart.put("text", xml.toString());
                metadataPart.put("annotations", Map.of("audience", List.of("assistant")));

                promptBlocks.add(metadataPart);

                Object selContentObj = context.get("selectionContent");
                if (selContentObj instanceof String selectionContent && !selectionContent.isEmpty()) {
                    Map<String, Object> selectionPart = new HashMap<>();
                    selectionPart.put("type", "text");
                    String fence = EditorContextSelectionPattern.fenceFor(selectionContent);
                    selectionPart.put("text", "\nSelection from `" + fileName + "`:\n" + fence + lang
                            + "\n" + selectionContent + "\n" + fence + "\n");
                    selectionPart.put("annotations", Map.of("audience", List.of("assistant")));
                    promptBlocks.add(selectionPart);
                }
            }
        }

        if (additionalBlocks != null) {
            promptBlocks.addAll(additionalBlocks);
        }

        Map<String, Object> userTextPart = new HashMap<>();
        userTextPart.put("type", "text");
        userTextPart.put("text", text);
        if (context != null && context.get("annotations") != null) {
            userTextPart.put("annotations", context.get("annotations"));
        }
        promptBlocks.add(userTextPart);

        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        params.put("prompt", promptBlocks);

        int idleTimeoutSec = PluginSettings.getSessionIdleTimeout();
        boolean v2 = isAcpV2();
        if (v2) {
            serverLifecycle.expectV2LocalUserEcho(sessionId);
        }
        CompletableFuture<JsonNode> prompt =
                client.sendRequest("session/prompt", params, idleTimeoutSec, TimeUnit.SECONDS);
        if (!v2) {
            return prompt;
        }
        return prompt.thenApply(result -> {
                    serverLifecycle.recordV2PromptAck(sessionId, result);
                    return result;
                })
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        serverLifecycle.cancelV2PromptExpectation(sessionId);
                    }
                });
    }

    @Override
    public String getActiveRunId(String sessionId) {
        return ActiveRunTracker.get(sessionId);
    }

    @Override
    public CompletableFuture<JsonNode> steerMessage(String sessionId, String text,
                                                    List<Map<String, Object>> additionalBlocks) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            return CompletableFuture.failedFuture(new RuntimeException(operationalError()));
        }
        String runId = ActiveRunTracker.get(sessionId);
        if (runId == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("No active run to steer"));
        }
        int idleTimeoutSec = PluginSettings.getSessionIdleTimeout();
        CompletableFuture<JsonNode> steer = sendSteer(client, sessionId, text, additionalBlocks, runId, idleTimeoutSec);
        // The run can be replaced between the tracker reading it and goose comparing it.
        // goose answers with the live id (`data.actualRunId`), so retry once with that.
        return steer.exceptionallyCompose(ex -> {
            String actual = staleRunId(ex, runId);
            if (actual == null) {
                return CompletableFuture.failedFuture(ex);
            }
            LOG.info("Steer run id went stale for {0} ({1} -> {2}); retrying once",
                    sessionId, runId, actual);
            ActiveRunTracker.set(sessionId, actual);
            return sendSteer(client, sessionId, text, additionalBlocks, actual, idleTimeoutSec);
        });
    }

    private static CompletableFuture<JsonNode> sendSteer(AcpProtocolClient client, String sessionId,
            String text, List<Map<String, Object>> additionalBlocks, String runId, int idleTimeoutSec) {
        return client.sendRequest(SteerRequest.METHOD,
                SteerRequest.params(sessionId, text, additionalBlocks, runId),
                idleTimeoutSec, TimeUnit.SECONDS);
    }

    @Override
    public CompletableFuture<JsonNode> steerSession(String sessionId, String text,
                                                    List<Map<String, Object>> additionalBlocks) {
        return sendSteerRequest(SteeringRequest.METHOD,
                SteeringRequest.params(sessionId, text, additionalBlocks));
    }

    @Override
    public CompletableFuture<JsonNode> interjectMessage(String sessionId, String text,
                                                        List<Map<String, Object>> additionalBlocks) {
        return sendSteerRequest(InterjectRequest.METHOD,
                InterjectRequest.params(sessionId, text, additionalBlocks));
    }

    /** Sends one steer-extension request, failing fast when no client is connected. */
    private CompletableFuture<JsonNode> sendSteerRequest(String method, Map<String, Object> params) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            return CompletableFuture.failedFuture(new RuntimeException(operationalError()));
        }
        int idleTimeoutSec = PluginSettings.getSessionIdleTimeout();
        return client.sendRequest(method, params, idleTimeoutSec, TimeUnit.SECONDS);
    }

    @Override
    public boolean isAcpV2() {
        return serverLifecycle.isAcpV2();
    }

    @Override
    public boolean supportsSystemPrompt() {
        return serverLifecycle.isSystemPromptSupported();
    }

    boolean supportsStandardSystemPrompt() {
        return serverLifecycle.isStandardSystemPromptSupported();
    }

    boolean supportsAntigravitySystemPrompt() {
        return serverLifecycle.isAntigravitySystemPromptSupported();
    }

    boolean supportsMetaSystemPrompt() {
        return serverLifecycle.isMetaSystemPromptSupported();
    }

    @Override
    public boolean supportsWhisperSteering() {
        return serverLifecycle.isWhisperSteeringSupported();
    }

    @Override
    public boolean supportsKiroSteering() {
        return serverLifecycle.isKiroSteerSupported();
    }

    @Override
    public boolean whisperMessage(String sessionId, String text) {
        AcpProtocolClient client = rpcClient.get();
        // sendNotification drops everything after close(), so report that as "no connection"
        // instead of letting the caller clear the composer and echo text nobody will receive.
        if (client == null || client.isClosed()) {
            return false;
        }
        client.sendNotification(WhisperRequest.METHOD, WhisperRequest.params(sessionId, text));
        return true;
    }

    @Override
    public boolean kiroSteerMessage(String sessionId, String text) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null || client.isClosed()) {
            return false;
        }
        client.sendNotification(KiroSteerRequest.METHOD, KiroSteerRequest.params(sessionId, text));
        return true;
    }

    /**
     * {@code data.actualRunId} of a rejected steer whose {@code expectedRunId} no longer
     * matches, or null when the failure is anything else (no run active, transport error).
     */
    private static String staleRunId(Throwable ex, String attempted) {
        RpcFailure failure = RpcFailure.find(ex);
        if (failure == null) {
            return null;
        }
        String actual = failure.dataField("actualRunId");
        return actual == null || actual.isBlank() || actual.equals(attempted) ? null : actual;
    }


    @Override
    public CompletableFuture<Void> stopMessage(String sessionId) {
        AcpProtocolClient client = rpcClient.get();
        if (client == null) {
            return CompletableFuture.failedFuture(new RuntimeException(operationalError()));
        }
        client.sendNotification("session/cancel", Map.of("sessionId", sessionId));
        ActiveRunTracker.clear(sessionId);
        SteerEchoes.clear(sessionId);
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public List<SessionUpdate.AvailableCommand> getAvailableCommands() {
        return new ArrayList<>(availableCommands);
    }

    @Override
    public CompletableFuture<Void> whenReady() {
        return serverLifecycle.readyFuture();
    }

    @Override
    public void setPermissionHandler(PermissionHandler handler) {
        requestRouter.setPermissionHandler(handler);
    }

    @Override
    public void setStatusListener(Consumer<String> listener) {
        this.statusListener = listener;
    }

    @Override
    public void setCrashHandler(Runnable handler) {
        this.crashHandler = handler;
    }

    @Override
    public void setHarnessListener(Consumer<Harness> listener) {
        serverLifecycle.setHarnessListener(listener);
    }

    @Override
    public Harness getCapabilities() {
        return serverLifecycle.getCapabilities();
    }

    /**
     * Stamps what the session response proved onto the resolved harness (see
     * {@link ServerProcessLifecycle#applySessionConfigCapabilities}). Called from
     * the session-option funnels: session/new, session/load and config_option_update.
     */
    public void applySessionConfigCapabilities(List<SessionConfigOption> options,
                                               boolean configOptionsOnWire) {
        serverLifecycle.applySessionConfigCapabilities(options, configOptionsOnWire);
    }

    /** Whether the agent advertised {@code sessionCapabilities.close}. */
    public boolean isSessionCloseSupported() {
        return serverLifecycle.isSessionCloseSupported();
    }

    /** Whether the agent advertised {@code sessionCapabilities.delete}. */
    public boolean isSessionDeleteSupported() {
        return serverLifecycle.isSessionDeleteSupported();
    }

    /** Whether the agent advertised {@code sessionCapabilities.fork}. */
    public boolean isSessionForkSupported() {
        return serverLifecycle.isSessionForkSupported();
    }

    /** Whether the agent advertised {@code sessionCapabilities.resume}. */
    public boolean isSessionResumeSupported() {
        return serverLifecycle.isSessionResumeSupported();
    }

    /** True once this server process rejected {@code session/load} as unknown. */
    public boolean isSessionLoadUnsupported() {
        return serverLifecycle.isSessionLoadUnsupported();
    }

    @Override
    public boolean supportsSessionSteering() {
        return serverLifecycle.isSessionSteeringSupported();
    }

    /** Marks {@code session/load} unsupported for this server process. */
    public void markSessionLoadUnsupported() {
        serverLifecycle.markSessionLoadUnsupported();
    }

    @Override
    public boolean supportsEmbeddedContext() {
        return serverLifecycle.isEmbeddedContextSupported();
    }

    @Override
    public boolean supportsImagePrompts() {
        return serverLifecycle.isImageSupported();
    }

    @Override
    public boolean supportsAudioPrompts() {
        return serverLifecycle.isAudioSupported();
    }

    /** Whether the agent advertised {@code mcpCapabilities.http}. */
    public boolean supportsMcpHttp() {
        return serverLifecycle.isMcpHttpSupported();
    }

    /** Whether the agent advertised {@code mcpCapabilities.sse}. */
    public boolean supportsMcpSse() {
        return serverLifecycle.isMcpSseSupported();
    }

    @Override
    public boolean consumeFileAccessApproval(String sessionId, String path, boolean write) {
        return fileAccessEscalationCache.consumeApproval(sessionId, path, write);
    }

    @Override
    public void recordFileAccessPending(String sessionId, String path, boolean write) {
        fileAccessEscalationCache.recordPending(sessionId, path, write);
    }

    /** Generation of the current (or most recent) server process; 0 before the first start. */
    @Override
    public long serverGeneration() {
        return serverLifecycle.generation();
    }

    public void setReadyHandler(Runnable handler) {
        this.readyHandler = handler;
    }

    private String operationalError() {
        return getMessage(ProcessManager.class, "ERR_NotStarted");
    }
}
