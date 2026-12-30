package github.anandb.netbeans.manager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.pattern.PreambleBlockPattern;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.model.Harness;


/**
 * Handles all session-related RPC calls to the ACP server.
 * Extracted from SessionManager to isolate transport-layer logic.
 */
final class SessionRpcClient {

    private static final Logger LOG = Logger.from(SessionRpcClient.class);

    private final ProcessManager processManager;
    private final Supplier<String> systemPromptSupplier;

    /** Whether the most recent {@code session/new} actually carried the system prompt. */
    private volatile boolean lastCreateAttachedSystemPrompt;

    SessionRpcClient(ProcessManager processManager) {
        this(processManager, PreambleSender::fullPreamble);
    }

    SessionRpcClient(ProcessManager processManager, Supplier<String> systemPromptSupplier) {
        this.processManager = processManager;
        this.systemPromptSupplier = systemPromptSupplier != null
                ? systemPromptSupplier : PreambleSender::fullPreamble;
    }


    CompletableFuture<JsonNode> getSessions(String directory) {
        return getSessions(directory, null);
    }

    /**
     * One page of {@code session/list}: {@code cursor} is the previous page's
     * {@code nextCursor}, or null for the first page. Harnesses that do not paginate
     * ignore the cursor and answer a single page.
     */
    CompletableFuture<JsonNode> getSessions(String directory, String cursor) {
        Map<String, Object> params = new HashMap<>();
        if (directory != null && !directory.isEmpty()) {
            params.put("cwd", directory);
        }
        if (cursor != null && !cursor.isBlank()) {
            params.put("cursor", cursor);
        }
        return processManager.sendRequest("session/list", params, 60, TimeUnit.SECONDS);
    }

    /** goose's retitle extension: ACP has no rename, and the name must survive a reload. */
    CompletableFuture<JsonNode> renameSession(String sessionId, String title) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        params.put("title", title);
        return processManager.sendRequest("_goose/unstable/session/rename", params, 30, TimeUnit.SECONDS);
    }

    /** goose's context-window breakdown; makes no model call. */
    CompletableFuture<JsonNode> reportContext(String sessionId) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        return processManager.sendRequest("_goose/unstable/context/report", params, 30, TimeUnit.SECONDS);
    }

    /** goose's live working-directory move: no process restart, no terminated sessions. */
    CompletableFuture<JsonNode> updateWorkingDirectory(String sessionId, String directory) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        params.put("workingDir", directory);
        return processManager.sendRequest("_goose/unstable/session/working-dir/update", params,
                60, TimeUnit.SECONDS);
    }

    /** Standard {@code session/delete}; the caller gates on the advertised capability. */
    CompletableFuture<JsonNode> deleteSession(String sessionId) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        return processManager.sendRequest("session/delete", params, 30, TimeUnit.SECONDS);
    }

    /**
     * The {@code mcpServers} value for a session request: the editor tool servers when the
     * harness accepts them and the caller wants them, otherwise an empty list. HTTP and SSE
     * entries are sent only when the agent advertised the matching transport capability;
     * stdio is the ACP baseline and needs no capability.
     */
    private Object mcpServers(boolean editorMcp) {
        if (!editorMcp || !caps().sendsMcpServerConfig()) {
            return List.of();
        }
        List<Map<String, Object>> servers = processManager.getToolExecutor().getServerConfig();
        if (processManager.isAcpV2()) {
            return filterMcpServersForV2(servers, processManager.supportsMcpHttp());
        }
        return filterMcpServersByTransport(servers,
                processManager.supportsMcpHttp(), processManager.supportsMcpSse());
    }

    /**
     * v2 requires a {@code type} discriminator on every server, drops SSE, and
     * requires an absolute stdio command. Keep the entries the agent advertised.
     */
    static List<Map<String, Object>> filterMcpServersForV2(
            List<Map<String, Object>> servers, boolean httpSupported) {
        return filterServers(servers, server -> {
            Map<String, Object> copy = new HashMap<>(server);
            Object type = copy.get("type");
            if (type == null || type.toString().isBlank()) {
                type = "stdio";
                copy.put("type", type);
            }
            if ("sse".equals(type)) {
                return null;
            }
            if ("http".equals(type)) {
                return httpSupported ? copy : null;
            }
            if (!"stdio".equals(type)) {
                return null;
            }
            Object command = copy.get("command");
            if (!(command instanceof String cmd) || cmd.isBlank()) {
                return null;
            }
            if (!new File(cmd).isAbsolute()) {
                LOG.warn("Dropping v2 stdio MCP server with relative command: {0}", cmd);
                return null;
            }
            return copy;
        });
    }

    /**
     * Keeps the MCP server entries whose transport the agent advertised. ACP requires stdio
     * support from every agent; HTTP and SSE are optional capabilities.
     */
    static List<Map<String, Object>> filterMcpServersByTransport(
            List<Map<String, Object>> servers, boolean httpSupported, boolean sseSupported) {
        return filterServers(servers, server -> {
            Object type = server.get("type");
            if ("http".equals(type) && !httpSupported) {
                return null;
            }
            if ("sse".equals(type) && !sseSupported) {
                return null;
            }
            return server;
        });
    }

    /** Applies {@code transform} to each non-null entry, keeping the non-null results in order. */
    private static List<Map<String, Object>> filterServers(List<Map<String, Object>> servers,
            Function<Map<String, Object>, Map<String, Object>> transform) {
        if (servers == null || servers.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> accepted = new ArrayList<>(servers.size());
        for (Map<String, Object> server : servers) {
            if (server == null) {
                continue;
            }
            Map<String, Object> kept = transform.apply(server);
            if (kept != null) {
                accepted.add(kept);
            }
        }
        return accepted;
    }

    /** Builds the ACP {@code systemPrompt} parameter in {@code append} mode, or null when empty. */
    static Map<String, Object> systemPromptParam(String preambleText) {
        if (preambleText == null || preambleText.isBlank()) {
            return null;
        }
        return Map.of(
                "mode", "append",
                "content", List.of(Map.of("type", "text", "text", preambleText)));
    }

    /** Builds Antigravity's {@code _meta.antigravity.systemPrompt.append} block, or null when empty. */
    static Map<String, Object> antigravitySystemPromptMeta(String preambleText) {
        if (preambleText == null || preambleText.isBlank()) {
            return null;
        }
        return Map.of("antigravity", Map.of("systemPrompt", Map.of("append", preambleText)));
    }

    /**
     * Builds the bare {@code _meta.systemPrompt} block in append mode, or null when empty.
     * {@code @automatalabs/pi-acp} (and claude-agent-acp) reads this shape on session requests;
     * it accepts {@code append}/{@code replace} strings and rejects other keys.
     */
    static Map<String, Object> metaSystemPromptMeta(String preambleText) {
        if (preambleText == null || preambleText.isBlank()) {
            return null;
        }
        return Map.of("systemPrompt", Map.of("append", preambleText));
    }

    /**
     * Attaches {@code systemPrompt} when advertised: the standard parameter, Antigravity's
     * vendor {@code _meta} block, or the bare {@code _meta.systemPrompt} block Pi and
     * claude-agent-acp read.
     *
     * @return true when a parameter was actually attached (capability advertised and text non-blank)
     */
    private boolean attachSystemPrompt(Map<String, Object> params) {
        boolean standard = processManager.supportsStandardSystemPrompt();
        boolean antigravity = processManager.supportsAntigravitySystemPrompt();
        boolean meta = processManager.supportsMetaSystemPrompt();
        if (!standard && !antigravity && !meta && !processManager.supportsSystemPrompt()) {
            return false;
        }
        String preamble = systemPromptSupplier.get();
        if (preamble == null || preamble.isBlank()) {
            return false;
        }
        // Wrap like the prompt-chunk transport so every sent preamble starts with
        // the BEGIN marker and replay/export can strip it without rendered-text matching.
        String wrapped = PreambleBlockPattern.wrap(preamble.trim());
        if (standard || (!antigravity && !meta)) {
            params.put("systemPrompt", systemPromptParam(wrapped));
        } else if (antigravity) {
            params.put("_meta", antigravitySystemPromptMeta(wrapped));
        } else {
            params.put("_meta", metaSystemPromptMeta(wrapped));
        }
        return true;
    }

    /** Standard {@code session/fork}; the caller gates on the advertised capability. */
    CompletableFuture<JsonNode> forkSession(String sessionId, String cwd) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        if (cwd != null) {
            params.put("cwd", cwd);
        }
        params.put("mcpServers", mcpServers(true));
        attachSystemPrompt(params);
        return processManager.sendRequest("session/fork", params, 2, TimeUnit.MINUTES);
    }

    /** Standard {@code session/resume}; the caller gates on the advertised capability. */
    CompletableFuture<JsonNode> resumeSession(String sessionId, String cwd) {
        return resumeSession(sessionId, cwd, true);
    }

    /**
     * @param editorMcp false attaches read-only: an empty {@code mcpServers} list keeps the
     *                  servers the session already has instead of applying an MCP policy
     *                  mutation (Hermes' gateway refuses that mutation while a lost turn
     *                  blocks the session).
     */
    CompletableFuture<JsonNode> resumeSession(String sessionId, String cwd, boolean editorMcp) {
        return resumeSession(sessionId, cwd, editorMcp, false);
    }

    /**
     * @param replayFromStart v2 only: request the full transcript replay with
     *                        {@code replayFrom: {type:"start"}}.
     */
    CompletableFuture<JsonNode> resumeSession(String sessionId, String cwd, boolean editorMcp,
                                              boolean replayFromStart) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        params.put("cwd", cwd);
        params.put("mcpServers", mcpServers(editorMcp));
        if (editorMcp) {
            attachSystemPrompt(params);
        }
        if (processManager.isAcpV2() && replayFromStart) {
            params.put("replayFrom", Map.of("type", "start"));
        }
        return processManager.sendRequest("session/resume", params, 2, TimeUnit.MINUTES);
    }

    CompletableFuture<JsonNode> createSession(String cwd) {
        Map<String, Object> params = new HashMap<>();
        params.put("cwd", cwd);
        params.put("mcpServers", mcpServers(true));
        lastCreateAttachedSystemPrompt = attachSystemPrompt(params);
        return processManager.sendRequest("session/new", params, 60, TimeUnit.SECONDS);
    }

    /** Whether the most recent {@code session/new} actually carried the system prompt. */
    boolean lastCreateAttachedSystemPrompt() {
        return lastCreateAttachedSystemPrompt;
    }

    CompletableFuture<JsonNode> loadSessionFromServer(String sessionId, String cwd) {
        return loadSessionFromServer(sessionId, cwd, true);
    }

    /**
     * @param editorMcp false attaches read-only: an empty {@code mcpServers} list keeps the
     *                  servers the session already has instead of applying an MCP policy
     *                  mutation (Hermes' gateway refuses that mutation while a lost turn
     *                  blocks the session).
     */
    CompletableFuture<JsonNode> loadSessionFromServer(String sessionId, String cwd, boolean editorMcp) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        if (cwd != null) {
            params.put("cwd", cwd);
        }
        params.put("mcpServers", mcpServers(editorMcp));
        if (editorMcp) {
            attachSystemPrompt(params);
        }
        return processManager.sendRequest("session/load", params, 2, TimeUnit.MINUTES);
    }

    /**
     * Cancels, then closes a session ahead of {@code session/load}, as ACP requires
     * for an agent that advertises {@code sessionCapabilities.close}. A no-op when
     * the agent does not advertise it — calling {@code session/close} unadvertised
     * is forbidden — and it never fails the load that follows.
     */
    CompletableFuture<Void> closeBeforeLoad(String sessionId) {
        if (!processManager.isSessionCloseSupported()) {
            LOG.fine("closeBeforeLoad: agent does not advertise session/close; skipping {0}", sessionId);
            return CompletableFuture.completedFuture(null);
        }
        // Cancel first so close cannot race a turn still in flight; the
        // notification is written ahead of the close request on the same pipe.
        // Through stopMessage() (not sendNotification) so the session's run id and
        // pending steer echoes go with the cancelled turn: a later steer must not
        // carry an expectedRunId the new process/run never issued.
        processManager.stopMessage(sessionId);
        return processManager.sendRequest("session/close", Map.of("sessionId", sessionId), 30, TimeUnit.SECONDS)
                .thenAccept(res -> LOG.fine("closeBeforeLoad: session/close completed for {0}", sessionId))
                .exceptionally(ex -> {
                    LOG.fine("closeBeforeLoad: session/close failed for {0}: {1}",
                            sessionId, ExceptionUtils.getRootCauseMessage(ex));
                    return null;
                });
    }

    CompletableFuture<JsonNode> setSessionConfigOption(String sessionId, String configId, String value) {
        Map<String, Object> params = new HashMap<>();
        params.put("sessionId", sessionId);
        params.put("configId", configId);
        if (processManager.isAcpV2()) {
            params.put("type", "id");
        }
        params.put("value", value);
        return processManager.sendRequest("session/set_config_option", params, 30, TimeUnit.SECONDS);
    }

    CompletableFuture<JsonNode> setSessionConfigOption(String sessionId, String configId, boolean value) {
        return processManager.sendRequest("session/set_config_option", Map.of(
                "sessionId", sessionId,
                "configId", configId,
                "type", "boolean",
                "value", value
        ), 30, TimeUnit.SECONDS);
    }

    CompletableFuture<JsonNode> setSessionMode(String sessionId, String modeId) {
        return processManager.sendRequest("session/set_mode", Map.of(
                "sessionId", sessionId,
                "modeId", modeId
        ), 30, TimeUnit.SECONDS);
    }

    CompletableFuture<JsonNode> setSessionModel(String sessionId, String modelId) {
        return processManager.sendRequest("session/set_model", Map.of(
                "sessionId", sessionId,
                "modelId", modelId
        ), 30, TimeUnit.SECONDS);
    }

    private Harness caps() {
        return processManager.getCapabilities();
    }
}
