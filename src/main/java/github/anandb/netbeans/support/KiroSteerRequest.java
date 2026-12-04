package github.anandb.netbeans.support;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds Kiro's {@code _session/steer} guidance notification and reads the
 * handshake advertisement that says the running build accepts it.
 *
 * <p>Kiro's steer is sent as a JSON-RPC <em>notification</em> (no {@code id}),
 * so the reply's {@code end_turn} never reaches the client and cannot interfere
 * with the running turn's SSE stream. It carries text only; messages with
 * attachments fall back to the queue route.</p>
 */
public final class KiroSteerRequest {

    /** Kiro-specific notification that adds guidance to the running turn. */
    public static final String METHOD = "_session/steer";

    private KiroSteerRequest() {
    }

    /** Builds the notification params: the session id and the guidance text. */
    public static Map<String, Object> params(String sessionId, String text) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", sessionId);
        params.put("message", text == null ? "" : text);
        return params;
    }

    /**
     * True when an {@code initialize} result advertises {@code _session/steer}.
     * Kiro lists supported vendor methods in
     * {@code agentCapabilities._meta.kiro.extensionMethods}; builds that omit it
     * silently drop the notification.
     */
    public static boolean advertised(JsonNode initializeResult) {
        if (initializeResult == null) {
            return false;
        }
        JsonNode methods = initializeResult
                .path("agentCapabilities").path("_meta").path("kiro").path("extensionMethods");
        if (!methods.isArray()) {
            return false;
        }
        for (JsonNode m : methods) {
            if (METHOD.equals(m.asText())) {
                return true;
            }
        }
        return false;
    }
}
