package github.anandb.netbeans.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;

import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.Session;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ModelIdNormalizer;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Coordinates session config/model options, effective model attribution, and
 * the one-time bootstrap model selection for harnesses like Junie.
 */
final class SessionOptionsCoordinator {

    private static final Logger LOG = Logger.from(SessionOptionsCoordinator.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    /**
     * Model id per session, learned from the {@code model} config option. Harnesses
     * that report the model as a config option (goose-style, e.g. omp) send neither
     * a {@code models} object nor {@code session/set_model}, so the session record
     * alone cannot answer {@link #getSessionModelId}.
     */
    private final Map<String, String> modelBySession = new ConcurrentHashMap<>();

    /** Sessions whose bootstrap model was already requested (one request per session). */
    private final Set<String> bootstrapModelRequested = ConcurrentHashMap.newKeySet();

    private final ProcessManager processManager;
    private final SessionRpcClient rpcClient;
    private final LoadedSessionRegistry loadedSessions;
    private final SessionCacheManager cacheManager;
    private final SessionMetadataStore metadata;
    private final SessionEventBus events;
    private final Supplier<String> currentSessionId;

    SessionOptionsCoordinator(ProcessManager processManager,
                              SessionRpcClient rpcClient,
                              LoadedSessionRegistry loadedSessions,
                              SessionCacheManager cacheManager,
                              SessionMetadataStore metadata,
                              SessionEventBus events,
                              Supplier<String> currentSessionId) {
        this.processManager = processManager;
        this.rpcClient = rpcClient;
        this.loadedSessions = loadedSessions;
        this.cacheManager = cacheManager;
        this.metadata = metadata;
        this.events = events;
        this.currentSessionId = currentSessionId;
    }

    /** Returns the model id currently in force for the session, or null. */
    String getSessionModelId(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        // Prefer the explicitly recorded model: it is updated on every model
        // switch, whereas models()/configOptions() carry the snapshot taken at
        // session/new or session/load and go stale after set_model.
        String modelId = modelBySession.get(sessionId);
        Session session = cacheManager.getCachedSession(sessionId);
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

    CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, String value) {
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
        return dispatchConfigOption(sessionId, configId, value,
                () -> rpcClient.setSessionConfigOption(sessionId, configId, value));
    }

    /**
     * Sets a boolean config option with the ACP {@code {type:"boolean", value:bool}}
     * payload. Never routes through {@code session/set_model}; booleans are toggles.
     */
    CompletableFuture<Void> setSessionConfigOption(String sessionId, String configId, boolean value) {
        Harness caps = processManager.getCapabilities();
        if (caps != null && !caps.supportsSessionSetConfigOption()) {
            LOG.fine("Harness does not support session/set_config_option, skipping config {0}", configId);
            return CompletableFuture.completedFuture(null);
        }
        return dispatchConfigOption(sessionId, configId, Boolean.toString(value),
                () -> rpcClient.setSessionConfigOption(sessionId, configId, value));
    }

    /** Sends one config option and applies/reports its response. */
    private CompletableFuture<Void> dispatchConfigOption(String sessionId, String configId, String value,
            Supplier<CompletableFuture<JsonNode>> send) {
        return send.get()
                .thenApply(res -> applyConfigOptionResponse(sessionId, configId, value, res))
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        // A rejected config value is an expected, recoverable outcome
                        // (e.g. the server does not accept the selected effort level).
                        // Log the message WITHOUT the Throwable — passing it routes the
                        // record to NetBeans' Exceptions/Notifications panel.
                        LOG.warn("Failed to set config {0}: {1}", configId, SessionErrors.rootMessage(ex));
                    }
                });
    }

    /** Applies the config snapshot a {@code session/set_config_option} response carries. */
    private Void applyConfigOptionResponse(String sessionId, String configId, String value, JsonNode res) {
        if (res != null && res.has("configOptions")) {
            try {
                List<SessionConfigOption> configOptions = MAPPER.convertValue(
                        res.get("configOptions"), new TypeReference<List<SessionConfigOption>>() {});
                loadedSessions.rememberOptions(sessionId, configOptions, true);
                if (sessionId.equals(currentSessionId.get())) {
                    notifySessionLoaded(sessionId, configOptions, false, true);
                }
            } catch (Exception e) {
                LOG.warn("Failed to parse configOptions from set_config_option: {0}", ExceptionUtils.getMessage(e), e);
            }
        } else {
            loadedSessions.updateOptionValue(sessionId, configId, null, value);
        }
        return null;
    }

    CompletableFuture<Void> setSessionMode(String sessionId, String modeId) {
        return rpcClient.setSessionMode(sessionId, modeId)
                .thenApply(res -> {
                    if (!isBlank(modeId)) {
                        loadedSessions.updateOptionValue(sessionId, "mode", "mode", modeId);
                    }
                    return (Void) null;
                })
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to set mode {0}: {1}", modeId, ExceptionUtils.getMessage(ex));
                    }
                });
    }

    CompletableFuture<Void> setSessionModel(String sessionId, String modelId) {
        return rpcClient.setSessionModel(sessionId, modelId)
                .thenApply(res -> {
                    if (!isBlank(modelId)) {
                        // Record only on success, so a rejected switch does not
                        // misattribute usage; the session snapshot stays stale.
                        // Stored canonically, matching what the store writes.
                        modelBySession.put(sessionId, ModelIdNormalizer.normalize(modelId));
                        loadedSessions.updateOptionValue(sessionId, "model", "model", modelId);
                    }
                    return (Void) null;
                })
                .whenComplete((res, ex) -> {
                    if (ex != null) {
                        LOG.warn("Failed to set model {0}: {1}", modelId, ExceptionUtils.getMessage(ex));
                    }
                });
    }

    void notifySessionLoaded(String sessionId, List<SessionConfigOption> options,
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
        loadedSessions.rememberOptions(sessionId, options, configOptionsOnWire);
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
}
