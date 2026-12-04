package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import github.anandb.netbeans.model.HarnessCatalog;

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
        ObjectNode textualList = MapperSupplier.get().createObjectNode()
                .put("extensionMethods", "_session/steer");
        JsonNode withoutKiro = MapperSupplier.get().createObjectNode()
                .putObject("agentCapabilities")
                .putObject("_meta");

        assertFalse(KiroSteerRequest.advertised(handshake(textualList)));
        assertFalse(KiroSteerRequest.advertised(withoutKiro));
        assertFalse(KiroSteerRequest.advertised(null));
    }

    @Test
    void kiroCatalogAndMethodStayAligned() {
        // The id check, the method constant and the advertisement parser live in three
        // files; this pins them together so a rename cannot silently break the route.
        assertTrue(HarnessCatalog.KIRO.supportsKiroSteer(),
                "KIRO must be the id the steer route keys on");
        assertEquals("_session/steer", KiroSteerRequest.METHOD);
    }

    private static ObjectNode kiroMeta(String... methods) {
        ObjectNode kiro = MapperSupplier.get().createObjectNode();
        var array = kiro.putArray("extensionMethods");
        for (String method : methods) {
            array.add(method);
        }
        return kiro;
    }

    private static JsonNode handshake(ObjectNode kiro) {
        ObjectNode root = MapperSupplier.get().createObjectNode();
        ObjectNode meta = root.putObject("agentCapabilities").putObject("_meta");
        meta.set("kiro", kiro);
        return root;
    }
}
