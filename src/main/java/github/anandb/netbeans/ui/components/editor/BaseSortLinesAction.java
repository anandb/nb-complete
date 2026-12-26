package github.anandb.netbeans.ui.components.editor;

import java.awt.event.ActionEvent;
import java.util.Arrays;
import java.util.Comparator;
import javax.swing.JMenuItem;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import org.netbeans.api.editor.EditorRegistry;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.common.UIUtils;

public abstract class BaseSortLinesAction extends BaseEditorTextAction {

    protected abstract Comparator<String> getComparator();

    protected abstract String getDisplayName();

    @Override
    protected boolean isActionEnabled() {
        return PluginSettings.isSortLinesEnabled();
    }

    @Override
    protected JMenuItem createMenuItem() {
        return UIUtils.createMenuItemWithText(getDisplayName(), this);
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (!PluginSettings.isSortLinesEnabled()) return;
        JTextComponent editor = EditorRegistry.lastFocusedComponent();
        if (editor == null) {
            return;
        }

        Selection selection = selectedTextOrDocument(editor);
        if (selection == null) {
            return;
        }

        String[] lines = selection.text().split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            lines[i] = lines[i].stripLeading();
        }

        Comparator<String> comp = getComparator();
        if (comp != null) {
            Arrays.sort(lines, comp);
        } else {
            Arrays.sort(lines);
        }

        String sorted = String.join("\n", lines);

        try {
            replaceSelection(editor, selection, sorted);
        } catch (BadLocationException ex) {
            // not expected
        }
    }
}
