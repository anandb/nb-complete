package github.anandb.netbeans.ui.components.editor;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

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
 * Projects / Files / Favorites popup action: adds the selected file(s) to the
 * assistant's composer attachments. Files inside an open project are attached as
 * project references ({@code resource_link}) that the agent reads via
 * {@code fs/read_text_file}; project-external files travel as embedded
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
        List<FileObject> files = selectedNonFolderFiles(context);
        if (files.isEmpty()) {
            return;
        }
        RP.post(() -> dispatchFiles(files));
    }

    static void dispatchFiles(List<FileObject> files) {
        List<FileObject> projectFiles = new ArrayList<>();
        List<FileObject> externalFiles = new ArrayList<>();
        for (FileObject fo : files) {
            if (FileOwnerQuery.getOwner(fo) == null) {
                externalFiles.add(fo);
            } else {
                projectFiles.add(fo);
            }
        }
        Runnable route = () -> {
            for (FileObject fo : projectFiles) {
                AssistantTarget.showProjectFile(fo);
            }
            for (FileObject fo : externalFiles) {
                AssistantTarget.showExternalFile(fo);
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            route.run();
        } else {
            SwingUtilities.invokeLater(route);
        }
    }

    @Override
    public boolean isEnabled() {
        return !selectedNonFolderFiles(context).isEmpty();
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

    /**
     * Returns all selected non-folder {@link FileObject}s when every selected item
     * is a non-folder file, or an empty list if nothing or any folder is selected.
     */
    static List<FileObject> selectedNonFolderFiles(Lookup context) {
        if (context == null) {
            return List.of();
        }
        Collection<? extends FileObject> rawFiles = context.lookupAll(FileObject.class);
        if (!rawFiles.isEmpty()) {
            List<FileObject> result = new ArrayList<>(rawFiles.size());
            for (FileObject fo : rawFiles) {
                if (fo == null || fo.isFolder()) {
                    return List.of();
                }
                result.add(fo);
            }
            return result;
        }
        Collection<? extends DataObject> dataObjects = context.lookupAll(DataObject.class);
        if (!dataObjects.isEmpty()) {
            List<FileObject> result = new ArrayList<>(dataObjects.size());
            for (DataObject dobj : dataObjects) {
                FileObject fo = dobj != null ? dobj.getPrimaryFile() : null;
                if (fo == null || fo.isFolder()) {
                    return List.of();
                }
                result.add(fo);
            }
            return result;
        }
        return List.of();
    }
}
