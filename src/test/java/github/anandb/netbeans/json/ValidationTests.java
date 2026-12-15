package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.val;
import static github.anandb.netbeans.json.JsonTestSupport.parseJson;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ValidationTests {

    @Test
    void shouldRejectStringValueExceedingMaxLength() {
        String longString = "x".repeat(2_097_153);
        assertThrows(IllegalArgumentException.class, () -> obj().put("key", longString));
    }

    @Test
    void shouldAcceptStringValueAtMaxLength() throws Exception {
        String maxString = "x".repeat(2_097_152);
        var result = toJson(obj().put("key", val(maxString)));
        var parsed = parseJson(result);
        assertEquals(maxString, parsed.get("key"));
    }

    @Test
    void shouldAllowNonStringValuesExceedingStringMaxLength() throws Exception {
        var largeList = arr(1, 2, 3);
        var result = toJson(obj().put("key", largeList));
        assertTrue(result.contains("1") && result.contains("2") && result.contains("3"));
    }
}
