package github.anandb.netbeans.manager;

import static github.anandb.netbeans.json.Json.nullValue;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class AcpRpcExceptionTest {

    @Test
    void dataLongReadsNumbers() {
        JsonNode data = toJsonNode(obj("status", 429));
        assertEquals(429, new AcpRpcException(-32603, "limit", data).dataLong("status", 0));
    }

    @Test
    void dataLongParsesNumericStrings() {
        JsonNode data = toJsonNode(obj("status", "429"));
        assertEquals(429, new AcpRpcException(-32603, "limit", data).dataLong("status", 0));
    }

    @Test
    void dataLongFallsBackForMissingOrNonNumericFields() {
        JsonNode data = toJsonNode(obj("status", "unavailable").put("retryAfterMs", nullValue()));
        AcpRpcException failure = new AcpRpcException(-32603, "limit", data);
        assertEquals(7, failure.dataLong("missing", 7));
        assertEquals(7, failure.dataLong("status", 7));
        assertEquals(7, failure.dataLong("retryAfterMs", 7));
        assertEquals(7, failure.dataLong(null, 7));
        assertEquals(7, new AcpRpcException(-32603, "limit").dataLong("status", 7));
    }
}
