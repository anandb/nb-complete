package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.val;
import static github.anandb.netbeans.json.JsonTestSupport.parseJson;
import static github.anandb.netbeans.json.JsonTestSupport.parseJsonArray;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NestedStructureTests {

    @Test
    void shouldCreateNestedObject() throws Exception {
        var nested = obj("inner", "value");
        var result = toJson(obj("outer", nested));
        var parsed = parseJson(result);
        assertTrue(parsed.get("outer") instanceof Map);
        @SuppressWarnings("unchecked")
        var inner = (Map<String, Object>) parsed.get("outer");
        assertEquals("value", inner.get("inner"));
    }

    @Test
    void shouldCreateObjectWithArray() throws Exception {
        var result = toJson(obj("items", arr(val(1), val(2), val(3))));
        var parsed = parseJson(result);
        assertTrue(parsed.get("items") instanceof List);
    }

    @Test
    void shouldCreateComplexNestedStructure() throws Exception {
        var user = obj()
                .put("name", "Alice")
                .put("scores", arr(val(95), val(87), val(92)))
                .put("address", obj()
                        .put("city", "Seattle")
                        .put("zip", 98101));
        var result = toJson(user);
        var parsed = parseJson(result);
        assertEquals("Alice", parsed.get("name"));
        assertTrue(parsed.get("scores") instanceof List);
        assertTrue(parsed.get("address") instanceof Map);
        @SuppressWarnings("unchecked")
        var address = (Map<String, Object>) parsed.get("address");
        assertEquals("Seattle", address.get("city"));
        assertEquals(98101, ((Number) address.get("zip")).intValue());
    }

    @Test
    void shouldCreateArrayOfObjects() throws Exception {
        var users = arr(
                obj("name", "Alice").put("age", 30),
                obj("name", "Bob").put("age", 25)
        );
        var result = toJson(users);
        var parsed = parseJsonArray(result);
        assertEquals(2, parsed.size());
        assertTrue(parsed.get(0) instanceof Map);
        assertTrue(parsed.get(1) instanceof Map);
    }
}
