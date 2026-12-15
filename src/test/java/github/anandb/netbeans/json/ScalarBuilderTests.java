package github.anandb.netbeans.json;

import static github.anandb.netbeans.json.Json.nullValue;
import static github.anandb.netbeans.json.Json.val;
import static github.anandb.netbeans.json.JsonTestSupport.toJson;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ScalarBuilderTests {

    @Test
    void shouldWrapStringValue() throws Exception {
        var result = toJson(val("hello"));
        assertEquals("\"hello\"", result);
    }

    @Test
    void shouldWrapIntegerValue() throws Exception {
        var result = toJson(val(42));
        assertEquals("42", result);
    }

    @Test
    void shouldWrapLongValue() throws Exception {
        var result = toJson(val(12345678901234L));
        assertEquals("12345678901234", result);
    }

    @Test
    void shouldWrapDoubleValue() throws Exception {
        var result = toJson(val(3.14));
        assertEquals("3.14", result);
    }

    @Test
    void shouldWrapBooleanTrue() throws Exception {
        assertEquals("true", toJson(val(true)));
    }

    @Test
    void shouldWrapBooleanFalse() throws Exception {
        assertEquals("false", toJson(val(false)));
    }

    @Test
    void shouldWrapNullValue() throws Exception {
        var result = toJson(val(null));
        assertEquals("null", result);
    }

    @Test
    void shouldCreateExplicitNullValue() throws Exception {
        var result = toJson(nullValue());
        assertEquals("null", result);
    }
}
