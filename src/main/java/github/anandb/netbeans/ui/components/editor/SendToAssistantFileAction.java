package github.anandb.netbeans.ui.components.editor;

import java.awt.event.ActionEvent;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;

import org.netbeans.api.project.Project;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionReferences;
import org.openide.awt.ActionRegistration;
import org.openide.awt.Actions;
import org.openide.awt.StatusDisplayer;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.util.ContextAwareAction;
import org.openide.util.Lookup;
import org.openide.util.RequestProcessor;
import org.openide.util.actions.Presenter;

import github.anandb.netbeans.support.SecretPaths;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.components.composer.AttachmentManager;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Projects / Files / Favorites popup action: adds the selected file(s) or package
 * folder contents to the assistant's composer attachments. Open-project files are
 * attached as project references ({@code resource_link}) that the agent reads via
 * {@code fs/read_text_file}; external files travel as embedded attachments.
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

    /** Cap expanded batch size so large folders never trigger unbounded filesystem work. */
    private static final int MAX_EXPANDED_BATCH = AttachmentManager.MAX_REFERENCES + 1;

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
        List<FileObject> targets = selectedTargets(context);
        if (targets.isEmpty()) {
            return;
        }
        RP.post(() -> dispatchFiles(expandToFiles(targets)));
    }

    /**
     * Expands selected local files and folders into unique normalized regular {@link File}s:
     * invalid and non-local archive entries (such as JAR contents) are skipped, folders
     * expand to their direct non-hidden, non-secret regular children in sorted filename
     * order, and the total batch is bounded to {@link AttachmentManager#MAX_REFERENCES} + 1.
     * Must be called off the EDT.
     */
    static List<File> expandToFiles(List<FileObject> targets) {
        if (targets == null || targets.isEmpty()) {
            return List.of();
        }
        Set<Path> seen = new LinkedHashSet<>();
        List<File> expanded = new ArrayList<>();
        for (FileObject target : targets) {
            if (expanded.size() >= MAX_EXPANDED_BATCH) {
                break;
            }
            if (target == null || !target.isValid()) {
                continue;
            }
            File localTarget = FileUtil.toFile(target);
            if (localTarget == null) {
                continue; // skip non-local archive / virtual FS entries (e.g., JARs)
            }
            if (!target.isFolder()) {
                if (localTarget.isFile()) {
                    addUnique(localTarget, seen, expanded);
                }
                continue;
            }
            FileObject[] children = target.getChildren();
            if (children == null) {
                continue;
            }
            Arrays.sort(children, Comparator.comparing(FileObject::getNameExt));
            for (FileObject child : children) {
                if (expanded.size() >= MAX_EXPANDED_BATCH) {
                    break;
                }
                if (child == null || !child.isValid() || child.isFolder()
                        || child.getNameExt().startsWith(".")) {
                    continue;
                }
                File localChild = FileUtil.toFile(child);
                if (localChild != null && localChild.isFile()
                        && !localChild.isHidden() && !SecretPaths.isSecret(localChild.getPath())) {
                    addUnique(localChild, seen, expanded);
                }
            }
        }
        return expanded;
    }

    private static void addUnique(File file, Set<Path> seen, List<File> out) {
        File normalized = FileUtil.normalizeFile(file);
        Path key = normalized.toPath().toAbsolutePath().normalize();
        if (seen.add(key)) {
            out.add(normalized);
        }
    }

    static void dispatchFiles(List<File> files) {
        if (files == null || files.isEmpty()) {
            String message = UIUtils.msg("STATUS_NoAttachableFiles");
            Runnable report = () -> StatusDisplayer.getDefault().setStatusText(message);
            if (SwingUtilities.isEventDispatchThread()) {
                report.run();
            } else {
                SwingUtilities.invokeLater(report);
            }
            return;
        }
        Runnable route = () -> AssistantTarget.attachFiles(files);
        if (SwingUtilities.isEventDispatchThread()) {
            route.run();
        } else {
            SwingUtilities.invokeLater(route);
        }
    }

    @Override
    public boolean isEnabled() {
        return !selectedTargets(context).isEmpty();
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
     * Returns selected file or subfolder {@link FileObject}s for the popup context,
     * merging {@link FileObject} and {@link DataObject} entries and excluding
     * {@link Project} root nodes. Pure Lookup inspection with no filesystem I/O.
     */
    static List<FileObject> selectedTargets(Lookup context) {
        if (context == null || context.lookup(Project.class) != null) {
            return List.of();
        }
        Set<FileObject> merged = new LinkedHashSet<>();
        for (FileObject fo : context.lookupAll(FileObject.class)) {
            if (fo != null && fo.isValid()) {
                merged.add(fo);
            }
        }
        for (DataObject dobj : context.lookupAll(DataObject.class)) {
            FileObject fo = dobj != null ? dobj.getPrimaryFile() : null;
            if (fo != null && fo.isValid()) {
                merged.add(fo);
            }
        }
        return new ArrayList<>(merged);
    }
}
