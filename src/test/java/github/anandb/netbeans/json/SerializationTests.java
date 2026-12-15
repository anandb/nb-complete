package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.toJsonString;
import static github.anandb.netbeans.json.JsonTestSupport.parseJson;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

class SerializationTests {

    @Test
    void shouldSerializeUsingDefaultMapperSupplier() throws Exception {
        var json = toJsonString(obj("key", "value"));
        var parsed = parseJson(json);
        assertEquals("value", parsed.get("key"));
    }

    @Test
    void shouldSerializeUsingExplicitObjectMapper() {
        var customMapper = JsonMapper.builder()
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .build();
        var json = toJsonString(obj("b", 2).put("a", 1), customMapper);
        assertEquals("{\"a\":1,\"b\":2}", json);
    }

    @Test
    void shouldConvertToJsonNode() {
        var node = toJsonNode(obj("key", "value").put("n", 42));
        assertEquals("value", node.get("key").asText());
        assertEquals(42, node.get("n").asInt());
    }
}
