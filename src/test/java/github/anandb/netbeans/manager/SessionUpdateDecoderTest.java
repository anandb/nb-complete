package github.anandb.netbeans.manager;

import com.fasterxml.jackson.databind.JsonNode;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.SessionUpdate;
import github.anandb.netbeans.json.MapperSupplier;
import java.io.IOException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Layer-2 golden tests for the pure {@code session/update} wire decoder: both wire
 * shapes (update-wrapper and bare textual turn-end) plus the never-throws contract.
 */
class SessionUpdateDecoderTest {

    private static JsonNode json(String source) throws IOException {
        return MapperSupplier.get().readTree(source);
    }

    @Test
    void textualRespondingFinishedDecodesToSyntheticUpdate() throws IOException {
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s1\",\"sessionUpdate\":\"responding_finished\"}"));

        assertNotNull(update, "textual turn-end must survive decoding");
        assertEquals(MessageType.responding_finished, update.update().type());
        assertEquals("s1", update.params().sessionId());
        assertNull(update.update().messageId(), "synthetic turn-end carries no messageId");
        assertEquals("2.0", update.jsonrpc());
        assertEquals("session/update", update.method());
    }

    @Test
    void objectFormTurnEndSignalAlsoDecodes() throws IOException {
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s2\",\"sessionUpdate\":{\"type\":\"end_turn\"}}"));

        assertNotNull(update, "object-form turn-end must decode via the rawType branch");
        assertEquals(MessageType.end_turn, update.update().type());
        assertEquals("s2", update.params().sessionId());
    }

    @Test
    void wrappedChunkPreservesMessageIdAndSessionId() throws IOException {
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"oc-1\",\"update\":{"
                + "\"sessionUpdate\":\"agent_message_chunk\",\"messageId\":\"m-7\","
                + "\"content\":{\"type\":\"text\",\"text\":\"hello\"}}}"));

        assertNotNull(update);
        assertEquals(MessageType.agent_message_chunk, update.update().type());
        assertEquals("m-7", update.update().messageId());
        assertEquals("oc-1", update.params().sessionId());
    }

    @Test
    void keyedPlanUpdatesDecodeWithPlanPayloadAndPlanId() throws IOException {
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s1\",\"update\":{\"sessionUpdate\":\"plan_update\","
                + "\"plan\":{\"type\":\"markdown\",\"planId\":\"doc\",\"content\":\"# Plan\"}}}"));
        assertNotNull(update);
        assertEquals(MessageType.plan_update, update.update().type());
        assertEquals("doc", update.update().plan().path("planId").asText());
        assertEquals("markdown", update.update().plan().path("type").asText());

        SessionUpdate removed = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s1\",\"update\":{\"sessionUpdate\":\"plan_removed\",\"planId\":\"doc\"}}"));
        assertNotNull(removed);
        assertEquals(MessageType.plan_removed, removed.update().type());
        assertEquals("doc", removed.update().planId());
    }

    @Test
    void availableCommandsUpdateDecodesToItsOwnType() throws IOException {
        // Decode is type-pure: it maps wire → model. The turn-end decision belongs to
        // SessionLifecycleHandler (layer 3); nothing here flags turn end.
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"g-1\",\"update\":{"
                + "\"sessionUpdate\":\"available_commands_update\","
                + "\"availableCommands\":[{\"name\":\"session_ready\",\"description\":\"ready\"}]}}"));

        assertNotNull(update);
        assertEquals(MessageType.available_commands_update, update.update().type());
        assertEquals(1, update.update().availableCommands().size());
        assertEquals("session_ready", update.update().availableCommands().get(0).name());
    }

    @Test
    void undecodablePayloadReturnsNullInsteadOfThrowing() throws IOException {
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s3\",\"update\":{\"sessionUpdate\":{\"type\":42}}}"));

        assertNull(update, "undecodable payloads are dropped, never thrown");
    }

    @Test
    void nullParamsNeverThrows() {
        assertNull(SessionUpdateDecoder.decode(null), "null params are dropped, never thrown");
        assertNull(SessionUpdateDecoder.decode(MapperSupplier.get().nullNode()), "NullNode is dropped, never thrown");
    }

    @Test
    void unknownFutureTypeSurvivesWithNullType() throws IOException {
        SessionUpdate update = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s9\",\"update\":{\"sessionUpdate\":\"some_future_kind\"}}"));
        assertNotNull(update, "unknown enum must not drop the update");
        assertEquals("s9", update.params().sessionId());
        assertNull(update.update().type(), "unknown type maps to null, caller decides");
    }

    @Test
    void acpDiscriminantsDecodeToNonNullTypes() throws IOException {
        // The enum must carry the exact ACP wire names (singular): a mismatch makes
        // Jackson null the type (READ_UNKNOWN_ENUM_VALUES_AS_NULL), and
        // MessageTypeRegistry then drops the update as "NULL type".
        SessionUpdate cfg = SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"oc-cfg\",\"update\":{\"sessionUpdate\":\"config_option_update\","
                + "\"configOptions\":[{\"id\":\"mode\",\"name\":\"Mode\",\"category\":\"mode\","
                + "\"type\":\"select\",\"currentValue\":\"plan\",\"options\":[]}]}}"));
        assertEquals(MessageType.config_option_update, cfg.update().type());
        assertEquals(1, cfg.update().configOptions().size());
        assertEquals("mode", cfg.update().configOptions().get(0).id());

        assertEquals(MessageType.session_info_update, SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s\",\"update\":{\"sessionUpdate\":\"session_info_update\"}}"))
            .update().type());

        assertEquals(MessageType.current_mode_update, SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s\",\"update\":{\"sessionUpdate\":\"current_mode_update\"}}"))
            .update().type());
    }

    @Test
    void legacySpellingsDecodeToCanonicalType() throws IOException {
        // Older spellings are kept as @JsonAlias so both wire forms map to one enum.
        assertEquals(MessageType.config_option_update, SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s\",\"update\":{\"sessionUpdate\":\"config_options_update\"}}"))
            .update().type());
        assertEquals(MessageType.session_info_update, SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"s\",\"update\":{\"sessionUpdate\":\"session_info_updated\"}}"))
            .update().type());
    }

    @Test
    void sessionInfoMetaTracksAndClearsTheActiveRunId() throws IOException {
        ActiveRunTracker.clear();
        SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"gs\",\"update\":{\"sessionUpdate\":\"session_info_update\","
                + "\"_meta\":{\"goose\":{\"activeRunId\":\"run-7\"}}}}"));
        assertEquals("run-7", ActiveRunTracker.get("gs"));

        SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"gs\",\"update\":{\"sessionUpdate\":\"session_info_update\","
                + "\"_meta\":{\"goose\":{\"activeRunId\":null}}}}"));
        assertNull(ActiveRunTracker.get("gs"), "a null activeRunId ends the run");
        ActiveRunTracker.clear();
    }

    @Test
    void emptyOrNonTextRunIdEndsTheRun() throws IOException {
        ActiveRunTracker.clear();
        SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"gs\",\"update\":{\"sessionUpdate\":\"session_info_update\","
                + "\"_meta\":{\"goose\":{\"activeRunId\":\"run-7\"}}}}"));
        assertEquals("run-7", ActiveRunTracker.get("gs"));

        SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"gs\",\"update\":{\"sessionUpdate\":\"session_info_update\","
                + "\"_meta\":{\"goose\":{\"activeRunId\":\"\"}}}}"));
        assertNull(ActiveRunTracker.get("gs"), "an empty activeRunId must not keep a dead run id");

        ActiveRunTracker.update("gs", json("{\"_meta\":{\"goose\":{\"activeRunId\":\"run-8\"}}}"));
        assertEquals("run-8", ActiveRunTracker.get("gs"));
        ActiveRunTracker.update("gs", json("{\"_meta\":{\"goose\":{\"activeRunId\":42}}}"));
        assertNull(ActiveRunTracker.get("gs"), "a non-textual run id is not a usable run id");
        ActiveRunTracker.clear();
    }

    @Test
    void updatesWithoutRunMetaLeaveTheTrackerAlone() throws IOException {
        ActiveRunTracker.clear();
        ActiveRunTracker.update("gs", json("{\"_meta\":{\"goose\":{\"queuedSteer\":{\"messageId\":\"m\"}}}}"));
        assertNull(ActiveRunTracker.get("gs"), "queuedSteer meta is not a run id");

        SessionUpdateDecoder.decode(json(
            "{\"sessionId\":\"gs\",\"update\":{\"sessionUpdate\":\"agent_message_chunk\"}}"));
        assertNull(ActiveRunTracker.get("gs"));
    }
}
