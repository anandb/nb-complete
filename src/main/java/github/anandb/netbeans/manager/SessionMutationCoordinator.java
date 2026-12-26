package github.anandb.netbeans.manager;

import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.openide.util.NbBundle.getMessage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.manager.strategy.MessageTypeRegistry;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionMetadata;
import github.anandb.netbeans.support.Logger;

/**
 * Session mutations initiated from the UI: rename (local title plus the goose
 * retitle extension), fork, working-directory change, and delete. Extracted
 * from {@code SessionManager}, which delegates its contract methods here; the
 * refresh/close/custom-title hooks and the current-session and agent-name
 * suppliers stay with the manager.
 */
final class SessionMutationCoordinator {

    private static final Logger LOG = Logger.from(SessionMutationCoordinator.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private final ProcessManager processManager;
    private final SessionRpcClient rpcClient;
    private final LoadedSessionRegistry loadedSessions;
    private final SessionCacheManager cacheManager;
    private final SessionMetadataStore metadata;
    private final SessionEventBus events;
    private final Runnable refreshSessions;
    private final Runnable closeSession;
    private final BiConsumer<String, String> setCustomTitle;
    private final Supplier<String> currentSessionId;
    private final BooleanSupplier tracksSessionsLocally;
    private final Supplier<String> agentName;

    SessionMutationCoordinator(ProcessManager processManager,
                               SessionRpcClient rpcClient,
                               LoadedSessionRegistry loadedSessions,
                               SessionCacheManager cacheManager,
                               SessionMetadataStore metadata,
                               SessionEventBus events,
                               Runnable refreshSessions,
                               Runnable closeSession,
                               BiConsumer<String, String> setCustomTitle,
                               Supplier<String> currentSessionId,
                               BooleanSupplier tracksSessionsLocally,
                               Supplier<String> agentName) {
        this.processManager = processManager;
        this.rpcClient = rpcClient;
        this.loadedSessions = loadedSessions;
        this.cacheManager = cacheManager;
        this.metadata = metadata;
        this.events = events;
        this.refreshSessions = refreshSessions;
        this.closeSession = closeSession;
        this.setCustomTitle = setCustomTitle;
        this.currentSessionId = currentSessionId;
        this.tracksSessionsLocally = tracksSessionsLocally;
        this.agentName = agentName;
    }

    void renameSession(String sessionId, String newTitle) {
        if (isBlank(newTitle)) {
            return;
        }
        String trimmedTitle = newTitle.trim();
        setCustomTitle.accept(sessionId, trimmedTitle);
        renameOnServer(sessionId, trimmedTitle);
        // Update the cached session title so in-memory state is consistent
        Session s = cacheManager.getCachedSession(sessionId);
        if (s != null) {
            Session updated = s.toBuilder().title(trimmedTitle).build();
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
            cacheManager.setCachedSessions(updatedList, agentName.get(), tracksSessionsLocally.getAsBoolean());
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

    boolean canDeleteSession() {
        return processManager.isSessionDeleteSupported();
    }

    boolean canForkSession() {
        return processManager.isSessionForkSupported();
    }

    CompletableFuture<String> forkSession(String sessionId) {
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
            refreshSessions.run();
            return forkedId;
        });
    }

    /**
     * Puts a fork into the local session list. A harness without {@code session/list}
     * cannot report the fork later, so the next list refresh would drop it and switch
     * the user away; the metadata row also gives the load path its cwd.
     */
    private void registerForkedSession(String parentId, String forkedId, JsonNode response, String cwd) {
        if (!tracksSessionsLocally.getAsBoolean()) {
            return;
        }
        Session parent = cacheManager.getCachedSession(parentId);
        String parentTitle = parent != null && !isBlank(parent.title()) ? parent.title() : parentId;
        String title = getMessage(SessionMutationCoordinator.class, "LBL_ForkTitle", parentTitle);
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
        cacheManager.addLocallyCreated(forked, agentName.get());
        metadata.update(forkedId, m -> new SessionMetadata(title, m.usage(), m.hidden(), directory));
    }

    /** Cached working directory for a session, or null when the cache has no entry. */
    private String cachedSessionCwd(String sessionId) {
        Session cached = cacheManager.getCachedSession(sessionId);
        return cached != null ? cached.cwd() : null;
    }

    boolean canChangeWorkingDirectory() {
        return processManager.getCapabilities().supportsWorkingDirUpdate();
    }

    CompletableFuture<Boolean> changeWorkingDirectory(String sessionId, String directory) {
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
                cacheManager.setCachedSessions(updatedList, agentName.get(), tracksSessionsLocally.getAsBoolean());
            }
            metadata.update(sessionId, m -> new SessionMetadata(m.title(), m.usage(), m.hidden(), directory));
            return true;
        });
    }

    CompletableFuture<Boolean> deleteSession(String sessionId) {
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
        boolean wasCurrent = sessionId.equals(currentSessionId.get());
        if (wasCurrent) {
            closeSession.run();
        } else {
            events.sessionEvicted(sessionId);
        }
        MessageTypeRegistry.invalidateSession(sessionId);
        List<Session> remaining = cacheManager.getCachedSessions().stream()
                .filter(s -> !sessionId.equals(s.id()))
                .toList();
        cacheManager.setCachedSessions(remaining, agentName.get(), tracksSessionsLocally.getAsBoolean());
        events.sessionListUpdated(remaining);
    }
}
