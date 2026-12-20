package github.anandb.netbeans.ui.components.miniassistant;

import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import javax.swing.JDialog;
import javax.swing.JSplitPane;

import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.PrefStore;

/** Persists and restores the mini assistant window bounds and input divider height. */
final class MiniAssistantGeometry {

    private MiniAssistantGeometry() {
    }

    static void restoreBounds(JDialog dialog) {
        PrefStore prefs = PlatformBridge.prefStoreSafe();
        int w = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_WIDTH, 500);
        int h = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_HEIGHT, 300);
        int x = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_X, Integer.MIN_VALUE);
        int y = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_Y, Integer.MIN_VALUE);

        w = Math.max(250, w);
        h = Math.max(150, h);
        dialog.setSize(w, h);

        if (x != Integer.MIN_VALUE && y != Integer.MIN_VALUE && isPositionOnScreen(x, y, w, h)) {
            dialog.setLocation(x, y);
        } else {
            dialog.setLocationRelativeTo(dialog.getParent());
        }
    }

    private static boolean isPositionOnScreen(int x, int y, int w, int h) {
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        GraphicsDevice[] screens = ge.getScreenDevices();
        Rectangle dialogRect = new Rectangle(x, y, w, h);
        for (GraphicsDevice screen : screens) {
            Rectangle screenBounds = screen.getDefaultConfiguration().getBounds();
            if (screenBounds.intersects(dialogRect)) {
                return true;
            }
        }
        return false;
    }

    static void restoreDividerLocation(JSplitPane splitPane, int preferredInputHeight) {
        if (splitPane == null || splitPane.getHeight() <= 50) {
            return;
        }
        int savedInputHeight = PlatformBridge.prefStoreSafe()
                .getInt(PreferenceKeys.MINI_ASSISTANT_INPUT_HEIGHT, -1);
        int inputHeight = inputHeightFor(savedInputHeight, preferredInputHeight);
        int targetDiv = splitPane.getHeight() - inputHeight - splitPane.getDividerSize();
        splitPane.setDividerLocation(Math.max(30, targetDiv));
    }

    /**
     * The input keeps at least the height that shows its overlay hint. Without the floor a
     * tiny persisted value (saved while the dialog was laid out small) reopened the dialog
     * with an input strip a few pixels tall, and a missing value left the divider wherever
     * the first layout put it.
     */
    static int inputHeightFor(int savedInputHeight, int preferredInputHeight) {
        int minimum = Math.max(30, preferredInputHeight);
        return savedInputHeight > 0 ? Math.max(savedInputHeight, minimum) : minimum;
    }

    static void saveBounds(JDialog dialog, JSplitPane splitPane) {
        if (!dialog.isVisible()) return;
        Rectangle bounds = dialog.getBounds();
        if (bounds.width > 0 && bounds.height > 0) {
            PrefStore prefs = PlatformBridge.prefStoreSafe();
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_X, bounds.x);
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_Y, bounds.y);
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_WIDTH, bounds.width);
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_HEIGHT, bounds.height);
            if (splitPane != null && splitPane.getHeight() > 50 && splitPane.getDividerLocation() > 0) {
                int inputHeight = splitPane.getHeight() - splitPane.getDividerLocation() - splitPane.getDividerSize();
                if (inputHeight > 20) {
                    prefs.putInt(PreferenceKeys.MINI_ASSISTANT_INPUT_HEIGHT, inputHeight);
                }
            }
        }
    }
}
