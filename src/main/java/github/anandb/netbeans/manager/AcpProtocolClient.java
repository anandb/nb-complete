package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.jsonRpc;
import static github.anandb.netbeans.json.Json.obj;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.json.ObjectBuilder;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.openide.util.RequestProcessor;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.WireLogger;
import github.anandb.netbeans.stereotype.Boundary;

import static github.anandb.netbeans.support.AgentUtils.closeQuietly;

/**
 * JSON-RPC transport over a subprocess stdin/stdout with SSE stream parsing.
 *
 * <h3>Thread Model</h3>
 * <ul>
 *   <li><b>Reader thread</b> (daemon) &mdash; blocks on
 *       {@code Jackson JsonParser.nextToken()} reading server stdout.
 *       Malformed JSON is logged and skipped (recoverable). An
 *       {@code IOException} here is fatal and triggers disconnection.</li>
 *   <li><b>Watchdog</b> ({@code RequestProcessor}, 5s interval) &mdash;
 *       polls pending request idle times against {@code lastDataTime}.</li>
 *   <li><b>Writer</b> (single daemon thread, bounded queue) &mdash; every write
 *       is serialized here; JSON is built on the caller so one large payload
 *       does not hold the writer. A blocked {@code flush()} parks only the
 *       writer while callers (and the reader) stay free.</li>
 * </ul>
 *
 * <h3>Two-Tier Idle Timeout</h3>
 * <ul>
 *   <li><b>Per-request idle</b> &mdash; each {@link #sendRequest} can set a
 *       request-specific timeout in the {@code requestIdleTimeouts} map.
 *       A request fails only when the connection is idle (no inbound data)
 *       beyond its timeout.</li>
 *   <li><b>Connection-level idle</b> &mdash; if any requests are pending but
 *       no data arrives for the global timeout (default 600s from
 *       {@link PluginSettings#getSessionIdleTimeout()}), the connection
 *       closes entirely.</li>
 * </ul>
 * Both are <em>idle</em> timers &mdash; a streaming request with data flowing
 * never times out. Every incoming message calls {@code touch()} to reset
 * {@code lastDataTime}.
 *
 * <h3>Error Detection</h3>
 * The reader thread can block forever on I/O when the server dies without
 * closing the pipe. {@link #setConnectionErrorHandler} detects server death
 * via <b>write-side</b> failures ({@code IOException} on
 * {@code sendRequest()/sendNotification()}) &mdash; this is the only reliable
 * way to discover a dead server when the reader is blocked.
 *
 * <h3>Close Race Guard</h3>
 * {@link #sendRequest} double-checks the {@code closed} flag <em>after</em>
 * inserting the future into {@code pendingRequests}, removing the orphan if
 * {@code close()} drained the map in the race window.
 */
@Boundary
public class AcpProtocolClient implements Closeable {
    private static final Logger LOG = Logger.from(AcpProtocolClient.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    /** Queued writes; the cap fails fast instead of buffering forever behind a wedged pipe. */
    private static final int MAX_QUEUED_WRITES = 512;

    private volatile Consumer<Throwable> connectionErrorHandler;
    private volatile Runnable disconnectionHandler;
    private volatile Thread readerThread;
    private volatile RequestProcessor watchdogRP;

    private final AtomicLong nextId = new AtomicLong(0);
    private final InputStream inputStream;
    private final Map<Long, CompletableFuture<JsonNode>> pendingRequests = new ConcurrentHashMap<>();
    private final Map<Long, Long> requestIdleTimeouts = new ConcurrentHashMap<>();

    /** Tracks in-flight streamed-turn requests (prompt/load/resume) by id -> sessionId so pending buffers flush before completion. */
    private final Map<Long, String> turnRequestSessions = new ConcurrentHashMap<>();
    private final SystemNoticeSplitter noticeSplitter = new SystemNoticeSplitter();

    private final Map<String, Consumer<JsonNode>> notificationListeners = new ConcurrentHashMap<>();
    private final Map<String, RequestHandler> requestHandlers = new ConcurrentHashMap<>();

    /** Incoming agent requests by id, so {@code $/cancel_request} can stop the handler. */
    private final Map<String, CompletableFuture<JsonNode>> inboundRequests = new ConcurrentHashMap<>();
    private final BufferedWriter writer;
    private final OutputStream outputStream;

    /** Serializes all pipe writes; a full pipe buffer must never tie up callers. */
    private final ThreadPoolExecutor writeExecutor = new ThreadPoolExecutor(1, 1,
            0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(MAX_QUEUED_WRITES), runnable -> {
                Thread thread = new Thread(runnable, "ACP-Writer");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private final WireLogger wireLogger;

    private volatile boolean running = true;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile long lastDataTime;
    private volatile String closeReason;
    private final AtomicInteger pendingPermissions = new AtomicInteger(0);

    public AcpProtocolClient(Process process) throws IOException {
        this(process.getInputStream(), process.getOutputStream());
    }

    /**
     * Transport seam: tests and embedders can drive the JSON-RPC framing over
     * arbitrary streams. The process constructor is only the production adapter.
     */
    AcpProtocolClient(InputStream inputStream, OutputStream outputStream) {
        this(inputStream, outputStream, new WireLogger(AcpSessionInfo.getInstance().getHarnessId()));
    }

    AcpProtocolClient(InputStream inputStream, OutputStream outputStream, WireLogger wireLogger) {
        this.inputStream = inputStream;
        this.outputStream = outputStream;
        this.writer = new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
        this.wireLogger = wireLogger;
    }

    public void start() {
        readerThread = new Thread(this::readLoop, "ACP-Reader");
        readerThread.setDaemon(true);
        readerThread.start();
        startWatchdog();
    }

    public void onNotification(String method, Consumer<JsonNode> listener) {
        notificationListeners.put(method, listener);
    }

    public void onRequest(String method, RequestHandler handler) {
        requestHandlers.put(method, handler);
    }

    public void setConnectionErrorHandler(Consumer<Throwable> handler) {
        this.connectionErrorHandler = handler;
    }

    public void setDisconnectionHandler(Runnable handler) {
        this.disconnectionHandler = handler;
    }

    public CompletableFuture<JsonNode> sendRequest(String method, Object params) {
        return sendRequest(method, params, 0, TimeUnit.MILLISECONDS);
    }

    public CompletableFuture<JsonNode> sendRequest(String method, Object params, long timeout, TimeUnit unit) {
        return doSendRequest(method, params, timeout, unit);
    }

    private CompletableFuture<JsonNode> doSendRequest(String method, Object params, long timeout, TimeUnit unit) {
        if (closed.get()) {
            return CompletableFuture.failedFuture(new IOException("Client closed"));
        }
        long id = nextId.getAndIncrement();
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        pendingRequests.put(id, future);
        if (timeout > 0 && unit != null) {
            requestIdleTimeouts.put(id, unit.toNanos(timeout));
        }
        if (isStreamedTurnMethod(method)) {
            String sid = extractSessionId(params);
            turnRequestSessions.put(id, sid != null ? sid : "");
        }

        // Re-check closed after put — if close() drained the map between
        // our top-level guard and this put, remove the orphaned future.
        if (closed.get()) {
            clearPendingRequest(id);
            future.completeExceptionally(new IOException("Client closed"));
            return future;
        }

        ObjectBuilder request = jsonRpc(method, id).put("params", params);

        // Send the request on the writer thread to avoid blocking the caller
        // (which may be EDT) on pipe I/O. If writer.flush() blocks because the
        // server's stdin pipe buffer is full, it must not freeze the UI.
        final long capturedId = id;
        String json;
        try {
            json = MAPPER.writeValueAsString(request);
        } catch (IOException e) {
            clearPendingRequest(capturedId);
            LOG.severe("Failed to serialize request method={0}, id={1}", method, capturedId, e);
            future.completeExceptionally(e);
            return future;
        }
        try {
            CompletableFuture.runAsync(() -> {
                if (closed.get()) {
                    clearPendingRequest(capturedId);
                    future.completeExceptionally(new IOException("Client closed"));
                    return;
                }
                long sendStart = System.nanoTime();
                try {
                    LOG.fine("[ACP] Sending request: {0}", method);
                    synchronized (writer) {
                        if (closed.get()) {
                            clearPendingRequest(capturedId);
                            future.completeExceptionally(new IOException("Client closed"));
                            return;
                        }
                        writer.write(json);
                        writer.newLine();
                        writer.flush();
                    }
                    touch();
                    long sendEnd = System.nanoTime();
                    long sendMs = (sendEnd - sendStart) / 1_000_000;
                    LOG.info("[ACP] Request {0} (id={1}) sent in {2}ms", method, capturedId, sendMs);
                    wireLogger.log(json);
                } catch (IOException e) {
                    clearPendingRequest(capturedId);
                    LOG.severe("IOException sending request method={0}, id={1}", method, capturedId, e);
                    future.completeExceptionally(e);
                    notifyConnectionError(e);
                }
            }, writeExecutor);
        } catch (RejectedExecutionException e) {
            clearPendingRequest(capturedId);
            future.completeExceptionally(rejectedWrite(e));
        }

        return future;
    }

    /** Fails a queued write honestly: closed is not the same as a harness that stopped reading. */
    private IOException rejectedWrite(RejectedExecutionException e) {
        if (closed.get()) {
            return new IOException("Client closed", e);
        }
        LOG.severe("Write queue full — the agent is not reading its input");
        return new IOException("Write queue full — the agent is not reading its input", e);
    }

    /**
     * True once {@link #close()} ran. Notifications posted after that are dropped
     * without writing, so a caller that needs delivery must check this first.
     */
    public boolean isClosed() {
        return closed.get();
    }

    public void sendNotification(String method, Object params) {
        if (closed.get()) return;
        ObjectBuilder notification = jsonRpc(method).put("params", params);

        String json;
        try {
            json = MAPPER.writeValueAsString(notification);
        } catch (IOException e) {
            LOG.severe("Failed to encode notification: {0}", method, e);
            return;
        }

        // Queue on the writer thread: a blocked pipe flush must not tie up the
        // caller (often the EDT).
        try {
            CompletableFuture.runAsync(() -> {
                if (closed.get()) return;
                try {
                    LOG.fine("[ACP] Sending notification: {0}", method);
                    synchronized (writer) {
                        if (closed.get()) return;
                        writer.write(json);
                        writer.newLine();
                        writer.flush();
                    }
                    touch();
                    wireLogger.log(json);
                } catch (IOException e) {
                    LOG.severe("Failed to send notification: {0}", method, e);
                    notifyConnectionError(e);
                }
            }, writeExecutor);
        } catch (RejectedExecutionException e) {
            if (!closed.get()) {
                LOG.severe("Write queue full; dropped notification {0}", method);
            }
        }
    }

    private void readLoop() {
        try (JsonParser parser = MAPPER.getFactory().createParser(inputStream)) {
            while (running && !parser.isClosed()) {
                JsonToken token = parser.nextToken();
                if (token == null) {
                    break;
                }
                if (token == JsonToken.START_ARRAY) {
                    boolean skipped;
                    try {
                        parser.skipChildren();
                        skipped = true;
                    } catch (Exception e) {
                        // A malformed batch must not tear down the connection
                        // when the parser can still find the batch end.
                        if (running) {
                            LOG.warn("Skipping malformed batch: {0}", ExceptionUtils.getMessage(e), e);
                        }
                        skipped = discardToBatchEnd(parser);
                    }
                    if (!skipped) {
                        break;
                    }
                    touch();
                    sendError(MAPPER.getNodeFactory().nullNode(), -32600,
                            "Invalid Request: batch messages are not supported");
                } else if (token == JsonToken.START_OBJECT) {
                    try {
                        JsonNode node = MAPPER.readTree(parser);
                        lastDataTime = System.nanoTime();
                        handleMessage(node);
                    } catch (Exception e) {
                        // Recover from a single malformed message instead of
                        // shutting down the entire connection.
                        if (running) {
                            LOG.warn("Skipping malformed message: {0}", ExceptionUtils.getMessage(e), e);
                        }
                    }
                }
            }
        } catch (Exception e) {
            if (running) {
                LOG.severe("JSON-RPC reader thread error", e);
                notifyConnectionError(e);
            } else {
                LOG.warn("JSON-RPC reader thread error after close: {0}", ExceptionUtils.getMessage(e));
            }
        } finally {
            if (!closed.get()) {
                notifyDisconnection();
            }
        }
    }

    /**
     * After a malformed batch array, discards tokens until the array's end so the
     * next top-level message can still be read. Bounded: some malformations (an
     * unquoted token, a truncated string) leave the parser expecting array commas
     * forever, consuming whatever follows — those return false and the caller
     * stops the loop instead.
     */
    private static boolean discardToBatchEnd(JsonParser parser) {
        for (int attempts = 0; attempts < 1_000; attempts++) {
            JsonToken token;
            try {
                token = parser.nextToken();
            } catch (Exception e) {
                continue;
            }
            if (token == null) {
                return false;
            }
            if (token == JsonToken.END_ARRAY) {
                return true;
            }
        }
        return false;
    }

    private void startWatchdog() {
        lastDataTime = System.nanoTime();
        watchdogRP = new RequestProcessor("ACP-Watchdog", 1, true);
        scheduleWatchdogCheck();
    }

    private void scheduleWatchdogCheck() {
        if (running && watchdogRP != null) {
            watchdogRP.post(this::checkIdleTimeout, 5000);
        }
    }

    void checkIdleTimeout() {
        if (!running) return;

        // Don't timeout while waiting for user to respond to a permission request
        if (pendingPermissions.get() > 0) {
            scheduleWatchdogCheck();
            return;
        }

        long now = System.nanoTime();
        long idleNanos = now - lastDataTime;

        // Global connection idle timeout (existing behavior)
        if (pendingRequests.isEmpty()) {
            scheduleWatchdogCheck();
            return;
        }

        // Check per-request idle timeouts
        List<Long> toFail = new ArrayList<>();
        for (Map.Entry<Long, CompletableFuture<JsonNode>> entry : pendingRequests.entrySet()) {
            Long id = entry.getKey();
            Long reqTimeout = requestIdleTimeouts.get(id);
            if (reqTimeout != null && reqTimeout > 0 && idleNanos >= reqTimeout) {
                toFail.add(id);
            }
        }
        for (Long id : toFail) {
            CompletableFuture<JsonNode> future = pendingRequests.remove(id);
            requestIdleTimeouts.remove(id);
            turnRequestSessions.remove(id);
            if (future != null) {
                LOG.warn("Request id={0} exceeded idle timeout, failing it.", id);
                future.completeExceptionally(new TimeoutException("Request idle timeout exceeded"));
            }
        }

        // If all were failed, return early
        if (pendingRequests.isEmpty()) {
            scheduleWatchdogCheck();
            return;
        }
        long timeout = PluginSettings.getSessionIdleTimeout();
        if (timeout <= 0) {
            scheduleWatchdogCheck();
            return;
        }
        if (idleNanos >= TimeUnit.SECONDS.toNanos(timeout)) {
            long idleSecs = TimeUnit.NANOSECONDS.toSeconds(idleNanos);
            int pending = pendingRequests.size();
            LOG.warn("Connection idle for {0}s with {1} pending request(s), closing",
                    idleSecs, pending);
            closeReason = "Connection idle for " + idleSecs + "s with "
                    + pending + " pending request(s)";
            close();
            notifyDisconnection();
            return;
        }
        scheduleWatchdogCheck();
    }

    public void touch() {
        lastDataTime = System.nanoTime();
    }

    /**
     * Marks one interactive client request (permission or elicitation) as pending or answered.
     * The watchdog is suppressed while any is pending; {@code pendingPermissions} is the
     * counter both kinds share.
     */
    public void setPermissionRequestPending(boolean pending) {
        if (pending) {
            pendingPermissions.incrementAndGet();
            touch(); // reset idle timer when the prompt opens
        } else {
            pendingPermissions.decrementAndGet();
            // Restart the idle clock on ANSWER, not just on open. The watchdog is
            // suppressed for the whole deliberation, so lastDataTime still points at
            // when the request ARRIVED. Without this, the instant suppression lifts the
            // accumulated idle time is applied retroactively to the still-in-flight
            // session/prompt and the watchdog fails it with a TimeoutException — killing
            // the turn the user just approved, within one watchdog tick. Reading a
            // permission or filling in a form carefully is not evidence of a dead server,
            // so the deliberation window must not count against the connection.
            touch();
        }
    }

    private void stopWatchdog() {
        if (watchdogRP != null) {
            watchdogRP.stop();
            watchdogRP = null;
        }
    }

    private void handleMessage(JsonNode node) {
        // Any incoming message proves the connection is alive
        touch();
        wireLogger.log(node);
        if (node.has("id")) {
            JsonNode idNode = node.get("id");
            if (node.has("method")) {
                if (idNode == null || idNode.isNull()) {
                    sendError(idNode, -32600, "Invalid Request: request id must not be null");
                    return;
                }
                // Incoming Request — the id may be a number OR a string (goose
                // sends UUID string ids). NEVER coerce it with asLong(): a
                // non-numeric id becomes 0 and echoing id=0 back leaves the
                // agent waiting forever for a matching response. Echo the id
                // JsonNode verbatim.
                String method = node.get("method").asText();
                JsonNode params = node.has("params") ? node.get("params") : MAPPER.createObjectNode();
                handleIncomingRequest(idNode, method, params);
            } else if (idNode.isNumber()) {
                // Response to Outgoing Request — our own ids are numeric.
                long id = idNode.asLong();
                String turnSession = turnRequestSessions.remove(id);
                CompletableFuture<JsonNode> future = pendingRequests.remove(id);
                requestIdleTimeouts.remove(id);
                if (future != null) {
                    if (turnSession != null) {
                        flushPendingNotices(turnSession);
                    }
                    if (node.has("error")) {
                        JsonNode errNode = node.get("error");
                        String errMsg = errNode.has("message") ? errNode.get("message").asText() : errNode.toString();
                        int code = errNode.has("code") ? errNode.get("code").asInt() : 0;
                        JsonNode data = errNode.has("data") ? errNode.get("data") : null;
                        // The harness's cause lives in error.data (Hermes' unknown_execution,
                        // goose's bare-string reasons); logging only the message drops it.
                        if (data == null || data.isNull()) {
                            LOG.warn("[ACP] Error response for id={0}: {1}", id, errMsg);
                        } else {
                            LOG.warn("[ACP] Error response for id={0}: {1} (data: {2})", id, errMsg,
                                    StringUtils.abbreviate(data.toString(), 400));
                        }
                        future.completeExceptionally(new AcpRpcException(code, errMsg, data));
                    } else if (node.has("result")) {
                        LOG.fine("[ACP] Received response for id={0}", id);
                        future.complete(node.get("result"));
                    } else {
                        future.complete(null);
                    }
                } else {
                    LOG.warn("Received response for unknown request id: {0}", id);
                }
            } else {
                LOG.info("Dropped response with non-numeric id: {0} payload={1}",
                        idNode.toString(), node);
            }
        } else if (node.has("method")) {
            // Incoming Notification
            String method = node.get("method").asText();
            JsonNode params = node.has("params") ? node.get("params") : MAPPER.createObjectNode();
            if ("$/cancel_request".equals(method)) {
                cancelInboundRequest(params);
                return;
            }
            Consumer<JsonNode> listener = notificationListeners.get(method);
            if (listener != null) {
                if ("session/update".equals(method)) {
                    deliverNotifications(listener, noticeSplitter.process(params), method);
                } else {
                    deliverNotification(listener, params, method);
                }
            } else {
                LOG.info("Dropped unknown notification method: {0} payload={1}", method, node);
            }
        } else {
            LOG.info("Dropped unknown JSON message: {0}", node);
        }
    }

    private void clearPendingRequest(long id) {
        pendingRequests.remove(id);
        requestIdleTimeouts.remove(id);
        turnRequestSessions.remove(id);
    }

    private static boolean isStreamedTurnMethod(String method) {
        return "session/prompt".equals(method)
                || "session/load".equals(method)
                || "session/resume".equals(method);
    }

    private static String extractSessionId(Object params) {
        if (params instanceof Map<?, ?> map) {
            Object sid = map.get("sessionId");
            return sid instanceof String s ? s : null;
        }
        if (params instanceof JsonNode node) {
            JsonNode sid = node.get("sessionId");
            return sid != null && sid.isTextual() ? sid.asText() : null;
        }
        return null;
    }

    private void flushPendingNotices(String turnSession) {
        List<JsonNode> flushed = turnSession.isEmpty()
                ? noticeSplitter.flushAll()
                : noticeSplitter.flushSession(turnSession);
        if (flushed.isEmpty()) {
            return;
        }
        Consumer<JsonNode> listener = notificationListeners.get("session/update");
        if (listener != null) {
            deliverNotifications(listener, flushed, "session/update");
        }
    }

    private static void deliverNotifications(Consumer<JsonNode> listener, List<JsonNode> items, String method) {
        for (JsonNode item : items) {
            deliverNotification(listener, item, method);
        }
    }

    private static void deliverNotification(Consumer<JsonNode> listener, JsonNode params, String method) {
        try {
            listener.accept(params);
        } catch (Exception e) {
            LOG.warn("Notification handler error for method: {0}", method, e);
        }
    }

    private void handleIncomingRequest(JsonNode idNode, String method, JsonNode params) {
        RequestHandler handler = requestHandlers.get(method);
        if (handler == null) {
            LOG.warn("No handler for request method: {0}", method);
            sendError(idNode, -32601, "Method not found: " + method);
            return;
        }

        // An elicitation form also blocks on a human answer: the idle watchdog must not
        // mistake a user filling it in for a dead server.
        boolean suspendsIdle = "session/request_permission".equals(method)
                || "elicitation/create".equals(method);
        if (suspendsIdle) setPermissionRequestPending(true);

        CompletableFuture<JsonNode> future;
        try {
            future = handler.handle(params);
        } catch (Exception ex) {
            if (suspendsIdle) setPermissionRequestPending(false);
            sendHandlerFailure(idNode, method, ex);
            return;
        }
        String inboundKey = requestKey(idNode);
        if (inboundKey != null) {
            inboundRequests.put(inboundKey, future);
        }

        // whenComplete (not async): the bookkeeping that clears pendingPermissions and
        // inboundRequests must not queue behind a blocked write. sendResponse/sendError
        // only enqueue, so the completing thread (often the EDT) never touches the pipe.
        // The returned future re-propagates a callback throw; exceptionally logs it once.
        AtomicBoolean handledFailure = new AtomicBoolean();
        future.whenComplete((result, ex) -> {
            if (inboundKey != null) {
                inboundRequests.remove(inboundKey, future);
            }
            if (ex != null) {
                handledFailure.set(true);
            }
            if (suspendsIdle) setPermissionRequestPending(false);
            if (findCause(ex, InboundRequestCancelled.class) != null) {
                // The peer withdrew the request ($/cancel_request): answer JSON-RPC's
                // request-cancelled code, which it ignores, instead of a decision.
                LOG.fine("Request {0} ({1}) cancelled by the agent", method, idNode.toString());
                sendError(idNode, -32800, "Request cancelled");
            } else if (ex != null) {
                sendHandlerFailure(idNode, method, ex);
            } else {
                sendResponse(idNode, result);
            }
        }).exceptionally(e -> {
            if (!handledFailure.get()) {
                LOG.warn("Response handler for request {0} threw after a normal result",
                        idNode.toString(), e);
            }
            return null;
        });
    }

    /**
     * Reports a failed inbound handler to the caller. {@link RequestRejectedException} is an
     * expected, client-facing denial (file policy, missing file): it is logged at FINE and its
     * message is returned to the harness, so it never surfaces as an IDE-level error. A wrapped
     * rejection still counts — futures built through {@code whenComplete} add a
     * {@code CompletionException} layer. Every other failure is a real bug and logs SEVERE.
     */
    private void sendHandlerFailure(JsonNode idNode, String method, Throwable ex) {
        RequestRejectedException rejection = findCause(ex, RequestRejectedException.class);
        if (rejection != null) {
            LOG.fine("Rejected request {0} ({1}): {2}", method, idNode.toString(),
                    rejection.getMessage());
            sendError(idNode, -32603, rejection.getMessage());
            return;
        }
        LOG.severe("Error handling request {0} ({1})", method, idNode.toString(), ex);
        sendError(idNode, -32603, ExceptionUtils.getRootCauseMessage(ex));
    }

    /**
     * Stops an incoming request whose peer no longer wants the answer (ACP
     * {@code $/cancel_request}, e.g. a steer superseding a permission dialog). The
     * handler's future completes with {@link InboundRequestCancelled}, so the pending
     * dialog closes through its own {@code whenComplete} and the watchdog stops
     * treating the permission as pending.
     */
    private void cancelInboundRequest(JsonNode params) {
        JsonNode requestId = params != null ? params.get("requestId") : null;
        String key = requestKey(requestId);
        CompletableFuture<JsonNode> pending = key != null ? inboundRequests.get(key) : null;
        if (pending == null) {
            LOG.fine("Ignoring $/cancel_request for unknown or finished request {0}", requestId);
            return;
        }
        pending.completeExceptionally(new InboundRequestCancelled());
    }

    /** Canonical registry key for a JSON-RPC id; null when the id is absent. */
    private static String requestKey(JsonNode id) {
        if (id == null || id.isNull() || id.isMissingNode()) {
            return null;
        }
        return (id.isTextual() ? "s:" : id.isNumber() ? "n:" : "o:") + id.asText();
    }

    /** First cause of {@code ex} of {@code type}, including {@code ex} itself. */
    private static <T extends Throwable> T findCause(Throwable ex, Class<T> type) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }

    /** Marker completing a handler future when the agent cancels its request. */
    private static final class InboundRequestCancelled extends RuntimeException {
        InboundRequestCancelled() {
            super("request cancelled by the agent");
        }
    }

    private void sendJsonMessage(Json message) {
        String json;
        try {
            json = MAPPER.writeValueAsString(message);
        } catch (IOException e) {
            LOG.severe("Failed to encode message", e);
            return;
        }
        try {
            writeExecutor.execute(() -> {
                try {
                    LOG.fine("[ACP] Sending: {0}", json);
                    synchronized (writer) {
                        if (closed.get()) return;
                        writer.write(json);
                        writer.newLine();
                        writer.flush();
                    }
                    wireLogger.log(json);
                } catch (IOException e) {
                    LOG.severe("Failed to write message", e);
                }
            });
        } catch (RejectedExecutionException e) {
            if (!closed.get()) {
                LOG.severe("Write queue full; dropped response");
            }
        }
    }

    private void sendResponse(JsonNode idNode, JsonNode result) {
        sendJsonMessage(jsonRpc()
                .put("id", idNode)
                .put("result", result != null ? result : obj()));
    }

    private void sendError(JsonNode idNode, int code, String message) {
        sendJsonMessage(jsonRpc()
                .put("id", idNode)
                .put("error", obj("code", code).put("message", message)));
    }

    private void notifyConnectionError(Throwable t) {
        if (connectionErrorHandler != null) {
            try {
                connectionErrorHandler.accept(t);
            } catch (Exception e) {
                LOG.warn("Connection error handler threw exception", e);
            }
        }
    }

    private void notifyDisconnection() {
        if (disconnectionHandler != null) {
            try {
                disconnectionHandler.run();
            } catch (Exception e) {
                LOG.warn("Disconnection handler threw exception", e);
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        running = false;
        stopWatchdog();
        // Stop accepting writes first: queued messages are discarded and an in-flight
        // write fails against the stream close below. The writer is a dedicated thread,
        // so a stuck pipe never holds a shared pool.
        writeExecutor.shutdownNow();
        closeQuietly(wireLogger);

        // Close the raw stream before taking the writer monitor: a flush stuck on a full
        // pipe holds that monitor, and closing the pipe is what unblocks it.
        // BufferedWriter is not thread-safe, so the writer itself is closed under its lock.
        closeQuietly(outputStream);
        synchronized (writer) {
            closeQuietly(writer);
        }
        closeQuietly(inputStream);

        // Interrupt reader thread — cancel() on RequestProcessor tasks does not
        // stop running threads, leaving them hung on blocking I/O indefinitely.
        if (readerThread != null) {
            readerThread.interrupt();
        }

        String reason = closeReason;
        int drainCount = (int) pendingRequests.values().stream().filter(f -> !f.isDone()).count();
        if (drainCount > 0) {
            LOG.warn("Closing client with {0} pending request(s)", drainCount);
        }
        pendingRequests.values().forEach(future -> {
            if (!future.isDone()) {
                future.completeExceptionally(new IOException(
                        reason != null ? reason : "Client closed"));
            }
        });
        // Notify disconnection before clearing maps so handlers can still access state
        notifyDisconnection();
        pendingRequests.clear();
        requestIdleTimeouts.clear();
        turnRequestSessions.clear();
        noticeSplitter.clear();
        notificationListeners.clear();
        requestHandlers.clear();
    }
}
