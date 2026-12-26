package github.anandb.netbeans.ui.components.editor;

import javax.swing.AbstractAction;
import javax.swing.JMenuItem;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;

import org.openide.util.actions.Presenter;

/**
 * Shared scaffold for popup editor actions that rewrite the selected text (or the
 * whole document when nothing is selected): settings-gated popup presenter and
 * selection resolution/replacement.
 */
public abstract class BaseEditorTextAction extends AbstractAction implements Presenter.Popup {

    /** Whether this action is enabled in settings. */
    protected abstract boolean isActionEnabled();

    /** The popup item shown when {@link #isActionEnabled()}. */
    protected abstract JMenuItem createMenuItem();

    /** The selected text range, or the whole document when nothing is selected. */
    protected record Selection(String text, int start, int end) {}

    @Override
    public final JMenuItem getPopupPresenter() {
        if (!isActionEnabled()) {
            JMenuItem item = new JMenuItem();
            item.setVisible(false);
            return item;
        }
        return createMenuItem();
    }

    /** The selection, or the whole document text when nothing is selected; null when unreadable. */
    protected static Selection selectedTextOrDocument(JTextComponent editor) {
        Document doc = editor.getDocument();
        String selection = editor.getSelectedText();
        int start;
        int end;
        if (selection == null || selection.isEmpty()) {
            start = 0;
            end = doc.getLength();
            try {
                selection = doc.getText(start, end);
            } catch (BadLocationException ex) {
                return null;
            }
        } else {
            start = editor.getSelectionStart();
            end = editor.getSelectionEnd();
        }
        return new Selection(selection, start, end);
    }

    /** Replaces the captured selection range with {@code replacement}. */
    protected static void replaceSelection(JTextComponent editor, Selection selection, String replacement)
            throws BadLocationException {
        Document doc = editor.getDocument();
        doc.remove(selection.start(), selection.end() - selection.start());
        doc.insertString(selection.start(), replacement, null);
    }
}
