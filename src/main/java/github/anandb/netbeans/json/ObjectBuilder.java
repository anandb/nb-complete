package github.anandb.netbeans.json;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ObjectBuilder implements Json {
    private final Map<String, Json> fields = new LinkedHashMap<>();

    ObjectBuilder() {
    }

    @JsonAnyGetter
    public Map<String, Json> getFields() {
        return fields;
    }

    public ObjectBuilder put(String key, Object value) {
        Json.validateKey(key);
        fields.put(key, Json.wrap(value));
        return this;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        ObjectBuilder that = (ObjectBuilder) o;
        return fields.equals(that.fields);
    }

    @Override
    public int hashCode() {
        return fields.hashCode();
    }

    @Override
    public String toString() {
        return fields.toString();
    }
}
