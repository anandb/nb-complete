package github.anandb.netbeans.ui.components.composer;

import java.awt.Component;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFileChooser;
import javax.swing.JPopupMenu;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.ImageUtilities;
import org.openide.util.Utilities;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.components.gotofile.GoToFileDialog;

/**
 * Self-contained paperclip attachment control: toolbar button, popup menu
 * (select files, remove attached), file chooser, and paste wiring. Owns its
 * {@link AttachmentManager}; surface-specific status feedback flows through
 * the caller-supplied {@link PasteCallback} so the same control works in any
 * composer host.
 */
// DSL-LEAF: not a controller — builds the paperclip toolbar button + popup menu
// for file attachments. The JFileChooser + AttachmentManager state wiring stays
// imperative; extracted from AttachmentUiHandler.
public final class AttachmentButton {

    @FunctionalInterface
    interface ProjectFilePickerOpener {
        void open(Window owner, GoToFileDialog.FileSelectionBridge bridge);
    }

    private final AttachmentManager attachmentManager;
    private final PasteCallback pasteCallback;
    private final Component parentWindow;
    private final ProjectFilePickerOpener projectFilePickerOpener;
    private final JButton paperclipBtn;
    private ImagePasteTransferHandler transferHandler;
    private JTextComponent boundInputArea;

    /**
     * @param attachmentManager the manager this control owns and mutates
     * @param pasteCallback outcome sink: paste adds, limit reached, errors
     * @param parentWindow window used to anchor the file chooser dialog
     */
    public AttachmentButton(
            AttachmentManager attachmentManager,
            PasteCallback pasteCallback,
            Component parentWindow) {
        this(attachmentManager, pasteCallback, parentWindow,
                (owner, bridge) -> new GoToFileDialog(owner, bridge).setVisible(true));
    }

    AttachmentButton(
            AttachmentManager attachmentManager,
            PasteCallback pasteCallback,
            Component parentWindow,
            ProjectFilePickerOpener projectFilePickerOpener) {
        this.attachmentManager = attachmentManager;
        this.pasteCallback = pasteCallback;
        this.parentWindow = parentWindow;
        this.projectFilePickerOpener = projectFilePickerOpener;

        this.paperclipBtn = UIUtils.createToolbarButton("paperclip.svg",
                UIUtils.msg("HINT_AttachFiles"), null);
        this.paperclipBtn.addActionListener(this::showPaperclipMenu);
        updateTooltip();
    }

    public JButton getButton() {
        return paperclipBtn;
    }

    /** Installs image/file paste and drag-and-drop handling on the given input.
     *  Attachment mutations are owned here (single mutation point); the surface
     *  callback only reacts. */
    public void setupPasteOn(JTextComponent inputArea) {
        this.boundInputArea = inputArea;
        this.transferHandler = new ImagePasteTransferHandler(createPasteBridge());
        inputArea.setTransferHandler(this.transferHandler);
    }

    /**
     * Attaches a batch of local files/folders (for example from right-click
     * Send to Assistant) through the same capped, secret-filtered async pipeline
     * as drag-and-drop. Must be called on the EDT.
     */
    public void attachMixedFiles(List<File> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        ImagePasteTransferHandler handler = this.transferHandler != null
                ? this.transferHandler : new ImagePasteTransferHandler(createPasteBridge());
        handler.dispatchFilesAsync(files, boundInputArea);
    }

    PasteCallback createPasteBridge() {
        return new PasteCallback() {
            @Override
            public boolean canAddAttachment() {
                return attachmentManager.canAdd();
            }

            @Override
            public boolean canAddReference() {
                return attachmentManager.canAddReference();
            }

            @Override
            public int remainingEmbeddedSlots() {
                return attachmentManager.remainingEmbeddedSlots();
            }

            @Override
            public int remainingReferenceSlots() {
                return attachmentManager.remainingReferenceSlots();
            }

            @Override
            public Set<String> existingReferenceUris() {
                return attachmentManager.referenceUris();
            }

            @Override
            public long attachmentEpoch() {
                return attachmentManager.getClearEpoch();
            }

            @Override
            public void onAttachmentAdded(AttachedFile file) {
                if (file.reference()) {
                    if (findReferenceByUri(file.uri()) != null) {
                        return;
                    }
                    if (attachmentManager.add(file)) {
                        updateTooltip();
                        pasteCallback.onAttachmentAdded(file);
                    } else {
                        pasteCallback.onReferenceLimitReached();
                    }
                    return;
                }
                if (attachmentManager.add(file)) {
                    updateTooltip();
                    pasteCallback.onAttachmentAdded(file);
                } else if (file.size() > AttachmentManager.maxAttachmentSize()) {
                    pasteCallback.onAttachmentTooLarge();
                } else {
                    pasteCallback.onAttachmentLimitReached();
                }
            }

            @Override
            public void onBatchPrepared(
                    List<AttachedFile> prepared,
                    boolean refCapExceeded,
                    boolean embeddedCapExceeded,
                    boolean oversizeSeen,
                    String firstError) {
                List<AttachedFile> added = new ArrayList<>();
                boolean hitRefCap = refCapExceeded;
                boolean hitEmbeddedCap = embeddedCapExceeded;
                boolean hitOversize = oversizeSeen;
                for (AttachedFile file : prepared) {
                    if (file.reference()) {
                        if (findReferenceByUri(file.uri()) != null) {
                            continue;
                        }
                        if (attachmentManager.add(file)) {
                            added.add(file);
                        } else {
                            hitRefCap = true;
                        }
                    } else if (attachmentManager.add(file)) {
                        added.add(file);
                    } else if (file.size() > AttachmentManager.maxAttachmentSize()) {
                        hitOversize = true;
                    } else {
                        hitEmbeddedCap = true;
                    }
                }
                if (!added.isEmpty()) {
                    updateTooltip();
                }
                // Emit at most one status notification so a single status bar never
                // clobbers a limit/oversize/error warning with an attach confirmation.
                if (hitOversize) {
                    pasteCallback.onAttachmentTooLarge();
                } else if (hitRefCap) {
                    pasteCallback.onReferenceLimitReached();
                } else if (hitEmbeddedCap) {
                    pasteCallback.onAttachmentLimitReached();
                } else if (firstError != null) {
                    pasteCallback.onError(firstError);
                } else if (!added.isEmpty()) {
                    pasteCallback.onFilesAttached(added);
                }
            }

            @Override
            public void onError(String message) {
                pasteCallback.onError(message);
            }

            @Override
            public void onAttachmentLimitReached() {
                pasteCallback.onAttachmentLimitReached();
            }

            @Override
            public void onReferenceLimitReached() {
                pasteCallback.onReferenceLimitReached();
            }

            @Override
            public void onAttachmentTooLarge() {
                pasteCallback.onAttachmentTooLarge();
            }
        };
    }

    /** Updates the paperclip button tooltip and icon based on attachment count. */
    public void updateTooltip() {
        if (attachmentManager.getAttachments().isEmpty()) {
            paperclipBtn.setToolTipText(UIUtils.msg("HINT_AttachFiles"));
            Icon icon = ThemeManager.getIcon("paperclip.svg", PluginSettings.getToolbarIconSize());
            paperclipBtn.setIcon(icon);
            if (icon != null) {
                paperclipBtn.setDisabledIcon(ImageUtilities.createDisabledIcon(icon));
            }
        } else {
            paperclipBtn.setToolTipText(UIUtils.msg("HINT_FilesAttached", attachmentManager.size()));
            Icon base = ThemeManager.getIcon("paperclip.svg", PluginSettings.getToolbarIconSize());
            Icon icon = new AttachmentBadgeIcon(base, attachmentManager.size());
            paperclipBtn.setIcon(icon);
            if (icon != null) {
                paperclipBtn.setDisabledIcon(ImageUtilities.createDisabledIcon(icon));
            }
        }
    }

    /** Programmatic attach (drag targets, "send file to assistant" actions). Skips
     *  oversize files and honors the count cap, mirroring the chooser path.
     *  Notifies {@link PasteCallback#onFilesAttached} with the files that were
     *  added (they are already in the manager — do not add them again).
     *  @return how many files were actually attached. */
    public int attachFiles(File[] files) {
        if (files == null || files.length == 0) {
            return 0;
        }
        if (!attachmentManager.canAdd()) {
            pasteCallback.onAttachmentLimitReached();
            return 0;
        }
        int before = attachmentManager.size();
        attachmentManager.addFromFiles(files);
        int added = attachmentManager.size() - before;
        if (added > 0) {
            List<AttachedFile> addedFiles = attachmentManager.getAttachments();
            pasteCallback.onFilesAttached(addedFiles.subList(addedFiles.size() - added, addedFiles.size()));
            updateTooltip();
        }
        return added;
    }

    /** Programmatic attach of a single pre-read file (external "send to assistant").
     *  Reference-only files carry no bytes, so the size cap and the embedded count
     *  cap do not apply to them (mirrors {@link AttachmentManager#add}).
     *  Notifies too-large vs limit distinctly, mirroring the chooser path.
     *  @return true when the file was attached. */
    public boolean attachFile(AttachedFile file) {
        if (file.reference()) {
            if (findReferenceByUri(file.uri()) != null) {
                return true;
            }
            if (!attachmentManager.canAddReference()) {
                pasteCallback.onReferenceLimitReached();
                return false;
            }
        } else {
            if (file.size() > AttachmentManager.MAX_ATTACHMENT_SIZE) {
                pasteCallback.onAttachmentTooLarge();
                return false;
            }
            if (!attachmentManager.canAdd()) {
                pasteCallback.onAttachmentLimitReached();
                return false;
            }
        }
        if (!attachmentManager.add(file)) {
            return false;
        }
        updateTooltip();
        pasteCallback.onFilesAttached(List.of(file));
        return true;
    }

    /** Removes one attached file (menu uncheck) and refreshes the badge. */
    public void removeAttachment(AttachedFile file) {
        attachmentManager.remove(file);
        updateTooltip();
    }

    private void showPaperclipMenu(ActionEvent e) {
        JPopupMenu menu = new JPopupMenu();
        menu.add(UIUtils.createMenuItem("BTN_SelectFile", ev -> selectFiles()));
        menu.add(UIUtils.createMenuItem("BTN_ReferenceProjectFile", ev -> selectProjectFiles()));
        List<AttachedFile> embedded = new ArrayList<>();
        List<AttachedFile> references = new ArrayList<>();
        for (AttachedFile af : attachmentManager.getAttachments()) {
            (af.reference() ? references : embedded).add(af);
        }
        if (!embedded.isEmpty()) {
            menu.addSeparator();
            menu.add(menuHeader("LBL_MenuAttachments"));
            for (AttachedFile af : embedded) {
                menu.add(attachmentCheckbox(af));
            }
        }
        if (!references.isEmpty()) {
            menu.addSeparator();
            menu.add(menuHeader("LBL_MenuReferences"));
            for (AttachedFile af : references) {
                menu.add(attachmentCheckbox(af));
            }
        }
        menu.show(paperclipBtn, 0, paperclipBtn.getHeight());
    }

    /** Muted, non-clickable group caption for the attachment menu. */
    private JMenuItem menuHeader(String bundleKey) {
        JMenuItem header = UIUtils.createMenuItem(bundleKey, null);
        header.setEnabled(false);
        return header;
    }

    private JCheckBoxMenuItem attachmentCheckbox(AttachedFile af) {
        JCheckBoxMenuItem cb = new JCheckBoxMenuItem(af.filename(), true);
        cb.addActionListener(ev -> {
            if (!cb.isSelected()) {
                removeAttachment(af);
            }
        });
        return cb;
    }

    /** Opens the project file picker (Go To File reuse); selected files are
     *  synced live as reference-only attachments so the user can keep adding
     *  and removing files across multiple search patterns. */
    public void selectProjectFiles() {
        Window owner = parentWindow instanceof Window w
                ? w : (parentWindow != null ? SwingUtilities.getWindowAncestor(parentWindow) : null);
        projectFilePickerOpener.open(owner, referenceBridge());
    }

    /** Live bridge connecting {@link GoToFileDialog} picker clicks to {@link AttachmentManager}. */
    GoToFileDialog.FileSelectionBridge referenceBridge() {
        return new GoToFileDialog.FileSelectionBridge() {
            @Override
            public boolean isSelected(FileObject file) {
                return findReference(file) != null;
            }

            @Override
            public boolean select(FileObject file) {
                if (file == null) {
                    return false;
                }
                if (findReference(file) != null) {
                    return true;
                }
                File local = FileUtil.toFile(file);
                if (local == null) {
                    return false;
                }
                AttachedFile ref = AttachedFile.reference(local);
                if (!attachmentManager.add(ref)) {
                    pasteCallback.onReferenceLimitReached();
                    return false;
                }
                updateTooltip();
                pasteCallback.onFilesAttached(List.of(ref));
                return true;
            }

            @Override
            public boolean deselect(FileObject file) {
                AttachedFile existing = findReference(file);
                if (existing == null) {
                    return false;
                }
                boolean removed = attachmentManager.remove(existing);
                if (removed) {
                    updateTooltip();
                }
                return removed;
            }

            @Override
            public int selectedCount() {
                int count = 0;
                for (AttachedFile af : attachmentManager.getAttachments()) {
                    if (af.reference()) {
                        count++;
                    }
                }
                return count;
            }
        };
    }

    private AttachedFile findReference(FileObject fo) {
        if (fo == null || attachmentManager.size() == 0) {
            return null;
        }
        File local = FileUtil.toFile(fo);
        if (local == null) {
            return null;
        }
        return findReferenceByUri(Utilities.toURI(local).toString());
    }

    private AttachedFile findReferenceByUri(String uri) {
        if (uri == null || attachmentManager.size() == 0) {
            return null;
        }
        for (AttachedFile af : attachmentManager.getAttachments()) {
            if (af.reference() && uri.equals(af.uri())) {
                return af;
            }
        }
        return null;
    }

    private void selectFiles() {
        if (!attachmentManager.canAdd()) {
            pasteCallback.onAttachmentLimitReached();
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setMultiSelectionEnabled(true);
        if (fc.showOpenDialog(parentWindow) == JFileChooser.APPROVE_OPTION) {
            attachFiles(fc.getSelectedFiles());
        }
    }
}
