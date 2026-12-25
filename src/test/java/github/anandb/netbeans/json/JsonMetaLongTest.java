package github.anandb.netbeans.json;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class JsonMetaLongTest {

    @Test
    void metaLongReadsNumericAndTextualValues() throws Exception {
        JsonNode node = MapperSupplier.get().readTree(
                "{\"num\":42,\"str\":\" 99 \",\"bad\":\"abc\",\"bool\":true,\"nil\":null}");

        assertEquals(42L, Json.metaLong(node, "num", -1L));
        assertEquals(99L, Json.metaLong(node, "str", -1L));
        assertEquals(-1L, Json.metaLong(node, "bad", -1L));
        assertEquals(-1L, Json.metaLong(node, "bool", -1L));
        assertEquals(-1L, Json.metaLong(node, "nil", -1L));
        assertEquals(-1L, Json.metaLong(node, "missing", -1L));
        assertEquals(-1L, Json.metaLong(null, "num", -1L));
        assertEquals(-1L, Json.metaLong(node, null, -1L));
    }
}
