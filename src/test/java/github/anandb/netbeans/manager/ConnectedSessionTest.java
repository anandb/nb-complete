package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.HarnessCatalog;

class ConnectedSessionTest {

    @Test
    void defaultsAreUnknownHarnessAndNoAdvertisedFlags() {
        ConnectedSession session = new ConnectedSession();

        assertSame(HarnessCatalog.UNKNOWN, session.harness());
        assertFalse(session.isSessionCloseSupported());
        assertFalse(session.isSessionDeleteSupported());
        assertFalse(session.isSessionForkSupported());
        assertFalse(session.isSessionResumeSupported());
        assertFalse(session.isSessionLoadUnsupported());
        assertFalse(session.isEmbeddedContextSupported());
        assertFalse(session.isImageSupported());
        assertFalse(session.isAudioSupported());
        assertFalse(session.isMcpHttpSupported());
        assertFalse(session.isMcpSseSupported());
        assertFalse(session.isSystemPromptSupported());
        assertFalse(session.isAntigravitySystemPromptSupported());
        assertFalse(session.isMetaSystemPromptSupported());
        assertFalse(session.isAnySystemPromptSupported());
        assertFalse(session.isSessionSteeringSupported());
        assertFalse(session.isWhisperSteeringSupported());
        assertFalse(session.isKiroSteerSupported());
    }

    @Test
    void holdsHarnessAlongsideFlags() {
        ConnectedSession session = new ConnectedSession();

        session.setHarness(HarnessCatalog.GOOSE);
        session.setSessionCloseSupported(true);

        assertSame(HarnessCatalog.GOOSE, session.harness());
        assertTrue(session.isSessionCloseSupported());
    }

    @Test
    void anySystemPromptCombinesEveryTransport() {
        ConnectedSession session = new ConnectedSession();
        session.setAntigravitySystemPromptSupported(true);
        assertFalse(session.isSystemPromptSupported());
        assertTrue(session.isAnySystemPromptSupported());

        ConnectedSession metaOnly = new ConnectedSession();
        metaOnly.setMetaSystemPromptSupported(true);
        assertFalse(metaOnly.isSystemPromptSupported());
        assertTrue(metaOnly.isAnySystemPromptSupported());

        session.setSystemPromptSupported(true);
        assertTrue(session.isSystemPromptSupported());
    }

    @Test
    void resetClearsHarnessAndEveryFlag() {
        ConnectedSession session = new ConnectedSession();
        session.setHarness(HarnessCatalog.GOOSE);
        session.setSessionCloseSupported(true);
        session.setSessionDeleteSupported(true);
        session.setSessionForkSupported(true);
        session.setSessionResumeSupported(true);
        session.setSessionLoadUnsupported(true);
        session.setEmbeddedContextSupported(true);
        session.setImageSupported(true);
        session.setAudioSupported(true);
        session.setMcpHttpSupported(true);
        session.setMcpSseSupported(true);
        session.setSystemPromptSupported(true);
        session.setAntigravitySystemPromptSupported(true);
        session.setMetaSystemPromptSupported(true);
        session.setSessionSteeringSupported(true);
        session.setWhisperSteeringSupported(true);
        session.setKiroSteerSupported(true);

        session.reset();

        assertSame(HarnessCatalog.UNKNOWN, session.harness());
        assertFalse(session.isSessionCloseSupported());
        assertFalse(session.isSessionDeleteSupported());
        assertFalse(session.isSessionForkSupported());
        assertFalse(session.isSessionResumeSupported());
        assertFalse(session.isSessionLoadUnsupported());
        assertFalse(session.isEmbeddedContextSupported());
        assertFalse(session.isImageSupported());
        assertFalse(session.isAudioSupported());
        assertFalse(session.isMcpHttpSupported());
        assertFalse(session.isMcpSseSupported());
        assertFalse(session.isSystemPromptSupported());
        assertFalse(session.isAntigravitySystemPromptSupported());
        assertFalse(session.isMetaSystemPromptSupported());
        assertFalse(session.isAnySystemPromptSupported());
        assertFalse(session.isSessionSteeringSupported());
        assertFalse(session.isWhisperSteeringSupported());
        assertFalse(session.isKiroSteerSupported());
        assertEquals(HarnessCatalog.UNKNOWN.id(), session.harness().id());
    }
}
