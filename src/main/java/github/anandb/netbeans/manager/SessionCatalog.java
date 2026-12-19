package github.anandb.netbeans.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.netbeans.api.project.Project;
import org.openide.util.Lookup;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.support.SessionTimestamps;

import static org.apache.commons.lang3.StringUtils.isBlank;

/** Fetches, normalizes, filters, sorts, and caps the session dropdown list. */
final class SessionCatalog {

    private static final Logger LOG = Logger.from(SessionCatalog.class);

    /** The dropdown shows the first page only; goose pages at 50, so cap the list at 20 rows. */
    private static final int SESSION_LIST_LIMIT = 20;

    private final ProcessManager processManager;
    private final SessionRpcClient rpcClient;
    private final SessionCacheManager cacheManager;
    private final SessionRetryCoordinator retryCoordinator;
    private final ObjectMapper mapper;

    SessionCatalog(ProcessManager processManager, SessionRpcClient rpcClient,
                   SessionCacheManager cacheManager, SessionRetryCoordinator retryCoordinator,
                   ObjectMapper mapper) {
        this.processManager = processManager;
        this.rpcClient = rpcClient;
        this.cacheManager = cacheManager;
        this.retryCoordinator = retryCoordinator;
        this.mapper = mapper;
    }

    CompletableFuture<List<Session>> getSessions(String directory) {
        return retryCoordinator.withStartupRetry("session/list", () -> getSessionsOnce(directory), 0);
    }

    private CompletableFuture<List<Session>> getSessionsOnce(String directory) {
        LOG.log(Level.FINE, "getSessions: called with directory={0}", directory);
        return processManager.whenReady()
                .thenCompose(v -> processManager.getToolExecutor().waitForReady())
                .orTimeout(60, TimeUnit.SECONDS)
                .thenCompose(v -> rpcClient.getSessions(directory, null))
                .thenApply(res -> parseSessionPage(res, directory))
                .thenApply(SessionCatalog::distinctById)
                .thenApply(SessionCatalog::rootSessionsOnly)
                .thenApply(sessions -> isBlank(directory)
                        ? sessions : retainSessionsForDirectories(sessions, List.of(directory)))
                .thenApply(SessionCatalog::sortByUpdatedAtDesc)
                .thenApply(SessionCatalog::limitSessions);
    }

    /**
     * Sorts sessions newest-first by {@code updatedAt}. Uses stable TimSort so rows with
     * equal or absent ({@code 0L}) timestamps preserve their existing order (for example
     * locally-tracked sessions ordered newest-first by
     * {@link github.anandb.netbeans.contract.SessionStore}).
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
            List<Session> rawSessions = mapper.readValue(sessionsNode.traverse(), new TypeReference<List<Session>>() {});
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

    CompletableFuture<List<Session>> getSessionsForDirectories(List<String> directories) {
        if (directories == null || directories.isEmpty()) {
            return CompletableFuture.completedFuture(new ArrayList<>());
        }
        LOG.fine("getSessionsForDirectories: querying {0} directories: {1}", directories.size(), directories);
        return getSessionsBatched(directories, 2, 0)
                .thenApply(SessionCatalog::distinctById)
                .thenApply(SessionCatalog::sortByUpdatedAtDesc)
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

    static List<String> openProjectDirectories() {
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
}
