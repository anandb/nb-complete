package github.anandb.netbeans.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SessionUpdateTest {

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
