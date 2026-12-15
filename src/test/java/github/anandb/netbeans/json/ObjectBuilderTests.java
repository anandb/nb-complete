package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.val;
import static github.anandb.netbeans.json.JsonTestSupport.parseJson;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ObjectBuilderTests {

    @Test
    void shouldCreateEmptyObject() throws Exception {
        var result = toJson(obj());
        assertEquals("{}", result.replaceAll("\\s", ""));
    }

    @Test
    void shouldCreateObjectWithSingleField() throws Exception {
        var result = toJson(obj("name", "test"));
        var parsed = parseJson(result);
        assertEquals("test", parsed.get("name"));
    }

    @Test
    void shouldChainMultiplePuts() throws Exception {
        var result = toJson(obj().put("x", 1).put("y", 2).put("z", 3));
        var parsed = parseJson(result);
        assertEquals(1, ((Number) parsed.get("x")).intValue());
        assertEquals(2, ((Number) parsed.get("y")).intValue());
        assertEquals(3, ((Number) parsed.get("z")).intValue());
    }

    @Test
    void shouldRejectNullKey() {
        assertThrows(NullPointerException.class, () -> obj().put(null, "value"));
    }

    @Test
    void shouldRejectKeyExceedingMaxLength() {
        String longKey = "a".repeat(256);
        assertThrows(IllegalArgumentException.class, () -> obj().put(longKey, "value"));
    }

    @Test
    void shouldAcceptKeyAtMaxLength() throws Exception {
        String maxKey = "a".repeat(255);
        var result = toJson(obj().put(maxKey, "value"));
        var parsed = parseJson(result);
        assertEquals("value", parsed.get(maxKey));
    }

    @Test
    void shouldStoreVariousScalarTypes() throws Exception {
        var builder = obj()
                .put("string", val("hello"))
                .put("integer", 42)
                .put("long", 12345678901234L)
                .put("double", 3.14)
                .put("boolean", true);
        var result = toJson(builder);
        var parsed = parseJson(result);
        assertEquals("hello", parsed.get("string"));
        assertEquals(42, ((Number) parsed.get("integer")).intValue());
        assertEquals(12345678901234L, ((Number) parsed.get("long")).longValue());
        assertEquals(3.14, ((Number) parsed.get("double")).doubleValue());
        assertEquals(true, parsed.get("boolean"));
    }

    @Test
    void shouldSupportEqualityAndStringRepresentation() {
        var first = obj("a", 1).put("b", "two");
        var second = obj("a", 1).put("b", "two");
        var different = obj("a", 2);
        assertEquals(first, first);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, different);
        assertNotEquals(first, null);
        assertNotEquals(first, "not-an-object");
        assertTrue(first.toString().contains("a="));
    }
}
