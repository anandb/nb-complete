package github.anandb.netbeans.json;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;

final class JsonTestSupport {

    private static final ObjectMapper MAPPER = MapperSupplier.get();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Object>> LIST_TYPE = new TypeReference<>() {
    };

    private JsonTestSupport() {
    }

    static String toJson(Object value) throws Exception {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(value);
    }

    static Map<String, Object> parseJson(Object json) throws Exception {
        if (json instanceof String jsonStr) {
            return MAPPER.readValue(jsonStr, MAP_TYPE);
        }
        return MAPPER.readValue(toJson(json), MAP_TYPE);
    }

    static List<Object> parseJsonArray(String json) throws Exception {
        return MAPPER.readValue(json, LIST_TYPE);
    }
}
