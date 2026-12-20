package github.anandb.netbeans.ui.components.permission;

import java.awt.Dimension;
import java.awt.Taskbar;
import java.awt.Window;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.openide.windows.WindowManager;

/** Slides the permission panel open and closed by animating its preferred height. */
final class PermissionSlideAnimator {

    private static final int SLIDE_STEPS = 8;
    private static final int SLIDE_INTERVAL_MS = 20;

    private final JPanel panel;
    private final Runnable stopWobble;

    /** Active slide animation timer. Stored so open and close can stop any running
     *  animation before starting a new one, preventing two timers from fighting over
     *  the panel height. EDT-only: every mutation must happen on the Event Dispatch Thread. */
    private Timer slideTimer;

    /** True while close animation is running. Guards against the redundant second close
     *  call (button handler + response.whenComplete) restarting the close animation from a
     *  partially-collapsed height. */
    private boolean slideClosing;

    PermissionSlideAnimator(JPanel panel, Runnable stopWobble) {
        this.panel = panel;
        this.stopWobble = stopWobble;
    }

    void open() {
        assert SwingUtilities.isEventDispatchThread();
        stopSlideTimer();
        slideClosing = false;
        panel.setVisible(true);
        // Clear any stale preferred-size override from previous close()
        // so getPreferredSize() returns the natural layout height.
        panel.setPreferredSize(null);

        int expectedWidth = panel.getParent() != null ? panel.getParent().getWidth() : 400;
        if (expectedWidth > 0) {
            panel.setSize(new Dimension(expectedWidth, Short.MAX_VALUE));
            panel.doLayout();
        }

        panel.revalidate();
        int targetHeight = panel.getPreferredSize().height;
        panel.setPreferredSize(new Dimension(expectedWidth, 0));
        panel.revalidate();

        flashTaskbar();

        slideTimer = new Timer(SLIDE_INTERVAL_MS, null);
        final int[] step = {0};
        slideTimer.addActionListener(e -> {
            step[0]++;
            int h = targetHeight * step[0] / SLIDE_STEPS;
            panel.setPreferredSize(new Dimension(panel.getParent() != null ? panel.getParent().getWidth() : 400, h));
            panel.setSize(new Dimension(panel.getWidth(), h));
            panel.revalidate();
            if (step[0] >= SLIDE_STEPS) {
                slideTimer.stop();
                slideTimer = null;
                // Release preferred-size override so layout uses natural height
                panel.setPreferredSize(null);
                panel.revalidate();
            }
        });
        slideTimer.start();
    }

    void close() {
        assert SwingUtilities.isEventDispatchThread();
        if (!panel.isVisible()) return;
        if (slideClosing) return; // close animation already running
        stopSlideTimer();
        slideClosing = true;
        stopWobble.run();
        int startHeight = panel.getHeight();
        slideTimer = new Timer(SLIDE_INTERVAL_MS, null);
        final int[] step = {SLIDE_STEPS};
        slideTimer.addActionListener(e -> {
            step[0]--;
            int h = startHeight * step[0] / SLIDE_STEPS;
            panel.setPreferredSize(new Dimension(panel.getParent() != null ? panel.getParent().getWidth() : 400, h));
            panel.revalidate();
            if (step[0] <= 0) {
                slideTimer.stop();
                slideTimer = null;
                slideClosing = false;
                panel.setVisible(false);
                panel.setPreferredSize(new Dimension(0, 0));
                panel.revalidate();
            }
        });
        slideTimer.start();
    }

    /** Stops any running animation and clears the closing guard. EDT-only. */
    void cancel() {
        stopSlideTimer();
        slideClosing = false;
    }

    private void stopSlideTimer() {
        if (slideTimer != null) {
            slideTimer.stop();
            slideTimer = null;
        }
    }

    /** Flashes the OS taskbar to draw attention to the permission request. */
    private static void flashTaskbar() {
        try {
            if (!Taskbar.isTaskbarSupported()) return;
            Window w = WindowManager.getDefault().getMainWindow();
            if (w == null) return;
            Taskbar tb = Taskbar.getTaskbar();
            // requestWindowUserAttention (Java 20+) or requestWindowFocus (Java 9-17)
            try {
                tb.getClass().getMethod("requestWindowUserAttention", Window.class)
                        .invoke(tb, w);
            } catch (NoSuchMethodException e) {
                try {
                    tb.getClass().getMethod("requestWindowFocus", Window.class)
                            .invoke(tb, w);
                } catch (NoSuchMethodException e2) {
                    // Neither method available — skip
                }
            }
        } catch (Exception ex) {
            // Silently ignore — taskbar flash is best-effort
        }
    }
}
