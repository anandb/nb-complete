package github.anandb.netbeans.ui.components.editor;

import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Level;

import javax.swing.AbstractAction;
import javax.swing.Icon;
import javax.swing.JEditorPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.StyledDocument;

import org.openide.awt.ActionID;
import org.openide.awt.StatusDisplayer;
import org.openide.cookies.EditorCookie;
import org.openide.cookies.OpenCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.text.Line;
import org.openide.text.NbDocument;
import org.openide.util.RequestProcessor;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.support.AssistantMessageSaver;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.common.FeatureToolbarButton;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Main-toolbar action that opens {@code scratchpad.txt} inside the configured
 * save directory (creating the directory and file when missing) and scrolls the
 * editor caret to the bottom of the file.
 *
 * <p>Visible on the BeanBot toolbar only while a save directory is configured;
 * follows live changes to {@link PreferenceKeys#MESSAGE_SAVE_DIRECTORY} via
 * {@link FeatureToolbarButton}.</p>
 */
@ActionID(category = "Tools", id = "github.anandb.netbeans.ui.OpenScratchpadAction")
public final class OpenScratchpadAction extends AbstractAction implements Presenter.Toolbar {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = Logger.from(OpenScratchpadAction.class);
    private static final String ICON_FILE = "scratchpad.svg";

    private static final RequestProcessor WORK = new RequestProcessor("beanbot-scratchpad", 1);

    @FunctionalInterface
    interface ScratchpadOpener {
        void openAtBottom(Path file) throws IOException;
    }

    public OpenScratchpadAction() {
        putValue(NAME, UIUtils.msg("CTL_OpenScratchpadAction"));
        putValue(SHORT_DESCRIPTION, UIUtils.msg("CTL_OpenScratchpadAction_Tip"));
        putValue(SMALL_ICON, ThemeManager.getIcon(ICON_FILE, PluginSettings.getToolbarIconSize()));
    }

    @Override
    public boolean isEnabled() {
        return hasSaveDirectory();
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        String directory = PluginSettings.getMessageSaveDirectory();
        if (directory.isBlank()) {
            return;
        }
        WORK.post(() -> openScratchpad(directory, OpenScratchpadAction::openInEditorAtBottom));
    }

    @Override
    public Component getToolbarPresenter() {
        return new ToolbarButton(this);
    }

    /** Main-toolbar button; hidden while no save directory is configured. */
    static final class ToolbarButton extends FeatureToolbarButton {

        private static final long serialVersionUID = 1L;

        ToolbarButton(OpenScratchpadAction action) {
            super(action, PreferenceKeys.MESSAGE_SAVE_DIRECTORY);
            Icon icon = ThemeManager.getIcon(ICON_FILE, PluginSettings.getToolbarIconSize());
            setIcon(icon);
            refreshState();
        }

        @Override
        protected boolean isFeatureEnabled() {
            return hasSaveDirectory();
        }

        @Override
        protected void featureStateChanged(boolean wasEnabled, boolean enabled) {
            String dir = PluginSettings.getMessageSaveDirectory();
            String tip = enabled
                    ? AssistantMessageSaver.scratchpadTooltip(dir)
                    : UIUtils.msg("CTL_OpenScratchpadAction_Tip");
            setToolTipText(tip);
            UIUtils.setAccessible(this, UIUtils.msg("CTL_OpenScratchpadAction"), tip);
        }
    }

    static boolean hasSaveDirectory() {
        String dir = PluginSettings.getMessageSaveDirectory();
        return dir != null && !dir.isBlank();
    }

    /**
     * Resolves {@code directory}, ensures {@code scratchpad.txt} exists, and delegates
     * opening to {@code opener}. Runs off the EDT; reports failures on the status bar.
     */
    static boolean openScratchpad(String directory, ScratchpadOpener opener) {
        if (directory == null || directory.isBlank()) {
            return false;
        }
        Path dir;
        try {
            dir = Path.of(directory);
        } catch (RuntimeException ex) {
            LOG.log(Level.WARNING, "Invalid save directory for scratchpad: {0}", directory, ex);
            reportFailure(ex.getMessage());
            return false;
        }
        try {
            Path file = AssistantMessageSaver.ensureScratchpad(dir);
            opener.openAtBottom(file);
            return true;
        } catch (IOException | RuntimeException ex) {
            LOG.log(Level.WARNING, "Failed to open scratchpad in {0}", dir, ex);
            reportFailure(ex.getMessage());
            return false;
        }
    }

    private static void openInEditorAtBottom(Path file) throws IOException {
        File normalized = FileUtil.normalizeFile(file.toFile());
        FileUtil.refreshFor(normalized);
        FileObject fo = FileUtil.toFileObject(normalized);
        if (fo == null) {
            throw new IOException("FileObject not found for " + normalized.getPath());
        }
        DataObject dobj = DataObject.find(fo);
        EditorCookie editor = dobj.getLookup().lookup(EditorCookie.class);
        if (editor == null) {
            OpenCookie open = dobj.getLookup().lookup(OpenCookie.class);
            if (open != null) {
                SwingUtilities.invokeLater(open::open);
                return;
            }
            throw new IOException("No editor available for " + normalized.getName());
        }

        // Load document off the EDT so large scratchpads never block Swing.
        StyledDocument doc = editor.openDocument();
        int endOffset = doc.getLength();
        int lastLineIndex = Math.max(0, NbDocument.findLineNumber(doc, endOffset));
        int lastColumn = Math.max(0, NbDocument.findLineColumn(doc, endOffset));
        Line targetLine = resolveLine(editor.getLineSet(), lastLineIndex);

        SwingUtilities.invokeLater(() -> {
            if (targetLine != null) {
                targetLine.show(Line.ShowOpenType.OPEN, Line.ShowVisibilityType.FOCUS, lastColumn);
            } else {
                editor.open();
            }
            // Follow up on the next EDT turn after the TopComponent attaches so
            // already-open tabs and newly created panes both scroll to EOF.
            SwingUtilities.invokeLater(() -> scrollOpenedPaneToBottom(editor));
        });
    }

    private static Line resolveLine(Line.Set lineSet, int lineIndex) {
        if (lineSet == null) {
            return null;
        }
        try {
            return lineSet.getCurrent(lineIndex);
        } catch (IndexOutOfBoundsException ex) {
            List<? extends Line> lines = lineSet.getLines();
            return lines.isEmpty() ? null : lines.get(lines.size() - 1);
        }
    }

    private static void scrollOpenedPaneToBottom(EditorCookie editor) {
        JEditorPane[] panes = editor.getOpenedPanes();
        if (panes == null || panes.length == 0 || panes[0] == null) {
            return;
        }
        scrollPaneToBottom(panes[0]);
    }

    /** Moves {@code pane}'s caret to the end of its document and scrolls it into view. */
    static void scrollPaneToBottom(JEditorPane pane) {
        if (pane == null) {
            return;
        }
        Document doc = pane.getDocument();
        int endOffset = doc != null ? doc.getLength() : 0;
        pane.setCaretPosition(endOffset);
        try {
            Rectangle2D rect = pane.modelToView2D(endOffset);
            if (rect != null) {
                pane.scrollRectToVisible(rect.getBounds());
            }
        } catch (BadLocationException ignored) {
            // Caret is already positioned at EOF.
        }
        pane.requestFocusInWindow();
    }

    private static void reportFailure(String detail) {
        String message = UIUtils.msg("STATUS_ScratchpadFailed",
                detail == null || detail.isBlank() ? "unknown error" : detail);
        SwingUtilities.invokeLater(() -> StatusDisplayer.getDefault().setStatusText(message));
    }
}
