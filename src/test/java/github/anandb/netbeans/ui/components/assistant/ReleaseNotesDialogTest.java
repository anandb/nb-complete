package github.anandb.netbeans.ui.components.assistant;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

import java.awt.Frame;
import java.awt.Window;

import javax.swing.JButton;
import javax.swing.JDialog;

import org.junit.jupiter.api.Test;

class ReleaseNotesDialogTest {

    @Test
    void resolveOwnerAcceptsDialogsFramesAndNull() {
        JDialog dialog = mock(JDialog.class);
        assertSame(dialog, ReleaseNotesDialog.resolveOwner(dialog),
                "a JDialog ancestor must be accepted as owner, not cast to Frame");

        Frame frame = mock(Frame.class);
        assertSame(frame, ReleaseNotesDialog.resolveOwner(frame));

        assertNull(ReleaseNotesDialog.resolveOwner(new JButton()),
                "a component with no window ancestor resolves to no owner");
        assertNull(ReleaseNotesDialog.resolveOwner(null));
    }

    @Test
    void resolveOwnerReturnsWindowMock() {
        Window window = mock(Window.class);
        assertSame(window, ReleaseNotesDialog.resolveOwner(window));
    }
}
