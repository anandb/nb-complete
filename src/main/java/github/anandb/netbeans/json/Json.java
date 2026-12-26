package github.anandb.netbeans.json;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public interface Json {

    int MAX_KEY_LENGTH = 255;
    int MAX_STRING_VALUE_LENGTH = 2_097_152;

    static void validateKey(String key) {
        if (key == null) {
            throw new NullPointerException("JSON key cannot be null");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("JSON key length exceeds maximum of " + MAX_KEY_LENGTH);
        }
    }

    static void validateValue(Object value) {
        if (value instanceof String string && string.length() > MAX_STRING_VALUE_LENGTH) {
            throw new IllegalArgumentException("JSON string value length exceeds maximum of 2MB");
        }
    }

    static Json wrap(Object value) {
        validateValue(value);
        return value instanceof Json json ? json : val(value);
    }

    static TypedArrayBuilder<Json> arr() {
        return new TypedArrayBuilder<>();
    }

    @SafeVarargs
    static Json arr(Json value, Json... values) {
        TypedArrayBuilder<Json> builder = new TypedArrayBuilder<>();
        builder.add(value);
        for (var v : values) {
            builder.add(v);
        }
        return builder;
    }

    @SafeVarargs
    static <Item> TypedArrayBuilder<ScalarBuilder<Item>> arr(Item... values) {
        TypedArrayBuilder<ScalarBuilder<Item>> builder = new TypedArrayBuilder<>();
        for (var value : values) {
            builder.add(val(value));
        }
        return builder;
    }

    static ObjectBuilder obj() {
        return new ObjectBuilder();
    }

    static ObjectBuilder obj(String key, Object value) {
        return obj().put(key, value);
    }

    static ObjectBuilder jsonRpc() {
        return obj().put("jsonrpc", "2.0");
    }

    static ObjectBuilder jsonRpc(String method) {
        return jsonRpc().put("method", method);
    }

    static ObjectBuilder jsonRpc(String method, Object id) {
        return jsonRpc(method).put("id", id);
    }

    static <Item> ScalarBuilder<Item> val(Item value) {
        validateValue(value);
        return new ScalarBuilder<>(value);
    }

    static ScalarBuilder<Object> nullValue() {
        return val(null);
    }

    static JsonNode toJsonNode(Json json) {
        return toJsonNode(json, MapperSupplier.get());
    }

    static JsonNode toJsonNode(Json json, ObjectMapper mapper) {
        return mapper.valueToTree(json);
    }

    static String toJsonString(Json json) {
        return toJsonString(json, MapperSupplier.get());
    }

    static String toJsonString(Json json, ObjectMapper mapper) {
        try {
            return mapper.writeValueAsString(json);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    record ScalarBuilder<Item>(@JsonValue Item value) implements Json {
    }

    static <Item extends Json> TypedArrayBuilder<Item> typedArray() {
        return new TypedArrayBuilder<>();
    }

    /**
     * Numeric-or-numeric-string field reader; {@code fallback} when absent or not numeric.
     * Some harnesses encode numeric fields as strings ({@code "429"}).
     */
    static long metaLong(JsonNode node, String field, long fallback) {
        if (node == null || field == null) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (value.isNumber()) {
            return value.asLong();
        }
        if (value.isTextual()) {
            try {
                return Long.parseLong(value.asText().strip());
            } catch (NumberFormatException notNumeric) {
                return fallback;
            }
        }
        return fallback;
    }
}
