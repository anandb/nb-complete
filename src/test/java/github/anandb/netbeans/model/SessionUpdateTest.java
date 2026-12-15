package github.anandb.netbeans.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import github.anandb.netbeans.support.MapperSupplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionUpdateTest {

    @Test
    void compactionUpdateMapsItsWireFields() throws Exception {
        ObjectMapper mapper = MapperSupplier.get();
        JsonNode root = mapper.readTree("""
                {"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{
                  "sessionUpdate":"compaction_update","compactionId":"c-1","status":"completed",
                  "summary":[{"type":"text","text":"retained"}],"error":null}}}
                """);

        SessionUpdate update = mapper.convertValue(root, SessionUpdate.class);

        assertEquals(MessageType.compaction_update, update.update().type());
        assertEquals("c-1", update.update().compactionId());
        assertEquals("completed", update.update().statusText());
        assertEquals("retained", update.update().summary().get(0).get("text").asText());
        assertTrue(update.update().error() == null || update.update().error().isNull());
    }

    @Test
    void noticeUpdateMapsItsWireFields() throws Exception {
        ObjectMapper mapper = MapperSupplier.get();
        JsonNode root = mapper.readTree("""
                {"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{
                  "sessionUpdate":"notice","severity":"warning","title":"MCP server unavailable",
                  "description":"Plain **text**"}}}
                """);

        SessionUpdate update = mapper.convertValue(root, SessionUpdate.class);

        assertEquals(MessageType.notice, update.update().type());
        assertEquals("warning", update.update().severity());
        assertEquals("MCP server unavailable", update.update().title());
        assertEquals("Plain **text**", update.update().description());
    }

    @Test
    void testSessionUpdateStructure() {
        SessionUpdate.Params params = new SessionUpdate.Params("session1", null);
        SessionUpdate update = new SessionUpdate("2.0", "session/update", params);

        assertEquals("2.0", update.jsonrpc());
        assertEquals("session/update", update.method());
        assertEquals("session1", update.params().sessionId());
        assertNull(update.update());
    }

    @Test
    void syntheticSystemNoticeCarriesLevelAndTextWithoutASession() {
        SessionUpdate update = SessionUpdate.syntheticSystemNotice(
                "warning", "You're using credits faster than your rate limit allows.");

        assertEquals(MessageType.system_notice, update.update().type());
        assertEquals("warning", update.kind());
        assertEquals("You're using credits faster than your rate limit allows.",
                update.content().asText());
        assertNull(update.params().sessionId(),
                "account-wide notices belong to the active panel, not a session");
    }

    @Test
    void testNestedMessageInUpdate() {
        Message msg = new Message("m1", "thought", null, null, "thinking");
        SessionUpdate.UpdateData data = new SessionUpdate.UpdateData(
            MessageType.message, null, null, "m1", null, msg, null, null, true, null, null, null, null, null,
                null, null, null, null, null, null, null
        );
        SessionUpdate.Params params = new SessionUpdate.Params("s1", data);
        SessionUpdate update = new SessionUpdate("2.0", "session/update", params);

        assertNotNull(update.message());
        assertEquals("m1", update.message().id());
        assertEquals("thought", update.message().type());
    }
}
