package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.contract.PermissionHandler;
import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.json.ObjectBuilder;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static github.anandb.netbeans.json.Json.arr;
import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Parsing and response shaping for the ACP {@code elicitation/create} wire contract. */
class AcpRequestRouterElicitationTest {

    private static ObjectBuilder choiceProperty() {
        return obj("type", "string")
                .put("title", "Choice")
                .put("oneOf", arr(
                        obj("const", "a").put("title", "Option A"),
                        obj("const", "b").put("title", "Option B")
                                .put("description", "The second option")));
    }

    private static ObjectBuilder choiceSchema(ObjectBuilder properties) {
        return obj("type", "object")
                .put("title", "Choice form")
                .put("required", arr("choice"))
                .put("properties", properties);
    }

    private static JsonNode formRequest() {
        return formRequestWithMode("form", obj("choice", choiceProperty()));
    }

    private static JsonNode formRequestWithMode(String mode, ObjectBuilder properties) {
        return toJsonNode(obj("mode", mode)
                .put("sessionId", "sess-1")
                .put("toolCallId", "call-1")
                .put("message", "Pick one")
                .put("requestedSchema", choiceSchema(properties)));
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
        ObjectBuilder properties = obj("choice", choiceProperty())
                .put("note", obj("type", "string")
                        .put("minLength", 3)
                        .put("maxLength", 40)
                        .put("pattern", "[a-z]+")
                        .put("format", "email")
                        .put("default", "abc"))
                .put("flag", obj("type", "boolean")
                        .put("default", true))
                .put("count", obj("type", "integer")
                        .put("minimum", 1)
                        .put("maximum", 9)
                        .put("default", 4))
                .put("ratio", obj("type", "number")
                        .put("minimum", 0.5)
                        .put("maximum", 9.5))
                .put("tags", obj("type", "array")
                        .put("minItems", 1)
                        .put("maxItems", 3)
                        .put("items", obj("anyOf", arr(
                                obj("const", "x").put("title", "X"),
                                obj("const", "y").put("title", "Y")))));

        AtomicReference<ElicitationRequest> captured = new AtomicReference<>();
        elicit(handlerCapturing(ElicitationOutcome.cancel(), captured),
                formRequestWithMode("form", properties));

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
        JsonNode request = formRequestWithMode("url", obj("choice", choiceProperty()));

        JsonNode response = elicit(handler, request);

        assertEquals("cancel", response.path("action").asText());
        assertEquals(0, calls.get(), "URL mode is not rendered, so the UI must not be consulted");
    }

    @Test
    void missingSchemaOrHandlerCancels() throws Exception {
        JsonNode noSchema = toJsonNode(obj("mode", "form"));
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
        CountDownLatch releaseEdt = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            try {
                releaseEdt.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        CompletableFuture<JsonNode> future;
        try {
            future = router.handleCreateElicitation(formRequest());
            epoch.incrementAndGet();
        } finally {
            releaseEdt.countDown();
        }
        SwingUtilities.invokeAndWait(() -> { });

        assertEquals("cancel", future.get(5, TimeUnit.SECONDS).path("action").asText());
        assertEquals(0, calls.get(), "a form from a superseded turn must never be displayed");
    }

    /** A schema carrying exactly one property of the caller's choosing. */
    private static JsonNode formWith(String key, Json propertySchema, Json required) {
        ObjectBuilder schema = obj().put("properties", obj(key, propertySchema));
        if (required != null) {
            schema.put("required", required);
        }
        return toJsonNode(obj("mode", "form")
                .put("sessionId", "sess-1")
                .put("requestedSchema", schema));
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
        Json required = arr("config");
        Json object = obj("type", "object");
        assertCancelsWithoutRendering("an object property has no control, so the required field "
                + "could never be answered", formWith("config", object, required));

        Json plainArray = obj("type", "array").put("items", obj("type", "string"));
        assertCancelsWithoutRendering("an array without a choice list cannot be rendered",
                formWith("tags", plainArray, required));

        Json scalarEnum = obj("type", "integer").put("enum", arr(1, 5));
        assertCancelsWithoutRendering("a free numeric field would answer values its enum forbids "
                + "(ADR 0049)", formWith("count", scalarEnum, required));
    }

    @Test
    void malformedSchemaCancelsTheRequest() throws Exception {
        Json text = obj("type", "string");
        assertCancelsWithoutRendering("a non-array required list cannot be honoured",
                formWith("note", text, val("note")));

        assertCancelsWithoutRendering("required lists a property the schema never declares",
                formWith("note", text, arr("ghost")));

        Json inverted = obj("type", "number").put("minimum", 10).put("maximum", 5);
        assertCancelsWithoutRendering("no value satisfies minimum > maximum",
                formWith("ratio", inverted, null));

        Json tooManyItems = obj("type", "array")
                .put("minItems", 4)
                .put("items", obj("anyOf", arr(obj("const", "x"))));
        assertCancelsWithoutRendering("minItems exceeds the number of offered choices",
                formWith("tags", tooManyItems, null));
    }

    @Test
    void nonScalarConstProducesNoChoice() throws Exception {
        Json property = obj("type", "string")
                .put("oneOf", arr(obj("const", obj("nested", true)).put("title", "Pick")));
        assertCancelsWithoutRendering("an object const has no value to answer with",
                formWith("choice", property, arr("choice")));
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

    private static JsonNode urlRequest() {
        return urlRequest("https://agent.example.com/connect?elicitationId=github-oauth-001",
                "Please authorize access to your repositories.");
    }

    private static JsonNode urlRequest(String url, String message) {
        ObjectBuilder root = obj("mode", "url")
                .put("requestId", 12)
                .put("elicitationId", "github-oauth-001");
        if (url != null) {
            root.put("url", url);
        }
        if (message != null) {
            root.put("message", message);
        }
        return toJsonNode(root);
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
            JsonNode params = urlRequest(url, "Please authorize access to your repositories.");
            assertCancelsWithoutRendering("only absolute http(s) with a host and no credentials "
                    + "may be handed to the browser", params);
        }
        JsonNode missing = urlRequest(null, "Please authorize access to your repositories.");
        assertCancelsWithoutRendering("url mode without an address", missing);

        JsonNode unprompted = urlRequest(
                "https://agent.example.com/connect?elicitationId=github-oauth-001", null);
        assertCancelsWithoutRendering("url mode without a prompt", unprompted);
    }

    @Test
    void urlModeAcceptsPlainHttpAndDeclinesLikeFormMode() throws Exception {
        JsonNode local = urlRequest("http://localhost:8080/oauth/callback",
                "Please authorize access to your repositories.");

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
        JsonNode first = toJsonNode(obj("mode", "form")
                .put("session_id", "sess-snake")
                .put("tool_call_id", "call-snake")
                .put("message", "Pick one")
                .put("requestedSchema", choiceSchema(obj("choice", choiceProperty()))));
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

        JsonNode followUp = toJsonNode(obj("mode", "form")
                .put("sessionId", "sess-snake")
                .put("requestedSchema", obj("required", arr("other"))
                        .put("properties", obj("other", obj("type", "string")))));

        JsonNode secondAnswer = elicit(handler, followUp);
        assertEquals("typed answer", secondAnswer.path("content").path("other").asText());
        assertNotNull(second.get());
        assertNull(second.get().requestId());
        assertEquals(PropertyType.STRING,
                second.get().schema().properties().get("other").type());
    }
}
