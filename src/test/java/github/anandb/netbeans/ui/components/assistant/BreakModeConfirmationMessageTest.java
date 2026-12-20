package github.anandb.netbeans.ui.components.assistant;


import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.openide.util.NbBundle;

import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.ui.UIBundle;

/** Tests Break-mode confirmation copy for every {@link AcpFsPolicy} (FA-9). */
class BreakModeConfirmationMessageTest {

    @Test
    void allowPolicyMessageNamesPolicyAndOutsideBehavior() {
        String msg = ChatLayoutBuilder.breakModeConfirmationMessage(AcpFsPolicy.ALLOW);

        assertTrue(msg.contains(NbBundle.getMessage(UIBundle.class, "LBL_FsAllowShort")), msg);
        assertTrue(msg.contains("Outside-project file reads and writes are strictly denied"), msg);
    }

    @Test
    void readAnyWriteProjectMessageNamesPolicyAndOutsideBehavior() {
        String msg = ChatLayoutBuilder.breakModeConfirmationMessage(AcpFsPolicy.READ_ANY_WRITE_PROJECT);

        assertTrue(msg.contains(NbBundle.getMessage(UIBundle.class, "LBL_FsReadExternalShort")), msg);
        assertTrue(msg.contains("Outside-project files can be read"), msg);
        assertTrue(msg.contains("outside-project writes are strictly denied"), msg);
    }

    @Test
    void readOnlyPolicyMessageNamesPolicyAndBlocksWritesAndOutsideReads() {
        String msg = ChatLayoutBuilder.breakModeConfirmationMessage(AcpFsPolicy.READ_ONLY);

        assertTrue(msg.contains(NbBundle.getMessage(UIBundle.class, "LBL_FsReadOnlyShort")), msg);
        assertTrue(msg.contains("All writes"), msg);
        assertTrue(msg.contains("outside-project file reads are strictly denied"), msg);
    }

    @Test
    void nullPolicyFallsBackToDefaultAllow() {
        String msg = ChatLayoutBuilder.breakModeConfirmationMessage(null);

        assertTrue(msg.contains(NbBundle.getMessage(UIBundle.class, "LBL_FsAllowShort")), msg);
    }
}
