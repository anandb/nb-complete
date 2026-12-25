package github.anandb.netbeans.contract;

import github.anandb.netbeans.stereotype.HexagonalPort;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.Harness;

/**
 * Control interface for the ACP process and message sending.
 * UI layer should depend on this interface rather than the concrete ProcessManager.
 */
@HexagonalPort
public interface ProcessControl {

    /** Ensures the server process is started. */
    void ensureStarted();

    /** Restarts the server process. */
    void restartServer();

    /** Sends a chat message and returns the response. */
    CompletableFuture<JsonNode> sendMessage(String sessionId, String text, Map<String, Object> context);

    /** Sends a chat message with additional blocks. */
    CompletableFuture<JsonNode> sendMessage(String sessionId, String text, Map<String, Object> context, List<Map<String, Object>> additionalBlocks);

    /** Returns the harness's active run id for a session, or null when no run is active. */
    String getActiveRunId(String sessionId);

    /**
     * Adds user input to the running turn through the harness's steering extension
     * ({@code _goose/unstable/session/steer}) instead of starting a new turn.
     * The returned future fails when no run is active.
     */
    CompletableFuture<JsonNode> steerMessage(String sessionId, String text, List<Map<String, Object>> additionalBlocks);

    /**
     * Whether the agent advertised the cross-adapter {@code _session/steering} extension in the
     * {@code initialize} handshake ({@code _meta.steering.supported}). Per connection: false
     * before the handshake completes and after a restart until the new process answers.
     */
    boolean supportsSessionSteering();

    /**
     * Adds user input to the running turn through {@code _session/steering}, the extension shared
     * by claude-agent-acp and several pi ACP adapters. The reply's {@code outcome} says whether
     * the message joined the turn ({@code injected}) or the turn had already ended
     * ({@code promptRequired}, {@code startedNewTurn}).
     */
    CompletableFuture<JsonNode> steerSession(String sessionId, String text, List<Map<String, Object>> additionalBlocks);

    /**
     * Adds user input to the running turn through Grok Build's {@code x.ai/interject}
     * extension. The reply is {@code {status:"queued"}}; the session actor drains the
     * interjection at the next safe point. Needs no run id.
     */
    CompletableFuture<JsonNode> interjectMessage(String sessionId, String text, List<Map<String, Object>> additionalBlocks);

    /**
     * Whether the agent advertised Dirac's {@code dev.dirac/whisper} guidance notification
     * in the {@code initialize} handshake
     * ({@code agentCapabilities._meta["dev.dirac/whisper"]}). Per connection: false before
     * the handshake completes and after a restart until the new process answers.
     */
    boolean supportsWhisperSteering();

    /**
     * Adds text to the running turn through {@code dev.dirac/whisper}. The notification has
     * no reply and carries no attachment blocks.
     *
     * @return false when the connection is gone (never started or already closed). The write
     *         itself is asynchronous and acceptance arrives later on
     *         {@code dev.dirac/steering_status}, so true only means it was queued for writing.
     */
    boolean whisperMessage(String sessionId, String text);

    /**
     * Whether the agent advertised Kiro's {@code _session/steer} notification
     * in {@code agentCapabilities._meta.kiro.extensionMethods} during the
     * {@code initialize} handshake. Per connection: false before the handshake
     * completes and after a restart until the new process answers.
     */
    boolean supportsKiroSteering();

    /**
     * Adds text to the running turn through Kiro's {@code _session/steer} notification.
     * Sent without a JSON-RPC {@code id} so the server's {@code end_turn} reply never
     * reaches the client. Carries no attachment blocks.
     *
     * @return false when the connection is gone (never started or already closed).
     */
    boolean kiroSteerMessage(String sessionId, String text);

    /** Stops the current message being processed. */
    CompletableFuture<Void> stopMessage(String sessionId);

    /** Returns a future that completes when the server is ready. */
    CompletableFuture<Void> whenReady();

    /** Touches the connection to prevent idle timeout. */
    void touchConnection();

    /** Returns the tool executor for MCP operations. */
    ToolExecutor getToolExecutor();

    /** Returns the slash command interceptor. */
    SlashCommandInterceptor getSlashCommandInterceptor();

    /** Sets the permission handler for file access permissions. */
    void setPermissionHandler(PermissionHandler handler);

    /** Sets the status listener for status messages. */
    void setStatusListener(Consumer<String> listener);

    /** Sets the crash handler for server crash notifications. */
    void setCrashHandler(Runnable handler);

    /** Returns the list of available slash commands. */
    List<SessionUpdate.AvailableCommand> getAvailableCommands();

    /** Shuts down the server process and releases resources. */
    void shutdown();

    /** Registers a listener invoked when the harness is resolved after the
     *  {@code initialize} handshake. Fires once per server start. */
    void setHarnessListener(Consumer<Harness> listener);

    /**
     * Returns the resolved harness with capability flags. Returns
     * {@link HarnessCatalog#UNKNOWN} until the handshake completes.
     */
    Harness getCapabilities();

    /** True when the current connection negotiated ACP v2. */
    default boolean isAcpV2() {
        return false;
    }

    /**
     * Whether the current agent advertised client-provided {@code systemPrompt} support
     * in the {@code initialize} handshake.
     */
    default boolean supportsSystemPrompt() {
        return false;
    }

    /**
     * Whether the current agent advertised {@code promptCapabilities.embeddedContext}
     * in the {@code initialize} handshake. False before the handshake completes and
     * after a restart until the new process answers.
     */
    boolean supportsEmbeddedContext();

    /** Whether the current agent advertised {@code promptCapabilities.image}. */
    boolean supportsImagePrompts();

    /** Whether the current agent advertised {@code promptCapabilities.audio}. */
    boolean supportsAudioPrompts();

    /**
     * Consumes a short-lived one-shot file-access approval granted via a recent
     * {@code session/request_permission} confirmation for {@code sessionId}, {@code path},
     * and operation direction ({@code write}).
     *
     * @return {@code true} when an unexpired matching approval existed and was consumed
     */
    default boolean consumeFileAccessApproval(String sessionId, String path, boolean write) {
        return false;
    }

    /**
     * Records a short-lived pending file-access escalation request so an incoming
     * {@code session/request_permission} within the handshake window can correlate with it.
     */
    default void recordFileAccessPending(String sessionId, String path, boolean write) {
    }

    /** Generation of the current (or most recent) server process; 0 before the first start. */
    default long serverGeneration() {
        return 0L;
    }
}
