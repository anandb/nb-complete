package github.anandb.netbeans.ui.components.assistant;


import java.awt.Component;
import java.awt.Graphics;
import java.awt.event.MouseEvent;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.TimingConstants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpButtonFlashTest {

    @Test
    void flashDurationTicksDoubledFromFortyEightToNinetySix() {
        assertEquals(96, TimingConstants.HELP_FLASH_TICKS);
    }

    @Test
    void flashStartsTimerAndStopRestoresIconAndCleansUp() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Icon original = new DummyIcon();
            JButton button = new JButton(original);
            int baseListeners = button.getMouseListeners().length;
            try {
                HelpButtonFlash.flash(button);

                Timer timer = (Timer) button.getClientProperty("HelpButtonFlash.timer");
                assertNotNull(timer);
                assertTrue(timer.isRunning());
                assertEquals(TimingConstants.HELP_FLASH_INTERVAL_MS, timer.getDelay());
                assertEquals(TimingConstants.HELP_FLASH_INITIAL_DELAY_MS, timer.getInitialDelay());
                assertEquals(baseListeners + 1, button.getMouseListeners().length);

                HelpButtonFlash.stop(button);

                assertFalse(timer.isRunning());
                assertNull(button.getClientProperty("HelpButtonFlash.timer"));
                assertNull(button.getClientProperty("HelpButtonFlash.listener"));
                assertNull(button.getClientProperty("HelpButtonFlash.origIcon"));
                assertSame(original, button.getIcon());
                assertEquals(baseListeners, button.getMouseListeners().length);
            } finally {
                HelpButtonFlash.stop(button);
            }
        });
    }

    @Test
    void mousePressStopsRunningFlash() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Icon original = new DummyIcon();
            JButton button = new JButton(original);
            try {
                HelpButtonFlash.flash(button);
                Timer timer = (Timer) button.getClientProperty("HelpButtonFlash.timer");
                assertNotNull(timer);
                assertTrue(timer.isRunning());

                MouseEvent press = new MouseEvent(button, MouseEvent.MOUSE_PRESSED,
                        System.currentTimeMillis(), 0, 1, 1, 1, false);
                button.dispatchEvent(press);

                assertFalse(timer.isRunning());
                assertNull(button.getClientProperty("HelpButtonFlash.timer"));
                assertSame(original, button.getIcon());
            } finally {
                HelpButtonFlash.stop(button);
            }
        });
    }

    private static final class DummyIcon implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            // No-op for headless test.
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}
