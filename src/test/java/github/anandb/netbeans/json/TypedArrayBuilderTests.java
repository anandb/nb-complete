package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonString;
import static github.anandb.netbeans.json.Json.typedArray;
import static github.anandb.netbeans.json.Json.val;
import static github.anandb.netbeans.json.JsonTestSupport.parseJsonArray;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TypedArrayBuilderTests {

    @Test
    void shouldCreateEmptyArray() throws Exception {
        var result = toJson(arr());
        assertEquals("[]", result.replaceAll("\\s", ""));
    }

    @Test
    void shouldCreateArrayFromVarargs() throws Exception {
        var result = toJson(arr(val(1), val(2), val(3)));
        var parsed = parseJsonArray(result);
        assertEquals(3, parsed.size());
        assertEquals(1, ((Number) parsed.get(0)).intValue());
        assertEquals(2, ((Number) parsed.get(1)).intValue());
        assertEquals(3, ((Number) parsed.get(2)).intValue());
    }

    @Test
    void shouldChainAddOperations() throws Exception {
        var result = toJson(arr().add(val(10)).add(val(20)).add(val(30)));
        var parsed = parseJsonArray(result);
        assertEquals(3, parsed.size());
        assertEquals(10, ((Number) parsed.get(0)).intValue());
        assertEquals(20, ((Number) parsed.get(1)).intValue());
        assertEquals(30, ((Number) parsed.get(2)).intValue());
    }

    @Test
    void shouldSupportTypedArrayAndAddAll() throws Exception {
        TypedArrayBuilder<ObjectBuilder> items = typedArray();
        items.addAll(List.of(obj("id", 1), obj("id", 2)));
        var parsed = parseJsonArray(toJsonString(items));
        assertEquals(2, parsed.size());
    }

    @Test
    void shouldCreateNestedArray() throws Exception {
        var inner = arr(val(1), val(2));
        var outer = arr(inner, val(3));
        var result = toJson(outer);
        var parsed = parseJsonArray(result);
        assertEquals(2, parsed.size());
        assertTrue(parsed.get(0) instanceof List);
        assertEquals(3, ((Number) parsed.get(1)).intValue());
    }

    @Test
    void shouldCreateArrayWithPrimitiveScalars() throws Exception {
        var result = toJson(arr(1, 2, 3));
        var parsed = parseJsonArray(result);
        assertEquals(3, parsed.size());
        assertEquals(1, ((Number) parsed.get(0)).intValue());
        assertEquals(2, ((Number) parsed.get(1)).intValue());
        assertEquals(3, ((Number) parsed.get(2)).intValue());
    }

    @Test
    void shouldCreateArrayWithMixedPrimitives() throws Exception {
        var result = toJson(arr("hello", 42, true));
        var parsed = parseJsonArray(result);
        assertEquals(3, parsed.size());
        assertEquals("hello", parsed.get(0));
        assertEquals(42, ((Number) parsed.get(1)).intValue());
        assertEquals(true, parsed.get(2));
    }

    @Test
    void shouldCreateArrayWithJsonSubtypes() throws Exception {
        var obj1 = obj("k", "v1");
        var obj2 = obj("k", "v2");
        var result = toJson(arr(obj1, obj2));
        var parsed = parseJsonArray(result);
        assertEquals(2, parsed.size());
        assertTrue(parsed.get(0) instanceof Map);
        assertTrue(parsed.get(1) instanceof Map);
    }

    @Test
    void shouldSupportEqualityAndStringRepresentation() {
        var first = arr(1, 2);
        var second = arr(1, 2);
        var different = arr(1, 3);
        assertEquals(first, first);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertNotEquals(first, different);
        assertNotEquals(first, null);
        assertNotEquals(first, "not-an-array");
        assertTrue(first.toString().contains("1"));
    }
}
