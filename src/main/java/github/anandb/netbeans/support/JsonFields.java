package github.anandb.netbeans.support;

import com.fasterxml.jackson.databind.JsonNode;

/** Null-safe Jackson field access: {@code path} never returns null, unlike {@code get}. */
public final class JsonFields {

    private JsonFields() {}

    /** First non-blank text among the keys, or null. Non-textual scalars coerce via {@code asText}. */
    public static String firstText(JsonNode node, String... keys) {
        if (node == null || node.isNull()) {
            return null;
        }
        for (String key : keys) {
            JsonNode child = node.path(key);
            if (child.isMissingNode() || child.isNull()) {
                continue;
            }
            String val = child.asText();
            if (val != null && !val.isBlank()) {
                return val;
            }
        }
        return null;
    }

    /** Text of a single key, or null when missing, null, or blank. */
    public static String text(JsonNode node, String key) {
        return firstText(node, key);
    }
}
