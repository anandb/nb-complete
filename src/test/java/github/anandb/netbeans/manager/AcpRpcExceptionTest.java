package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

class AcpRpcExceptionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void dataLongReadsNumbers() {
        ObjectNode data = MAPPER.createObjectNode().put("status", 429);
        assertEquals(429, new AcpRpcException(-32603, "limit", data).dataLong("status", 0));
    }

    @Test
    void dataLongParsesNumericStrings() {
        ObjectNode data = MAPPER.createObjectNode().put("status", "429");
        assertEquals(429, new AcpRpcException(-32603, "limit", data).dataLong("status", 0));
    }

    @Test
    void dataLongFallsBackForMissingOrNonNumericFields() {
        ObjectNode data = MAPPER.createObjectNode()
                .put("status", "unavailable")
                .putNull("retryAfterMs");
        AcpRpcException failure = new AcpRpcException(-32603, "limit", data);
        assertEquals(7, failure.dataLong("missing", 7));
        assertEquals(7, failure.dataLong("status", 7));
        assertEquals(7, failure.dataLong("retryAfterMs", 7));
        assertEquals(7, failure.dataLong(null, 7));
        assertEquals(7, new AcpRpcException(-32603, "limit").dataLong("status", 7));
    }
}
