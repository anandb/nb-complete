package github.anandb.netbeans.ui.components.assistant;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.List;

import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.netbeans.api.editor.EditorRegistry;
import org.openide.awt.ActionID;
import org.openide.windows.Mode;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

/**
 * Toggles keyboard focus between the assistant composer and the active editor.
 * Registered without a default shortcut; assign one under Tools &gt; Options &gt; Keymap.
 */
@ActionID(category = "Assistant", id = "github.anandb.netbeans.ui.ToggleAssistantFocusAction")
public final class ToggleAssistantFocusAction implements ActionListener {

    @Override
    public void actionPerformed(ActionEvent e) {
        AssistantTopComponent assistant = AssistantTopComponent.findInstance();
        if (assistant == null) {
            return;
        }
        if (assistant.isFocusInside()) {
            focusEditor();
            return;
        }
        if (!assistant.isOpened()) {
            assistant.open();
        }
        assistant.requestActive();
        assistant.focusInput();
    }

    private static void focusEditor() {
        JTextComponent lastEditor = lastLiveEditor();
        Mode editorMode = WindowManager.getDefault().findMode("editor");
        TopComponent selected = editorMode != null ? editorMode.getSelectedTopComponent() : null;
        if (selected != null) {
            selected.requestActive();
        }
        if (lastEditor != null) {
            SwingUtilities.invokeLater(lastEditor::requestFocusInWindow);
        }
    }

    private static JTextComponent lastLiveEditor() {
        JTextComponent last = EditorRegistry.lastFocusedComponent();
        List<? extends JTextComponent> live = EditorRegistry.componentList();
        return last != null && live.contains(last) ? last : null;
    }
}
