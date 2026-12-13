package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import github.anandb.netbeans.contract.PermissionHandler;
import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Parsing and response shaping for the ACP {@code elicitation/create} wire contract. */
class AcpRequestRouterElicitationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode formRequest() {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("mode", "form");
        root.put("sessionId", "sess-1");
        root.put("toolCallId", "call-1");
        root.put("message", "Pick one");
        ObjectNode schema = root.putObject("requestedSchema");
        schema.put("type", "object");
        schema.put("title", "Choice form");
        schema.putArray("required").add("choice");
        ObjectNode choice = schema.putObject("properties").putObject("choice");
        choice.put("type", "string");
        choice.put("title", "Choice");
        ArrayNode oneOf = choice.putArray("oneOf");
        oneOf.addObject().put("const", "a").put("title", "Option A");
        oneOf.addObject().put("const", "b").put("title", "Option B")
                .put("description", "The second option");
        return root;
    }

    private static PermissionHandler handlerCapturing(
            ElicitationOutcome outcome, AtomicReference<ElicitationRequest> captured) {
        return new PermissionHandler() {
            @Override
            public void handlePermissionRequest(String sessionId, JsonNode params,
                    CompletableFuture<String> response) {
                response.complete("reject");
            }

            @Override
            public void handleElicitationRequest(ElicitationRequest request,
                    CompletableFuture<ElicitationOutcome> response) {
                if (captured != null) {
                    captured.set(request);
                }
                response.complete(outcome);
            }
        };
    }

    private static JsonNode elicit(PermissionHandler handler, JsonNode params) throws Exception {
        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler(handler);
        CompletableFuture<JsonNode> future = router.handleCreateElicitation(params);
        SwingUtilities.invokeAndWait(() -> { });
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    void parsesSingleSelectAndReturnsAcceptContent() throws Exception {
        AtomicReference<ElicitationRequest> captured = new AtomicReference<>();
        JsonNode response = elicit(
                handlerCapturing(ElicitationOutcome.accept(Map.of("choice", "a")), captured),
                formRequest());

        assertEquals("accept", response.path("action").asText());
        assertEquals("a", response.path("content").path("choice").asText());

        ElicitationRequest request = captured.get();
        assertNotNull(request);
        assertEquals("form", request.mode());
        assertEquals("sess-1", request.sessionId());
        assertEquals("call-1", request.toolCallId());
        assertEquals("Pick one", request.message());
        ElicitationProperty choice = request.schema().properties().get("choice");
        assertEquals(PropertyType.SINGLE_SELECT, choice.type());
        assertTrue(choice.required());
        assertEquals(2, choice.options().size());
        assertEquals("Option B", choice.options().get(1).title());
        assertEquals("The second option", choice.options().get(1).description());
    }

    @Test
    void parsesEveryPropertyKindAndItsConstraints() throws Exception {
        ObjectNode root = formRequest();
        ObjectNode schema = (ObjectNode) root.get("requestedSchema");
        ObjectNode properties = (ObjectNode) schema.get("properties");

        ObjectNode text = properties.putObject("note");
        text.put("type", "string");
        text.put("minLength", 3);
        text.put("maxLength", 40);
        text.put("pattern", "[a-z]+");
        text.put("format", "email");
        text.put("default", "abc");

        ObjectNode flag = properties.putObject("flag");
        flag.put("type", "boolean");
        flag.put("default", true);

        ObjectNode count = properties.putObject("count");
        count.put("type", "integer");
        count.put("minimum", 1);
        count.put("maximum", 9);
        count.put("default", 4);

        ObjectNode ratio = properties.putObject("ratio");
        ratio.put("type", "number");
        ratio.put("minimum", 0.5);
        ratio.put("maximum", 9.5);

        ObjectNode tags = properties.putObject("tags");
        tags.put("type", "array");
        tags.put("minItems", 1);
        tags.put("maxItems", 3);
        ArrayNode anyOf = tags.putObject("items").putArray("anyOf");
        anyOf.addObject().put("const", "x").put("title", "X");
        anyOf.addObject().put("const", "y").put("title", "Y");

        AtomicReference<ElicitationRequest> captured = new AtomicReference<>();
        elicit(handlerCapturing(ElicitationOutcome.cancel(), captured), root);

        ElicitationProperty note = captured.get().schema().properties().get("note");
        assertEquals(PropertyType.STRING, note.type());
        assertEquals(3, note.minLength());
        assertEquals(40, note.maxLength());
        assertEquals("[a-z]+", note.pattern());
        assertEquals("email", note.format());
        assertEquals("abc", note.defaultValue());

        ElicitationProperty bool = captured.get().schema().properties().get("flag");
        assertEquals(PropertyType.BOOLEAN, bool.type());
        assertEquals(Boolean.TRUE, bool.defaultValue());

        ElicitationProperty integer = captured.get().schema().properties().get("count");
        assertEquals(PropertyType.INTEGER, integer.type());
        assertEquals(1L, ((Number) integer.minimum()).longValue());
        assertEquals(9L, ((Number) integer.maximum()).longValue());
        assertEquals(4L, ((Number) integer.defaultValue()).longValue());

        ElicitationProperty number = captured.get().schema().properties().get("ratio");
        assertEquals(PropertyType.NUMBER, number.type());
        assertEquals(0.5, ((Number) number.minimum()).doubleValue());

        ElicitationProperty multi = captured.get().schema().properties().get("tags");
        assertEquals(PropertyType.MULTI_SELECT, multi.type());
        assertEquals(1, multi.minItems());
        assertEquals(3, multi.maxItems());
        assertEquals(List.of("x", "y"),
                multi.options().stream().map(option -> option.value()).toList());
    }

    @Test
    void nonFormModeCancelsWithoutCallingTheUi() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PermissionHandler handler = new PermissionHandler() {
            @Override
            public void handlePermissionRequest(String sessionId, JsonNode params,
                    CompletableFuture<String> response) {
                response.complete("reject");
            }

            @Override
            public void handleElicitationRequest(ElicitationRequest request,
                    CompletableFuture<ElicitationOutcome> response) {
                calls.incrementAndGet();
                response.complete(ElicitationOutcome.cancel());
            }
        };
        ObjectNode request = formRequest();
        request.put("mode", "url");

        JsonNode response = elicit(handler, request);

        assertEquals("cancel", response.path("action").asText());
        assertEquals(0, calls.get(), "URL mode is not rendered, so the UI must not be consulted");
    }

    @Test
    void missingSchemaOrHandlerCancels() throws Exception {
        ObjectNode noSchema = MAPPER.createObjectNode().put("mode", "form");
        assertEquals("cancel", elicit(handlerCapturing(ElicitationOutcome.cancel(), null),
                noSchema).path("action").asText());

        assertEquals("cancel", elicit(null, formRequest()).path("action").asText());
        assertEquals("cancel", elicit(handlerCapturing(ElicitationOutcome.cancel(), null),
                null).path("action").asText());
    }

    @Test
    void staleTurnCancelsBeforeShowing() throws Exception {
        AtomicLong epoch = new AtomicLong(3);
        AtomicInteger calls = new AtomicInteger();
        PermissionHandler handler = new PermissionHandler() {
            @Override
            public void handlePermissionRequest(String sessionId, JsonNode params,
                    CompletableFuture<String> response) {
                response.complete("reject");
            }

            @Override
            public long currentPermissionEpoch() {
                return epoch.get();
            }

            @Override
            public void handleElicitationRequest(ElicitationRequest request,
                    CompletableFuture<ElicitationOutcome> response) {
                calls.incrementAndGet();
                response.complete(ElicitationOutcome.accept(Map.of("choice", "a")));
            }
        };

        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler(handler);
        CompletableFuture<JsonNode> future = router.handleCreateElicitation(formRequest());
        epoch.incrementAndGet();
        SwingUtilities.invokeAndWait(() -> { });

        assertEquals("cancel", future.get(5, TimeUnit.SECONDS).path("action").asText());
        assertEquals(0, calls.get(), "a form from a superseded turn must never be displayed");
    }

    /** A schema carrying exactly one property of the caller's choosing. */
    private static ObjectNode formWith(String key, ObjectNode propertySchema, JsonNode required) {
        ObjectNode root = MAPPER.createObjectNode().put("mode", "form").put("sessionId", "sess-1");
        ObjectNode schema = root.putObject("requestedSchema");
        if (required != null) {
            schema.set("required", required);
        }
        schema.putObject("properties").set(key, propertySchema);
        return root;
    }

    private static PermissionHandler countingUi(AtomicInteger calls) {
        return new PermissionHandler() {
            @Override
            public void handlePermissionRequest(String sessionId, JsonNode params,
                    CompletableFuture<String> response) {
                response.complete("reject");
            }

            @Override
            public void handleElicitationRequest(ElicitationRequest request,
                    CompletableFuture<ElicitationOutcome> response) {
                calls.incrementAndGet();
                response.complete(ElicitationOutcome.cancel());
            }
        };
    }

    private static void assertCancelsWithoutRendering(String why, JsonNode params) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        JsonNode response = elicit(countingUi(calls), params);
        assertEquals("cancel", response.path("action").asText(), why);
        assertEquals(0, calls.get(), why);
    }

    @Test
    void unrenderablePropertyCancelsTheWholeRequest() throws Exception {
        ArrayNode required = MAPPER.createArrayNode().add("config");
        ObjectNode object = MAPPER.createObjectNode().put("type", "object");
        assertCancelsWithoutRendering("an object property has no control, so the required field "
                + "could never be answered", formWith("config", object, required));

        ObjectNode plainArray = MAPPER.createObjectNode().put("type", "array")
                .set("items", MAPPER.createObjectNode().put("type", "string"));
        assertCancelsWithoutRendering("an array without a choice list cannot be rendered",
                formWith("tags", plainArray, required));

        ObjectNode scalarEnum = MAPPER.createObjectNode().put("type", "integer");
        ArrayNode enumValues = scalarEnum.putArray("enum");
        enumValues.add(1);
        enumValues.add(5);
        assertCancelsWithoutRendering("a free numeric field would answer values its enum forbids "
                + "(ADR 0049)", formWith("count", scalarEnum, required));
    }

    @Test
    void malformedSchemaCancelsTheRequest() throws Exception {
        ObjectNode text = MAPPER.createObjectNode().put("type", "string");
        assertCancelsWithoutRendering("a non-array required list cannot be honoured",
                formWith("note", text, MAPPER.getNodeFactory().textNode("note")));

        ArrayNode required = MAPPER.createArrayNode().add("ghost");
        assertCancelsWithoutRendering("required lists a property the schema never declares",
                formWith("note", text, required));

        ObjectNode inverted = MAPPER.createObjectNode().put("type", "number")
                .put("minimum", 10).put("maximum", 5);
        assertCancelsWithoutRendering("no value satisfies minimum > maximum",
                formWith("ratio", inverted, null));

        ObjectNode itemSchema = MAPPER.createObjectNode();
        ObjectNode onlyChoice = itemSchema.putArray("anyOf").addObject();
        onlyChoice.put("const", "x");
        ObjectNode tooManyItems = MAPPER.createObjectNode().put("type", "array").put("minItems", 4);
        tooManyItems.set("items", itemSchema);
        assertCancelsWithoutRendering("minItems exceeds the number of offered choices",
                formWith("tags", tooManyItems, null));
    }

    @Test
    void nonScalarConstProducesNoChoice() throws Exception {
        ObjectNode property = MAPPER.createObjectNode().put("type", "string");
        ObjectNode entry = property.putArray("oneOf").addObject();
        entry.set("const", MAPPER.createObjectNode().put("nested", true));
        entry.put("title", "Pick");
        assertCancelsWithoutRendering("an object const has no value to answer with",
                formWith("choice", property, MAPPER.createArrayNode().add("choice")));
    }

    @Test
    void agentWithdrawalClosesTheOpenForm() throws Exception {
        AtomicReference<CompletableFuture<ElicitationOutcome>> onScreen = new AtomicReference<>();
        PermissionHandler handler = new PermissionHandler() {
            @Override
            public void handlePermissionRequest(String sessionId, JsonNode params,
                    CompletableFuture<String> response) {
                response.complete("reject");
            }

            @Override
            public void handleElicitationRequest(ElicitationRequest request,
                    CompletableFuture<ElicitationOutcome> response) {
                onScreen.set(response); // the form stays open, waiting on the user
            }
        };
        AcpRequestRouter router = new AcpRequestRouter();
        router.setPermissionHandler(handler);
        CompletableFuture<JsonNode> outer = router.handleCreateElicitation(formRequest());
        SwingUtilities.invokeAndWait(() -> { });
        assertFalse(onScreen.get().isDone(), "the decision is pending on the user");

        // This is what $/cancel_request does: it completes the request's future, not the one
        // the UI is holding.
        outer.completeExceptionally(new RuntimeException("withdrawn"));

        assertEquals(Action.CANCEL, onScreen.get().get(5, TimeUnit.SECONDS).action(),
                "a withdrawn elicitation must close the form instead of blocking the composer");
    }

    private static ObjectNode urlRequest() {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("mode", "url");
        root.put("requestId", 12);
        root.put("elicitationId", "github-oauth-001");
        root.put("url", "https://agent.example.com/connect?elicitationId=github-oauth-001");
        root.put("message", "Please authorize access to your repositories.");
        return root;
    }

    @Test
    void urlRequestParsesAndAcceptsWithoutContent() throws Exception {
        AtomicReference<ElicitationRequest> captured = new AtomicReference<>();
        JsonNode result = elicit(
                handlerCapturing(ElicitationOutcome.accept(Map.of()), captured), urlRequest());

        ElicitationRequest request = captured.get();
        assertTrue(request.isUrlMode());
        assertEquals("12", request.requestId(), "a numeric requestId is read as text");
        assertEquals("github-oauth-001", request.elicitationId());
        assertEquals("https://agent.example.com/connect?elicitationId=github-oauth-001",
                request.url());
        assertNull(request.schema(), "url mode carries no schema");
        assertEquals("accept", result.path("action").asText());
        assertFalse(result.has("content"),
                "url accept means consent to open; the external flow is out of band");
    }

    @Test
    void urlModeRefusesAddressesThatCannotBeOpenedSafely() throws Exception {
        for (String url : List.of("javascript:alert(1)", "file:///etc/passwd",
                "data:text/html,<b>x</b>", "/relative/path", "https://user:pw@example.com/x",
                "tel:+123")) {
            ObjectNode params = urlRequest();
            params.put("url", url);
            assertCancelsWithoutRendering("only absolute http(s) with a host and no credentials "
                    + "may be handed to the browser", params);
        }
        ObjectNode missing = urlRequest();
        missing.remove("url");
        assertCancelsWithoutRendering("url mode without an address", missing);

        ObjectNode unprompted = urlRequest();
        unprompted.remove("message");
        assertCancelsWithoutRendering("url mode without a prompt", unprompted);
    }

    @Test
    void urlModeAcceptsPlainHttpAndDeclinesLikeFormMode() throws Exception {
        ObjectNode local = urlRequest();
        local.put("url", "http://localhost:8080/oauth/callback");

        assertEquals("accept", elicit(
                handlerCapturing(ElicitationOutcome.accept(Map.of()), null), local)
                .path("action").asText(), "http is allowed, not just https");
        assertEquals("decline", elicit(handlerCapturing(ElicitationOutcome.decline(), null),
                urlRequest()).path("action").asText());
        assertEquals("cancel", elicit(handlerCapturing(ElicitationOutcome.cancel(), null),
                urlRequest()).path("action").asText());
    }

    @Test
    void declineAndCancelHaveNoContent() throws Exception {
        JsonNode declined = elicit(
                handlerCapturing(ElicitationOutcome.decline(), null), formRequest());
        assertEquals("decline", declined.path("action").asText());
        assertFalse(declined.has("content"));

        JsonNode cancelled = elicit(
                handlerCapturing(ElicitationOutcome.cancel(), null), formRequest());
        assertEquals("cancel", cancelled.path("action").asText());
        assertFalse(cancelled.has("content"));
    }

    @Test
    void acceptKeepsValueTypesForEveryPropertyKind() throws Exception {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("name", "Ada");
        content.put("age", 42L);
        content.put("score", 1.5d);
        content.put("ok", true);
        content.put("tags", List.of("x", "y"));

        JsonNode response = elicit(handlerCapturing(ElicitationOutcome.accept(content), null),
                formRequest());
        JsonNode accepted = response.path("content");

        assertTrue(accepted.path("name").isTextual());
        assertEquals("Ada", accepted.path("name").asText());
        assertTrue(accepted.path("age").isIntegralNumber());
        assertEquals(42L, accepted.path("age").asLong());
        assertTrue(accepted.path("score").isFloatingPointNumber());
        assertEquals(1.5d, accepted.path("score").asDouble());
        assertTrue(accepted.path("ok").isBoolean());
        assertTrue(accepted.path("ok").asBoolean());
        assertTrue(accepted.path("tags").isArray());
        assertEquals("x", accepted.path("tags").get(0).asText());
        assertEquals("y", accepted.path("tags").get(1).asText());
    }

    @Test
    void snakeCaseFieldsAndFollowUpFreeformRequestBothParse() throws Exception {
        ObjectNode first = formRequest();
        first.remove("sessionId");
        first.remove("toolCallId");
        first.put("session_id", "sess-snake");
        first.put("tool_call_id", "call-snake");
        Deque<ElicitationOutcome> outcomes = new ArrayDeque<>(List.of(
                ElicitationOutcome.accept(Map.of("choice", "other")),
                ElicitationOutcome.accept(Map.of("other", "typed answer"))));
        AtomicReference<ElicitationRequest> second = new AtomicReference<>();

        PermissionHandler handler = new PermissionHandler() {
            @Override
            public void handlePermissionRequest(String sessionId, JsonNode params,
                    CompletableFuture<String> response) {
                response.complete("reject");
            }

            @Override
            public void handleElicitationRequest(ElicitationRequest request,
                    CompletableFuture<ElicitationOutcome> response) {
                if (outcomes.size() == 1) {
                    second.set(request);
                }
                response.complete(outcomes.poll());
            }
        };

        JsonNode firstAnswer = elicit(handler, first);
        assertEquals("other", firstAnswer.path("content").path("choice").asText());

        ObjectNode followUp = MAPPER.createObjectNode().put("mode", "form")
                .put("sessionId", "sess-snake");
        ObjectNode schema = followUp.putObject("requestedSchema");
        schema.putArray("required").add("other");
        schema.putObject("properties").putObject("other").put("type", "string");

        JsonNode secondAnswer = elicit(handler, followUp);
        assertEquals("typed answer", secondAnswer.path("content").path("other").asText());
        assertNotNull(second.get());
        assertNull(second.get().requestId());
        assertEquals(PropertyType.STRING,
                second.get().schema().properties().get("other").type());
    }
}
