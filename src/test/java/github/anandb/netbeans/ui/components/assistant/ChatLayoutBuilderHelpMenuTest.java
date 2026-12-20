package github.anandb.netbeans.ui.components.assistant;


import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatLayoutBuilderHelpMenuTest {

    @Test
    void leftClickOpensHelpMenu() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Help");
            AtomicInteger opens = new AtomicInteger();
            ChatLayoutBuilder.wireLeftAndRightClick(button, opens::incrementAndGet);

            button.doClick();

            assertEquals(1, opens.get());
        });
    }

    @Test
    void rightClickPopupTriggerOnPressOpensOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Help");
            AtomicInteger opens = new AtomicInteger();
            ChatLayoutBuilder.wireLeftAndRightClick(button, opens::incrementAndGet);

            long now = System.currentTimeMillis();
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_PRESSED, now,
                    InputEvent.BUTTON3_DOWN_MASK, 4, 4, 1, true, MouseEvent.BUTTON3));
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_RELEASED, now + 10,
                    0, 4, 4, 1, false, MouseEvent.BUTTON3));

            assertEquals(1, opens.get());
        });
    }

    @Test
    void rightClickPopupTriggerOnReleaseOpensOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Help");
            AtomicInteger opens = new AtomicInteger();
            ChatLayoutBuilder.wireLeftAndRightClick(button, opens::incrementAndGet);

            long now = System.currentTimeMillis();
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_PRESSED, now,
                    InputEvent.BUTTON3_DOWN_MASK, 4, 4, 1, false, MouseEvent.BUTTON3));
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_RELEASED, now + 10,
                    0, 4, 4, 1, true, MouseEvent.BUTTON3));

            assertEquals(1, opens.get());
        });
    }

    @Test
    void leftButtonPopupTriggerDoesNotDoubleFireFromMouseListener() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Help");
            AtomicInteger opens = new AtomicInteger();
            ChatLayoutBuilder.wireLeftAndRightClick(button, opens::incrementAndGet);

            long now = System.currentTimeMillis();
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_PRESSED, now,
                    InputEvent.BUTTON1_DOWN_MASK, 4, 4, 1, true, MouseEvent.BUTTON1));

            assertEquals(0, opens.get());
        });
    }

    @Test
    void disabledButtonIgnoresRightClick() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JButton button = new JButton("Help");
            button.setEnabled(false);
            AtomicInteger opens = new AtomicInteger();
            ChatLayoutBuilder.wireLeftAndRightClick(button, opens::incrementAndGet);

            long now = System.currentTimeMillis();
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_PRESSED, now,
                    InputEvent.BUTTON3_DOWN_MASK, 4, 4, 1, true, MouseEvent.BUTTON3));
            button.dispatchEvent(new MouseEvent(button, MouseEvent.MOUSE_RELEASED, now + 10,
                    0, 4, 4, 1, true, MouseEvent.BUTTON3));

            assertEquals(0, opens.get());
        });
    }
}
