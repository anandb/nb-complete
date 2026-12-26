package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class BreakModeMessagesTest {

    @Test
    void keysPerPolicy() {
        assertEquals(new BreakModeMessages.Keys("LBL_FsAllowShort", "MSG_ConfirmBreakModeFsAllow"),
                BreakModeMessages.keysFor(AcpFsPolicy.ALLOW));
        assertEquals(new BreakModeMessages.Keys("LBL_FsReadExternalShort", "MSG_ConfirmBreakModeFsReadExternal"),
                BreakModeMessages.keysFor(AcpFsPolicy.READ_ANY_WRITE_PROJECT));
        assertEquals(new BreakModeMessages.Keys("LBL_FsReadOnlyShort", "MSG_ConfirmBreakModeFsReadOnly"),
                BreakModeMessages.keysFor(AcpFsPolicy.READ_ONLY));
    }

    @Test
    void nullPolicyFallsBackToDefault() {
        assertEquals(BreakModeMessages.keysFor(AcpFsPolicy.DEFAULT), BreakModeMessages.keysFor(null));
    }
}
