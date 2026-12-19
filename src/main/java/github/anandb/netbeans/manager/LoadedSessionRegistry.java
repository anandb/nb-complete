package github.anandb.netbeans.manager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

import github.anandb.netbeans.model.SessionConfigOption;

/**
 * Tracks the sessions opened by the current ACP server process, their cached
 * config options, and sessions activated from the UI cache without a server
 * round-trip. All state is invalidated when the server generation changes.
 */
final class LoadedSessionRegistry {

    /** A load's resolved options plus whether the response carried a configOptions array. */
    record LoadedOptions(List<SessionConfigOption> options, boolean configOptionsOnWire) {
    }

    private final LongSupplier serverGeneration;
    private final Object lock = new Object();
    private String loadedSessionId;
    private final Set<String> loadedSessionIds = new HashSet<>();
    private long generation = -1;

    /** Last resolved config options per session for the current server generation. */
    private final Map<String, LoadedOptions> optionsBySession = new HashMap<>();

    /** Sessions activated from the UI cache without a {@code session/resume} round-trip. */
    private final Set<String> provisionalSessionIds = new HashSet<>();

    LoadedSessionRegistry(LongSupplier serverGeneration) {
        this.serverGeneration = serverGeneration;
    }

    void markLoaded(String sessionId) {
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            if (generation != gen) {
                resetForGeneration(gen);
            }
            loadedSessionId = sessionId;
            if (sessionId != null) {
                loadedSessionIds.add(sessionId);
                provisionalSessionIds.remove(sessionId);
            }
        }
    }

    boolean isLoaded(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            return generation == gen && loadedSessionIds.contains(sessionId);
        }
    }

    boolean isMostRecent(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            return sessionId.equals(loadedSessionId) && generation == gen;
        }
    }

    void forget(String sessionId) {
        if (sessionId == null) {
            return;
        }
        synchronized (lock) {
            loadedSessionIds.remove(sessionId);
            provisionalSessionIds.remove(sessionId);
            if (sessionId.equals(loadedSessionId)) {
                loadedSessionId = null;
            }
            optionsBySession.remove(sessionId);
        }
    }

    void clear() {
        synchronized (lock) {
            clearLocked();
        }
    }

    /** Clears caches when a new server generation started; returns true if anything was cleared. */
    boolean clearIfGenerationChanged() {
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            if (generation != -1 && generation != gen) {
                clearLocked();
                return true;
            }
            return false;
        }
    }

    void rememberOptions(String sessionId, List<SessionConfigOption> options, boolean configOptionsOnWire) {
        if (sessionId == null || options == null) {
            return;
        }
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            if (generation != gen) {
                resetForGeneration(gen);
            }
            optionsBySession.put(sessionId, new LoadedOptions(List.copyOf(options), configOptionsOnWire));
        }
    }

    LoadedOptions cachedOptions(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            return generation == gen ? optionsBySession.get(sessionId) : null;
        }
    }

    void updateOptionValue(String sessionId, String optionId, String category, String newValue) {
        if (sessionId == null || newValue == null || (optionId == null && category == null)) {
            return;
        }
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            if (generation != gen) {
                return;
            }
            LoadedOptions existing = optionsBySession.get(sessionId);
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
                optionsBySession.put(sessionId,
                        new LoadedOptions(List.copyOf(updated), existing.configOptionsOnWire()));
            }
        }
    }

    /** Merges a live config_option_update snapshot into the cached options. */
    void mergeOptions(String sessionId, List<SessionConfigOption> incoming) {
        if (sessionId == null || incoming == null || incoming.isEmpty()) {
            return;
        }
        long gen = serverGeneration.getAsLong();
        synchronized (lock) {
            if (generation != gen) {
                return;
            }
            LoadedOptions existing = optionsBySession.get(sessionId);
            if (existing == null || existing.options() == null) {
                return;
            }
            Map<String, SessionConfigOption> merged = new LinkedHashMap<>();
            for (SessionConfigOption opt : existing.options()) {
                if (opt != null && opt.id() != null) {
                    merged.put(opt.id(), opt);
                }
            }
            for (SessionConfigOption opt : incoming) {
                if (opt != null && opt.id() != null) {
                    merged.put(opt.id(), opt);
                }
            }
            optionsBySession.put(sessionId,
                    new LoadedOptions(List.copyOf(merged.values()), existing.configOptionsOnWire()));
        }
    }

    void markProvisional(String sessionId) {
        if (sessionId == null) {
            return;
        }
        synchronized (lock) {
            provisionalSessionIds.add(sessionId);
        }
    }

    void clearProvisional(String sessionId) {
        if (sessionId == null) {
            return;
        }
        synchronized (lock) {
            provisionalSessionIds.remove(sessionId);
        }
    }

    boolean consumeProvisional(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        synchronized (lock) {
            return provisionalSessionIds.remove(sessionId);
        }
    }

    private void clearLocked() {
        loadedSessionId = null;
        loadedSessionIds.clear();
        optionsBySession.clear();
        provisionalSessionIds.clear();
        generation = -1;
    }

    private void resetForGeneration(long gen) {
        loadedSessionId = null;
        loadedSessionIds.clear();
        optionsBySession.clear();
        provisionalSessionIds.clear();
        generation = gen;
    }
}
