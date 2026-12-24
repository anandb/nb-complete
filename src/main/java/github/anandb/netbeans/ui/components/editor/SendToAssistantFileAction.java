package github.anandb.netbeans.ui.components.editor;

import java.awt.event.ActionEvent;
import java.util.Collection;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;

import org.netbeans.api.project.FileOwnerQuery;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionReferences;
import org.openide.awt.ActionRegistration;
import org.openide.awt.Actions;
import org.openide.filesystems.FileObject;
import org.openide.loaders.DataObject;
import org.openide.util.ContextAwareAction;
import org.openide.util.Lookup;
import org.openide.util.RequestProcessor;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Projects / Files popup action: sends the selected file to the assistant input.
 * Files inside an open project travel as a path reference the agent can
 * read via {@code fs/read_text_file}; project-external files travel as embedded
 * attachments (the client reads the bytes), because the path guard rejects
 * external reads.
 *
 * <p>Implements {@link Presenter.Popup} without {@link Presenter.Menu} so
 * {@code ToolsAction} renders it only in right-click {@code Tools} popups; the
 * top-level {@code Tools -> Send to Assistant} menu bar item is owned by
 * {@link SendToAssistantMenuAction} instead.
 */
@ActionID(category = "Edit", id = "github.anandb.netbeans.ui.SendToAssistantFileAction")
@ActionRegistration(displayName = "#CTL_SendToAssistantAction", lazy = false)
@ActionReferences({
    @ActionReference(path = "Projects/Actions", position = 200),
    @ActionReference(path = "UI/ToolActions/Files", position = 2057)
})
public final class SendToAssistantFileAction extends AbstractAction
        implements ContextAwareAction, Presenter.Popup {

    private static final long serialVersionUID = 1L;
    private static final RequestProcessor RP = new RequestProcessor("SendToAssistantFile", 1);

    private final transient Lookup context;

    public SendToAssistantFileAction() {
        this(null);
    }

    private SendToAssistantFileAction(Lookup context) {
        this.context = context;
        putValue(NAME, UIUtils.msg("CTL_SendToAssistantAction"));
        putValue(SMALL_ICON, ThemeManager.getIcon("send-to-assistant.svg", 16));
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        FileObject fo = singleNonFolderFile(context);
        if (fo == null) {
            return;
        }
        RP.post(() -> {
            boolean external = FileOwnerQuery.getOwner(fo) == null;
            SwingUtilities.invokeLater(() -> {
                if (external) {
                    AssistantTarget.showExternalFile(fo);
                } else {
                    AssistantTarget.showWithText(fo.getPath());
                }
            });
        });
    }

    @Override
    public boolean isEnabled() {
        return singleNonFolderFile(context) != null;
    }

    @Override
    public Action createContextAwareInstance(Lookup actionContext) {
        return new SendToAssistantFileAction(actionContext);
    }

    @Override
    public JMenuItem getPopupPresenter() {
        JMenuItem item = new JMenuItem();
        Actions.connect(item, this, true);
        return item;
    }

    /** Returns the selected non-folder {@link FileObject} when exactly one file is selected. */
    static FileObject singleNonFolderFile(Lookup context) {
        if (context == null) {
            return null;
        }
        Collection<? extends FileObject> files = context.lookupAll(FileObject.class);
        if (files.size() == 1) {
            FileObject fo = files.iterator().next();
            return (fo != null && !fo.isFolder()) ? fo : null;
        }
        if (files.isEmpty()) {
            Collection<? extends DataObject> dataObjects = context.lookupAll(DataObject.class);
            if (dataObjects.size() == 1) {
                DataObject dobj = dataObjects.iterator().next();
                FileObject fo = dobj != null ? dobj.getPrimaryFile() : null;
                return (fo != null && !fo.isFolder()) ? fo : null;
            }
        }
        return null;
    }
}
