package github.anandb.netbeans.ui.components.assistant;


import java.awt.Component;

import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the focus-recovery rule: a dismissed window can keep keystroke delivery on X11, and
 * the composer may only take focus back when the assistant's own window is the active one.
 */
class ComponentLifecycleHandlerTest {

    /** Headless components never show, so a visible focus owner needs a stand-in. */
    private static final class ShowingPanel extends JPanel {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean isShowing() {
            return true;
        }
    }

    @Test
    void recoversWhenTheFocusOwnerIsGone() {
        JPanel window = new JPanel();
        JTextArea input = new JTextArea();
        window.add(input);
        assertTrue(ComponentLifecycleHandler.shouldRecoverFocus(null, true, input, window));
    }

    @Test
    void recoversWhenTheFocusOwnerWasInADisposedWindow() {
        JPanel window = new JPanel();
        JTextArea input = new JTextArea();
        window.add(input);
        Component deadOwner = new JPanel();
        assertTrue(ComponentLifecycleHandler.shouldRecoverFocus(deadOwner, true, input, window));
    }

    @Test
    void leavesAFocusedOwnerAlone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel window = new JPanel();
            JTextArea input = new JTextArea();
            window.add(input);
            assertFalse(ComponentLifecycleHandler.shouldRecoverFocus(new ShowingPanel(), true, input, window));
        });
    }

    @Test
    void doesNothingWhileTheAssistantIsHidden() {
        JPanel window = new JPanel();
        JTextArea input = new JTextArea();
        window.add(input);
        assertFalse(ComponentLifecycleHandler.shouldRecoverFocus(null, false, input, window));
    }

    @Test
    void doesNothingWhenAnotherWindowIsActive() {
        JPanel assistantWindow = new JPanel();
        JTextArea input = new JTextArea();
        assistantWindow.add(input);
        JPanel otherWindow = new JPanel();
        assertFalse(ComponentLifecycleHandler.shouldRecoverFocus(null, true, input, otherWindow));
    }

    @Test
    void doesNothingWithoutAnActiveWindow() {
        JTextArea input = new JTextArea();
        assertFalse(ComponentLifecycleHandler.shouldRecoverFocus(null, true, input, null));
    }
}
