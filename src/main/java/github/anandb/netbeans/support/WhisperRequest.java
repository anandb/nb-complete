package github.anandb.netbeans.support;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Builds Dirac's {@code dev.dirac/whisper} guidance notification and reads the
 * handshake advertisement that says the running build accepts it.
 *
 * <p>Whisper is a JSON-RPC notification, not a request: it has no reply, and the
 * adapter reports acceptance separately on {@code dev.dirac/steering_status} with
 * {@code status} {@code queued} and later {@code sent}. It carries text only, so a
 * message with attachments cannot use this route.</p>
 */
public final class WhisperRequest {

    /** Dirac-specific notification that adds guidance to the running turn. */
    public static final String METHOD = "dev.dirac/whisper";

    /** Notification Dirac emits when a whisper is accepted and when it is consumed. */
    public static final String STATUS_METHOD = "dev.dirac/steering_status";

    private WhisperRequest() {
    }

    /** Builds the notification params: the session id and the guidance text. */
    public static Map<String, Object> params(String sessionId, String text) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", sessionId);
        params.put("text", text == null ? "" : text);
        return params;
    }

    /**
     * True when an {@code initialize} result advertises whisper. Dirac nests the
     * flag in {@code agentCapabilities._meta["dev.dirac/whisper"]}, unlike the
     * top-level {@code _meta.steering} flag other adapters use.
     */
    public static boolean advertised(JsonNode initializeResult) {
        if (initializeResult == null) {
            return false;
        }
        JsonNode flag = initializeResult.path("agentCapabilities").path("_meta").path(METHOD);
        return flag.isBoolean() && flag.asBoolean();
    }
}
