package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.jsonRpc;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.JsonTestSupport.parseJson;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonRpcHelperTests {

    @Test
    void shouldCreateBasicJsonRpcObject() throws Exception {
        var result = toJson(jsonRpc());
        var parsed = parseJson(result);
        assertEquals("2.0", parsed.get("jsonrpc"));
    }

    @Test
    void shouldCreateJsonRpcWithMethod() throws Exception {
        var result = toJson(jsonRpc("ping"));
        var parsed = parseJson(result);
        assertEquals("2.0", parsed.get("jsonrpc"));
        assertEquals("ping", parsed.get("method"));
    }

    @Test
    void shouldCreateJsonRpcRequest() throws Exception {
        var result = toJson(jsonRpc("ping", 1));
        var parsed = parseJson(result);
        assertEquals("2.0", parsed.get("jsonrpc"));
        assertEquals("ping", parsed.get("method"));
        assertEquals(1, ((Number) parsed.get("id")).intValue());
    }

    @Test
    void shouldCreateJsonRpcNotification() throws Exception {
        var notification = jsonRpc("heartbeat").put("params", obj("status", "ok"));
        var result = toJson(notification);
        var parsed = parseJson(result);
        assertEquals("2.0", parsed.get("jsonrpc"));
        assertEquals("heartbeat", parsed.get("method"));
        assertTrue(parsed.get("params") instanceof Map);
        @SuppressWarnings("unchecked")
        var params = (Map<String, Object>) parsed.get("params");
        assertEquals("ok", params.get("status"));
    }
}
