package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code dev.dirac/whisper} notification shape and the handshake advertisement that
 * gates it. Dirac nests the flag inside {@code agentCapabilities._meta}, so a top-level
 * {@code _meta.steering} has to stay false or an old build would swallow the message.
 */
class WhisperRequestTest {

    @Test
    void theMethodNamesAreDiracsVendorMethods() {
        assertEquals("dev.dirac/whisper", WhisperRequest.METHOD);
        assertEquals("dev.dirac/steering_status", WhisperRequest.STATUS_METHOD);
    }

    @Test
    void paramsCarryTheSessionAndText() {
        Map<String, Object> params = WhisperRequest.params("s1", "use the helper");

        assertEquals("s1", params.get("sessionId"));
        assertEquals("use the helper", params.get("text"));
        assertNull(params.get("content"), "whisper takes no content blocks");
    }

    @Test
    void nullTextBecomesAnEmptyString() {
        assertEquals("", WhisperRequest.params("s1", null).get("text"));
    }

    @Test
    void advertisedReadsTheNestedAgentCapability() {
        assertTrue(WhisperRequest.advertised(json(
                "{\"agentCapabilities\":{\"_meta\":{\"dev.dirac/whisper\":true}}}")));
        assertFalse(WhisperRequest.advertised(json(
                "{\"agentCapabilities\":{\"_meta\":{\"dev.dirac/whisper\":false}}}")));
        assertFalse(WhisperRequest.advertised(json(
                "{\"agentCapabilities\":{\"_meta\":{\"dev.dirac/whisper\":\"true\"}}}")),
                "only a JSON boolean counts");
    }

    @Test
    void aTopLevelSteeringFlagDoesNotAdvertiseWhisper() {
        assertFalse(WhisperRequest.advertised(json(
                "{\"_meta\":{\"steering\":{\"supported\":true},\"dev.dirac/whisper\":true}}")),
                "other adapters use the top-level _meta; Dirac's flag lives under agentCapabilities");
    }

    @Test
    void missingOrNullHandshakesAdvertiseNothing() {
        assertFalse(WhisperRequest.advertised(null));
        assertFalse(WhisperRequest.advertised(json("{}")));
        assertFalse(WhisperRequest.advertised(json("{\"agentCapabilities\":{}}")));
    }

    private static JsonNode json(String value) {
        try {
            return MapperSupplier.get().readTree(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
