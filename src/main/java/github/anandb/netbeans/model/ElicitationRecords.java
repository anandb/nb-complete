package github.anandb.netbeans.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Harness-independent records for ACP form elicitation ({@code elicitation/create}).
 *
 * <p>These types are protocol data only: the router parses the wire JSON into them and the
 * Swing layer renders them. They deliberately carry no ACP-sdk, Swing or logging types so the
 * {@code model/} layer stays a dependency-free leaf.
 */
public final class ElicitationRecords {

    private ElicitationRecords() {
    }

    /** The control an elicitation property is rendered with. */
    public enum PropertyType {
        STRING, SINGLE_SELECT, BOOLEAN, INTEGER, NUMBER, MULTI_SELECT
    }

    /** The user's answer category, mapped to the ACP response {@code action}. */
    public enum Action {
        ACCEPT, DECLINE, CANCEL
    }

    /**
     * One inbound {@code elicitation/create} request. {@code form} mode carries a
     * {@link ElicitationSchema}; {@code url} mode carries a {@code url} and an
     * {@code elicitationId} instead, because the user interacts with it out of band.
     */
    public record ElicitationRequest(
            String mode,
            String sessionId,
            String toolCallId,
            String requestId,
            String message,
            ElicitationSchema schema,
            String url,
            String elicitationId) {

        /** A form-mode request. */
        public ElicitationRequest(String mode, String sessionId, String toolCallId,
                String requestId, String message, ElicitationSchema schema) {
            this(mode, sessionId, toolCallId, requestId, message, schema, null, null);
        }

        /** A URL-mode request: the user opens {@code url} and the answer carries no content. */
        public static ElicitationRequest url(String sessionId, String toolCallId,
                String requestId, String elicitationId, String url, String message) {
            return new ElicitationRequest("url", sessionId, toolCallId, requestId, message,
                    null, url, elicitationId);
        }

        public boolean isUrlMode() {
            return "url".equals(mode);
        }
    }

    /** The requested JSON-Schema object, with properties in declaration order. */
    public record ElicitationSchema(
            String title,
            String description,
            List<String> required,
            Map<String, ElicitationProperty> properties) {

        public ElicitationSchema {
            required = required == null ? List.of() : List.copyOf(required);
            properties = properties == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(properties));
        }
    }

    /** One property of the requested form. */
    public record ElicitationProperty(
            String key,
            PropertyType type,
            String title,
            String description,
            boolean required,
            Object defaultValue,
            List<EnumOption> options,
            Integer minLength,
            Integer maxLength,
            String pattern,
            String format,
            Number minimum,
            Number maximum,
            Integer minItems,
            Integer maxItems) {

        public ElicitationProperty {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    /** One choice of a single- or multi-select property. */
    public record EnumOption(String value, String title, String description) {
    }

    /** The user's answer, serialized by the router into the ACP response. */
    public record ElicitationOutcome(Action action, Map<String, Object> content) {

        public ElicitationOutcome {
            content = content == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(content));
        }

        public static ElicitationOutcome accept(Map<String, Object> content) {
            return new ElicitationOutcome(Action.ACCEPT, content);
        }

        public static ElicitationOutcome decline() {
            return new ElicitationOutcome(Action.DECLINE, Map.of());
        }

        public static ElicitationOutcome cancel() {
            return new ElicitationOutcome(Action.CANCEL, Map.of());
        }
    }
}
