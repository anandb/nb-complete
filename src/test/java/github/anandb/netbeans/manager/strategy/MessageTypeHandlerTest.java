package github.anandb.netbeans.manager.strategy;

import static github.anandb.netbeans.json.Json.obj;
import static github.anandb.netbeans.json.Json.toJsonNode;
import static github.anandb.netbeans.json.Json.val;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionState;
import github.anandb.netbeans.model.SessionUpdate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageTypeHandlerTest {

    private static JsonNode text(String value) {
        return value == null ? null : toJsonNode(val(value));
    }

    private static SessionUpdate createUpdateWithOutput(String outputText) {
        JsonNode rawOutput = toJsonNode(obj("output", outputText));
        SessionUpdate.UpdateData ud = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.tool_call).messageId("m1").status(text("completed")).rawOutput(rawOutput).build();
        SessionUpdate.Params params = new SessionUpdate.Params("s1", ud);
        return new SessionUpdate("2.0", "session/update", params);
    }

    @Test
    void planEntryCompactJson() {
        SessionUpdate update = createUpdateWithOutput(
                "[{\"content\":\"x\",\"status\":\"y\",\"priority\":\"z\"}]"
        );
        assertTrue(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void planEntryWithWhitespaceAfterBracket() {
        SessionUpdate update = createUpdateWithOutput(
                "[ {\"content\":\"x\",\"status\":\"y\",\"priority\":\"z\"}]"
        );
        assertTrue(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void planEntryPrettyPrinted() {
        SessionUpdate update = createUpdateWithOutput(
                "[\n  {\"content\":\"x\",\"status\":\"y\",\"priority\":\"z\"}\n]"
        );
        assertTrue(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void gitLogLineNotPlan() {
        SessionUpdate update = createUpdateWithOutput(
                "[main 4884fb0] fix: guard 5 potential NPE paths"
        );
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void nonJsonTextNotPlan() {
        SessionUpdate update = createUpdateWithOutput("hello world");
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void jsonObjectNotPlan() {
        SessionUpdate update = createUpdateWithOutput("{\"key\":\"val\"}");
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void jsonArrayOfPrimitivesNotPlan() {
        SessionUpdate update = createUpdateWithOutput("[1, 2, 3]");
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void emptyOutputNotPlan() {
        SessionUpdate update = createUpdateWithOutput("");
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void nullOutputIsNotPlan() {
        SessionUpdate.Params params = new SessionUpdate.Params("s1", null);
        SessionUpdate update = new SessionUpdate("2.0", "session/update", params);
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void nonCompletedStatusIsNotPlan() {
        JsonNode rawOutput = toJsonNode(obj("output", "[{\"content\":\"x\",\"status\":\"y\",\"priority\":\"z\"}]"));
        SessionUpdate.UpdateData ud = new SessionUpdate.UpdateData.Builder()
                .type(MessageType.tool_call).messageId("m1").status(text("running")).rawOutput(rawOutput).build();
        SessionUpdate.Params params = new SessionUpdate.Params("s1", ud);
        SessionUpdate update = new SessionUpdate("2.0", "session/update", params);
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void planEntryMissingFieldsNotPlan() {
        SessionUpdate update = createUpdateWithOutput(
                "[{\"name\":\"foo\",\"value\":\"bar\"}]"
        );
        assertFalse(MessageTypeRegistry.isPlanToolCall(update));
    }

    @Test
    void historyReplayIsNotCaptured() {
        // Replay during session/load must not re-count messages or re-record usage.
        assertFalse(MessageTypeRegistry.shouldCapture(SessionState.LOADING));
        assertTrue(MessageTypeRegistry.shouldCapture(SessionState.IDLE));
        assertTrue(MessageTypeRegistry.shouldCapture(SessionState.STREAMING));
        // No session at all is not a replay.
        assertTrue(MessageTypeRegistry.shouldCapture(null));
    }
}
