package github.anandb.netbeans.ui.components.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.Component;
import java.awt.Container;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

class PermissionResultViewTest {

    @Test
    void snapshotCarriesBaseTextAndRestoredBubbleStillMerges() throws Exception {
        JPanel container = new JPanel();
        PermissionResultView view = new PermissionResultView(container, () -> { });

        view.addPermissionResult("Allowed", true);
        view.addPermissionResult("Allowed", true);
        flushEdt();

        Component wrapper = container.getComponent(0);
        PermissionResultView.PermissionSnapshot snapshot = view.snapshot(wrapper);
        assertNotNull(snapshot);
        assertEquals("Allowed", snapshot.text(), "snapshot text must be the base text, without the count suffix");
        assertEquals(2, snapshot.count());
        assertEquals("Allowed \u00D7" + 2, labelIn(container).getText());

        JPanel restored = new JPanel();
        PermissionResultView restoredView = new PermissionResultView(restored, () -> { });
        SwingUtilities.invokeAndWait(() ->
                restoredView.appendPermissionResultBubble(snapshot.text(), snapshot.allowed(), snapshot.count()));
        assertEquals("Allowed \u00D7" + 2, labelIn(restored).getText());

        restoredView.addPermissionResult("Allowed", true);
        flushEdt();
        assertEquals("Allowed \u00D7" + 3, labelIn(restored).getText(),
                "a restored group must merge with the next same result instead of starting a new bubble");
        assertEquals(2, restored.getComponentCount(), "merged restore adds no second bubble (wrapper + strut only)");
    }

    private static JLabel labelIn(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JLabel label && label.getClientProperty("permission.allowed") != null) {
                return label;
            }
            if (child instanceof Container nested) {
                JLabel found = labelIn(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }
}
