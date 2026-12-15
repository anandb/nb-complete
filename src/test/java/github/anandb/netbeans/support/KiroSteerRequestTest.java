package github.anandb.netbeans.support;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.json.Json;

/**
 * Pins Kiro's steer contract: the {@code _session/steer} notification payload
 * ({@code {sessionId, message}}) and the initialize advertisement
 * ({@code agentCapabilities._meta.kiro.extensionMethods} listing the method).
 * Kiro silently drops the notification when either is wrong, so a payload or
 * method-name typo would ship invisibly without these assertions.
 */
class KiroSteerRequestTest {

    @Test
    void paramsCarrySessionIdAndMessageText() {
        var params = KiroSteerRequest.params("sess-1", "hold the refactor until tests pass");

        assertEquals(2, params.size(), "unexpected keys change the wire shape Kiro expects");
        assertEquals("sess-1", params.get("sessionId"));
        assertEquals("hold the refactor until tests pass", params.get("message"));
    }

    @Test
    void nullTextBecomesAnEmptyMessageRatherThanAMissingKey() {
        var params = KiroSteerRequest.params("sess-1", null);

        assertEquals("", params.get("message"));
    }

    @Test
    void advertisementAcceptsThePinnedHandshakeShape() {
        assertTrue(KiroSteerRequest.advertised(handshake(kiroMeta("_session/steer"))));
    }

    @Test
    void advertisementWithoutSteerIsRejected() {
        assertFalse(KiroSteerRequest.advertised(
                handshake(kiroMeta("_kiro/memory/list", "_kiro/terminal/shell_type"))));
    }

    @Test
    void malformedAdvertisementIsRejected() {
        Json textualList = obj("extensionMethods", "_session/steer");
        JsonNode withoutKiro = toJsonNode(obj("agentCapabilities", obj("_meta", obj())));

        assertFalse(KiroSteerRequest.advertised(handshake(textualList)));
        assertFalse(KiroSteerRequest.advertised(withoutKiro));
        assertFalse(KiroSteerRequest.advertised(null));
    }

    @Test
    void methodConstantStaysStable() {
        // The method constant and the advertisement parser live together; the steer
        // route keys on the handshake advertisement, not a catalog id, so nothing
        // may silently rename the notification.
        assertEquals("_session/steer", KiroSteerRequest.METHOD);
    }

    private static Json kiroMeta(String... methods) {
        return obj("extensionMethods", arr(methods));
    }

    private static JsonNode handshake(Json kiro) {
        return toJsonNode(obj("agentCapabilities", obj("_meta", obj("kiro", kiro))));
    }
}
