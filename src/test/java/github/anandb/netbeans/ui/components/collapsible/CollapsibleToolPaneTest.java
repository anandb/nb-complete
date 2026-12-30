package github.anandb.netbeans.ui.components.collapsible;




import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import java.awt.Color;
import java.awt.Container;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import github.anandb.netbeans.support.PluginSettings;

class CollapsibleToolPaneTest {

    @Test
    void testToolPane() {
        UIManager.put("Panel.background", Color.BLACK);
        UIManager.put("Label.foreground", Color.WHITE);
        UIManager.put("ComboBox.selectionBackground", Color.YELLOW);

        CollapsibleToolPane pane = new CollapsibleToolPane("TOOL: run_command", "ls -la", true);
        assertEquals("run_command", pane.headerLabel.getText());
        assertTrue(pane.isExpanded());
    }

    @Test
    void testThinkingPane() {
        UIManager.put("Panel.background", Color.BLACK);
        UIManager.put("Label.foreground", Color.WHITE);
        UIManager.put("ComboBox.selectionBackground", Color.YELLOW);

        CollapsibleToolPane pane = new CollapsibleToolPane("THINKING", "Searching...", true);
        assertEquals("Thinking", pane.headerLabel.getText());
    }

    @Test
    void parameterToggleSurvivesReparenting() throws Exception {
        // Adopting a pane into a composite bubble removes and re-adds it, which
        // fires removeNotify/addNotify. The parameter must still toggle.
        CollapsibleToolPane pane = new CollapsibleToolPane("edit Foo.java", false);
        JPanel host = new JPanel(null);
        host.setSize(600, 200);
        host.add(pane);
        assertNotNull(pane.getParamLabel(), "a titled parameter creates the label");
        int before = pane.getParamLabel().getMouseListeners().length;

        SwingUtilities.invokeAndWait(() -> {
            pane.removeNotify();
            pane.addNotify();
        });

        assertEquals(before, pane.getParamLabel().getMouseListeners().length,
                "reparenting must re-arm the parameter toggle exactly once");
        boolean expanded = pane.isExpanded();
        SwingUtilities.invokeAndWait(() -> pane.getParamLabel().dispatchEvent(
                new MouseEvent(pane.getParamLabel(),
                        MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                        0, 1, 1, 1, false)));
        assertEquals(!expanded, pane.isExpanded(), "clicking the parameter still toggles");
    }

    @Test
    void headerShowsSaveBeforeCopyAndDisabledWithoutDirectory() {
        String previous = PluginSettings.getMessageSaveDirectory();
        try {
            PluginSettings.setMessageSaveDirectory("");
            CollapsibleToolPane pane = new CollapsibleToolPane("TOOL: run_command", "ls", true);
            assertNotNull(pane.saveButton, "tool pane header offers save");
            assertFalse(pane.saveButton.isEnabled(), "save is disabled until a directory is set");
            assertTrue(pane.saveButton.getToolTipText().contains("Settings -> Core Service -> Assistant"),
                    "tooltip names the setting: " + pane.saveButton.getToolTipText());
            Container row = pane.saveButton.getParent();
            assertSame(pane.saveButton, row.getComponent(0),
                    "save comes first");
            assertSame(pane.copyButton, row.getComponent(1),
                    "copy follows save");
        } finally {
            PluginSettings.setMessageSaveDirectory(previous);
        }
    }

    @Test
    void activityPaneHeaderOffersSave() {
        String previous = PluginSettings.getMessageSaveDirectory();
        try {
            PluginSettings.setMessageSaveDirectory("");
            CollapsibleActivityPane pane = new CollapsibleActivityPane("THINKING", "step", true);
            assertNotNull(pane.saveButton, "thought/activity pane header offers save");
        } finally {
            PluginSettings.setMessageSaveDirectory(previous);
        }
    }

    @Test
    void codePaneHeaderKeepsCopyOnly() {
        CollapsibleCodePane pane = new CollapsibleCodePane("java", "int x = 1;", true);
        assertNull(pane.saveButton, "code panes keep copy only");
    }
}
