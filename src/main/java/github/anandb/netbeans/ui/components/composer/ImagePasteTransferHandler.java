package github.anandb.netbeans.ui.components.composer;

import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.netbeans.api.project.Project;
import org.netbeans.spi.editor.hints.ErrorDescription;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.nodes.Node;
import org.openide.nodes.NodeTransfer;
import org.openide.text.PositionBounds;
import org.openide.util.Utilities;
import org.openide.util.datatransfer.ExTransferable;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.support.ImagePasteIoProcessor;
import github.anandb.netbeans.support.SecretPaths;
import github.anandb.netbeans.support.TempImageDir;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;

// DSL-CONTROLLER: not a view — image/file paste and drag-and-drop background I/O
// plus EDT bridge to AttachmentManager. Stays imperative; the input area + preview
// components it touches are bound by InputAreaSpec.
public class ImagePasteTransferHandler extends TransferHandler {

    private static final int WAYLAND_CLIPBOARD_ATTEMPTS = 3;
    private static final long WAYLAND_CLIPBOARD_RETRY_DELAY_MS = 500;
    private static final String NODE_DND_SUBTYPE = "x-java-openide-nodednd";
    private static final long serialVersionUID = 1L;

    private final transient PasteCallback callback;
    private final transient Consumer<Runnable> asyncRunner;
    private final transient Predicate<File> projectFileCheck;
    private final transient Supplier<String> sessionIdSupplier;

    /** Tracks intra-component text drag range so MOVE drops delete the exact original span. */
    private transient JTextComponent dragSource;
    private int dragStart = -1;
    private int dragEnd = -1;

    private record DeliveryToken(long epoch, String sessionId) {
    }

    private record CapacitySnapshot(
            int remainingRefs,
            int remainingEmbedded,
            Set<String> existingRefUris,
            DeliveryToken token) {
    }

    public ImagePasteTransferHandler(PasteCallback callback) {
        this(callback,
                r -> ImagePasteIoProcessor.get().post(r),
                PlatformBridge::isInOpenProject,
                ImagePasteTransferHandler::currentSessionId);
    }

    ImagePasteTransferHandler(
            PasteCallback callback,
            Consumer<Runnable> asyncRunner,
            Predicate<File> projectFileCheck) {
        this(callback, asyncRunner, projectFileCheck, () -> null);
    }

    ImagePasteTransferHandler(
            PasteCallback callback,
            Consumer<Runnable> asyncRunner,
            Predicate<File> projectFileCheck,
            Supplier<String> sessionIdSupplier) {
        this.callback = callback;
        this.asyncRunner = asyncRunner;
        this.projectFileCheck = projectFileCheck;
        this.sessionIdSupplier = sessionIdSupplier;
    }

    @Override
    public int getSourceActions(JComponent c) {
        return COPY_OR_MOVE;
    }

    @Override
    protected Transferable createTransferable(JComponent c) {
        if (c instanceof JTextComponent tc) {
            String text = tc.getSelectedText();
            if (text != null) {
                dragSource = tc;
                dragStart = tc.getSelectionStart();
                dragEnd = tc.getSelectionEnd();
                return new StringSelection(text);
            }
        }
        return null;
    }

    @Override
    protected void exportDone(JComponent source, Transferable data, int action) {
        try {
            if (source instanceof JTextComponent tc && action == MOVE && data != null) {
                if (source == dragSource && dragStart >= 0 && dragEnd > dragStart
                        && dragEnd <= tc.getDocument().getLength()) {
                    try {
                        tc.getDocument().remove(dragStart, dragEnd - dragStart);
                    } catch (BadLocationException ignored) {
                        // Original range already invalidated.
                    }
                } else if (source != dragSource) {
                    tc.replaceSelection("");
                }
            }
        } finally {
            clearDragState();
        }
    }

    private void clearDragState() {
        dragSource = null;
        dragStart = -1;
        dragEnd = -1;
    }

    @Override
    public boolean canImport(TransferSupport support) {
        if (!isTargetWritable(support.getComponent())) {
            return false;
        }
        if (support.isDataFlavorSupported(DataFlavor.imageFlavor)
                || support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                || hasNodeTransferFlavor(support)) {
            if (support.isDrop()) {
                if ((support.getSourceDropActions() & COPY) == 0) {
                    return false;
                }
                support.setDropAction(COPY);
            }
            return true;
        }
        return support.isDataFlavorSupported(DataFlavor.stringFlavor) || super.canImport(support);
    }

    @Override
    public boolean importData(TransferSupport support) {
        if (!(support.getComponent() instanceof JTextComponent tc)
                || !tc.isEnabled() || !tc.isEditable()) {
            return false;
        }
        Transferable transferable = support.getTransferable();
        boolean hasImage = support.isDataFlavorSupported(DataFlavor.imageFlavor);
        boolean hasFileList = support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        boolean hasNodeTransfer = hasNodeTransferFlavor(support);

        try {
            if (hasNodeTransfer) {
                List<File> nodeFiles = extractNodeFiles(transferable, support.isDrop());
                if (!nodeFiles.isEmpty()) {
                    dispatchFilesAsync(nodeFiles, tc);
                    return true;
                }
                // Non-file nodes (e.g. Inspector problems) carry no FileObject:
                // convert them to text, mirroring the Inspector Copy action.
                String nodeText = extractNodeText(transferable, support.isDrop());
                if (!nodeText.isBlank()) {
                    if (support.isDrop()) {
                        return insertDroppedText(tc, support, nodeText);
                    }
                    tc.replaceSelection(nodeText);
                    return true;
                }
                if (!hasFileList && !hasImage) {
                    return false;
                }
            }

            if (hasFileList) {
                @SuppressWarnings("unchecked")
                List<File> files = (List<File>) transferable.getTransferData(DataFlavor.javaFileListFlavor);
                if (files != null && !files.isEmpty()) {
                    dispatchFilesAsync(new ArrayList<>(files), tc);
                    return true;
                }
                if (!hasImage) {
                    return false;
                }
            }

            if (hasImage) {
                if (callback != null && !callback.canAddAttachment()) {
                    callback.onAttachmentLimitReached();
                    return false;
                }
                Image image = (Image) transferable.getTransferData(DataFlavor.imageFlavor);
                if (image != null) {
                    // Capture target directory and session token on EDT before async work.
                    Path targetDir = TempImageDir.path();
                    DeliveryToken token = captureToken();
                    asyncRunner.accept(() -> processImageAsync(image, targetDir, token, tc));
                    return true;
                }
            }
        } catch (UnsupportedFlavorException | IOException e) {
            reportError(UIUtils.msg("ERR_ReadClipboard", ExceptionUtils.getMessage(e)));
            return false;
        }

        // Fallback: text paste/drop on EDT
        if (support.isDataFlavorSupported(DataFlavor.stringFlavor)) {
            try {
                String text = (String) transferable.getTransferData(DataFlavor.stringFlavor);
                if (text == null) {
                    text = "";
                }
                if (support.isDrop()) {
                    return insertDroppedText(tc, support, text);
                }
                tc.replaceSelection(text);
                return true;
            } catch (UnsupportedFlavorException | IOException e) {
                // text not available, continue
            }
        }

        // Wayland fallback: AWT imageFlavor broken, read via wl-paste CLI.
        // Both wl-paste probes call Process.waitFor(), so they MUST run off the
        // EDT to avoid blocking the UI for hundreds of ms. Optimistically return
        // true (matching the image/file async paths) and report via the callback.
        if (!support.isDrop() && isWayland() && callback != null && callback.canAddAttachment()) {
            Path targetDir = TempImageDir.path();
            DeliveryToken token = captureToken();
            asyncRunner.accept(() -> processWaylandClipboardAsync(targetDir, token, tc));
            return true;
        }
        return false;
    }

    /**
     * Dispatches a batch of local files/folders (from drag-and-drop or right-click
     * Send to Assistant) through the shared capped, secret-filtered async pipeline.
     * Must be called on the EDT.
     */
    void dispatchFilesAsync(List<File> files, JTextComponent targetComponent) {
        if (files == null || files.isEmpty()) {
            return;
        }
        CapacitySnapshot snapshot = captureCapacitySnapshot();
        List<File> copy = new ArrayList<>(files);
        asyncRunner.accept(() -> processFilesAsync(copy, snapshot, targetComponent));
    }

    private boolean insertDroppedText(JTextComponent tc, TransferSupport support, String text) {
        int docLen = tc.getDocument().getLength();
        int dropIndex = tc.getCaretPosition();
        DropLocation loc = support.getDropLocation();
        if (loc instanceof JTextComponent.DropLocation textLoc && textLoc.getIndex() >= 0) {
            dropIndex = Math.min(textLoc.getIndex(), docLen);
        }
        if (tc == dragSource && dragStart >= 0 && dragEnd >= dragStart
                && dropIndex >= dragStart && dropIndex <= dragEnd) {
            clearDragState();
            return false;
        }
        try {
            tc.getDocument().insertString(dropIndex, text, null);
            if (tc == dragSource && dragStart >= 0 && dropIndex < dragStart) {
                dragStart += text.length();
                dragEnd += text.length();
            }
            tc.setCaretPosition(Math.min(dropIndex + text.length(), tc.getDocument().getLength()));
            return true;
        } catch (BadLocationException ex) {
            return false;
        }
    }

    private static boolean isTargetWritable(Component component) {
        return component instanceof JTextComponent tc && tc.isEnabled() && tc.isEditable();
    }

    static boolean hasNodeTransferFlavor(TransferSupport support) {
        if (support.isDataFlavorSupported(ExTransferable.multiFlavor)) {
            return true;
        }
        for (DataFlavor flavor : support.getDataFlavors()) {
            if ("application".equals(flavor.getPrimaryType())
                    && NODE_DND_SUBTYPE.equals(flavor.getSubType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Extracts local {@link File}s (files or package/subfolders) from a NetBeans
     * {@link NodeTransfer} payload, excluding {@link Project} root nodes.
     */
    static List<File> extractNodeFiles(Transferable transferable, boolean isDrop) {
        Node[] nodes = extractNodes(transferable, isDrop);
        if (nodes.length == 0) {
            return List.of();
        }
        List<File> files = new ArrayList<>(nodes.length);
        for (Node node : nodes) {
            if (node == null || node.getLookup().lookup(Project.class) != null) {
                continue;
            }
            FileObject fo = node.getLookup().lookup(FileObject.class);
            if (fo == null) {
                DataObject dobj = node.getLookup().lookup(DataObject.class);
                if (dobj != null) {
                    fo = dobj.getPrimaryFile();
                }
            }
            if (fo != null && fo.isValid()) {
                File local = FileUtil.toFile(fo);
                if (local != null) {
                    files.add(local);
                }
            }
        }
        return files;
    }

    private static Node[] extractNodes(Transferable transferable, boolean isDrop) {
        if (transferable == null) {
            return new Node[0];
        }
        Node[] nodes = isDrop
                ? NodeTransfer.nodes(transferable, NodeTransfer.DND_COPY_OR_MOVE)
                : NodeTransfer.nodes(transferable, NodeTransfer.CLIPBOARD_COPY | NodeTransfer.CLIPBOARD_CUT);
        if (nodes == null || nodes.length == 0) {
            nodes = NodeTransfer.nodes(transferable, NodeTransfer.COPY | NodeTransfer.MOVE);
        }
        return nodes == null ? new Node[0] : nodes;
    }

    /**
     * Converts dropped/pasted nodes to text: Inspector problems as
     * {@code file:line: description} (same format as the Inspector Copy
     * action), other subtrees as leaf display names. Project roots and
     * blank results yield no text.
     */
    static String extractNodeText(Transferable transferable, boolean isDrop) {
        StringBuilder sb = new StringBuilder();
        for (Node node : extractNodes(transferable, isDrop)) {
            appendNodeText(node, sb);
        }
        return sb.toString().stripTrailing();
    }

    private static void appendNodeText(Node node, StringBuilder sb) {
        if (node == null || node.getLookup().lookup(Project.class) != null) {
            return;
        }
        ErrorDescription problem = node.getLookup().lookup(ErrorDescription.class);
        if (problem != null) {
            String file = problem.getFile() != null ? FileUtil.getFileDisplayName(problem.getFile()) : "";
            String line = "";
            try {
                PositionBounds range = problem.getRange();
                if (range != null && range.getBegin() != null) {
                    line = Integer.toString(range.getBegin().getLine() + 1);
                }
            } catch (IOException ex) {
                // Line omitted when the problem range is no longer readable.
            }
            String desc = problem.getDescription();
            if (desc != null) {
                sb.append(file).append(':').append(line).append(": ").append(desc).append('\n');
            }
            return;
        }
        Node[] children = node.getChildren().getNodes(true);
        if (children.length == 0) {
            String name = node.getDisplayName();
            if (name != null && !name.isBlank()) {
                sb.append(name).append('\n');
            }
            return;
        }
        for (Node child : children) {
            appendNodeText(child, sb);
        }
    }

    /**
     * Expands {@code rawFiles} into unique, normalized, existing regular files:
     * directories expand to their direct non-hidden, non-secret regular children
     * in sorted filename order.
     */
    static List<File> expandDroppedFiles(List<File> rawFiles) {
        if (rawFiles == null || rawFiles.isEmpty()) {
            return List.of();
        }
        Set<Path> seen = new LinkedHashSet<>();
        List<File> expanded = new ArrayList<>();
        for (File candidate : rawFiles) {
            if (candidate == null || !candidate.exists()) {
                continue;
            }
            if (candidate.isDirectory()) {
                File[] children = candidate.listFiles();
                if (children == null) {
                    continue;
                }
                Arrays.sort(children, Comparator.comparing(File::getName));
                for (File child : children) {
                    if (child != null && child.isFile() && !child.getName().startsWith(".")
                            && !child.isHidden() && !SecretPaths.isSecret(child.getPath())) {
                        UIUtils.addUniqueFile(child, seen, expanded);
                    }
                }
            } else if (candidate.isFile()) {
                UIUtils.addUniqueFile(candidate, seen, expanded);
            }
        }
        return expanded;
    }

    private static String currentSessionId() {
        SessionControl session = PlatformBridge.sessionControl();
        return session != null ? session.getCurrentSessionId() : null;
    }

    private DeliveryToken captureToken() {
        long epoch = callback != null ? callback.attachmentEpoch() : 0L;
        return new DeliveryToken(epoch, sessionIdSupplier.get());
    }

    private CapacitySnapshot captureCapacitySnapshot() {
        int remainingRefs = callback != null
                ? callback.remainingReferenceSlots() : AttachmentManager.MAX_REFERENCES;
        int remainingEmbedded = callback != null
                ? callback.remainingEmbeddedSlots() : AttachmentManager.MAX_ATTACHMENTS;
        Set<String> existingUris = callback != null
                ? new LinkedHashSet<>(callback.existingReferenceUris()) : Set.of();
        return new CapacitySnapshot(remainingRefs, remainingEmbedded, existingUris, captureToken());
    }

    private boolean isDeliveryValid(DeliveryToken token, JTextComponent targetComponent) {
        if (callback == null) {
            return false;
        }
        if (callback.attachmentEpoch() != token.epoch()) {
            return false;
        }
        if (!Objects.equals(sessionIdSupplier.get(), token.sessionId())) {
            return false;
        }
        return targetComponent == null || (targetComponent.isEnabled() && targetComponent.isEditable());
    }

    private void processImageAsync(Image image, Path targetDir, DeliveryToken token, JTextComponent tc) {
        try {
            AttachedFile attachedFile = createAttachedFileFromImage(image, targetDir);
            if (attachedFile != null) {
                deliverOnEdt(() -> {
                    if (isDeliveryValid(token, tc)) {
                        callback.onAttachmentAdded(attachedFile);
                    }
                });
            }
        } catch (Exception e) {
            reportError(UIUtils.msg("ERR_SavePastedImage", ExceptionUtils.getMessage(e)));
        }
    }

    /**
     * Classifies each dropped/sent file off the EDT: files inside an open project
     * become lightweight project references without copying to {@link TempImageDir};
     * external files are read directly within {@link AttachmentManager#maxAttachmentSize()}
     * only while embedded slots remain.
     */
    private void processFilesAsync(
            List<File> rawFiles, CapacitySnapshot snapshot, JTextComponent targetComponent) {
        List<File> files = expandDroppedFiles(rawFiles);
        if (files.isEmpty()) {
            deliverOnEdt(() -> {
                if (isDeliveryValid(snapshot.token(), targetComponent)) {
                    callback.onError(UIUtils.msg("STATUS_NoAttachableFiles"));
                }
            });
            return;
        }

        long maxEmbeddedSize = AttachmentManager.maxAttachmentSize();
        Set<String> seenRefUris = new LinkedHashSet<>(snapshot.existingRefUris());
        List<AttachedFile> prepared = new ArrayList<>();
        int preparedRefs = 0;
        int preparedEmbedded = 0;
        boolean refCapExceeded = false;
        boolean embeddedCapExceeded = false;
        boolean oversizeSeen = false;
        String firstError = null;

        for (File file : files) {
            boolean inProject = projectFileCheck.test(file);
            if (inProject) {
                String uri = Utilities.toURI(file).toString();
                if (!seenRefUris.add(uri)) {
                    continue; // already attached — skip without counting against cap
                }
                if (preparedRefs >= snapshot.remainingRefs()) {
                    refCapExceeded = true;
                    continue;
                }
                prepared.add(AttachedFile.reference(file));
                preparedRefs++;
            } else {
                if (preparedEmbedded >= snapshot.remainingEmbedded()) {
                    embeddedCapExceeded = true;
                    continue;
                }
                if (file.length() > maxEmbeddedSize) {
                    oversizeSeen = true;
                    continue;
                }
                try {
                    prepared.add(AttachedFile.readEmbedded(file, maxEmbeddedSize));
                    preparedEmbedded++;
                } catch (AttachedFile.FileTooLargeException ex) {
                    oversizeSeen = true;
                } catch (IOException ex) {
                    if (firstError == null) {
                        firstError = UIUtils.msg("ERR_ProcessPastedFile", ExceptionUtils.getMessage(ex));
                    }
                }
            }
        }

        final boolean reportRefCap = refCapExceeded;
        final boolean reportEmbeddedCap = embeddedCapExceeded;
        final boolean reportOversize = oversizeSeen;
        final String error = firstError;
        deliverOnEdt(() -> {
            if (!isDeliveryValid(snapshot.token(), targetComponent)) {
                return;
            }
            callback.onBatchPrepared(prepared, reportRefCap, reportEmbeddedCap, reportOversize, error);
        });
    }

    private void processWaylandClipboardAsync(Path targetDir, DeliveryToken token, JTextComponent tc) {
        try {
            if (!isWlPasteAvailable()) {
                reportError(UIUtils.msg("ERR_WlPasteNotFound"));
                return;
            }
            AttachedFile attachedFile = fetchWaylandClipboardImageWithRetry(targetDir);
            if (attachedFile != null) {
                deliverOnEdt(() -> {
                    if (isDeliveryValid(token, tc)) {
                        callback.onAttachmentAdded(attachedFile);
                    }
                });
            }
        } catch (Exception e) {
            reportError(UIUtils.msg("ERR_ReadClipboard", ExceptionUtils.getMessage(e)));
        }
    }

    private AttachedFile fetchWaylandClipboardImageWithRetry(Path targetDir) throws Exception {
        Exception lastFailure = null;
        for (int attempt = 1; attempt <= WAYLAND_CLIPBOARD_ATTEMPTS; attempt++) {
            try {
                AttachedFile attachedFile = fetchWaylandClipboardImage(targetDir);
                if (attachedFile != null) {
                    return attachedFile;
                }
            } catch (Exception e) {
                lastFailure = e;
            }
            if (attempt < WAYLAND_CLIPBOARD_ATTEMPTS) {
                Thread.sleep(WAYLAND_CLIPBOARD_RETRY_DELAY_MS);
            }
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
        return null;
    }

    private void reportError(String message) {
        if (callback != null) {
            deliverOnEdt(() -> callback.onError(message));
        }
    }

    private static void deliverOnEdt(Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    private AttachedFile createAttachedFileFromImage(Image image, Path targetDir) {
        try {
            BufferedImage bufferedImage = null;
            if (image instanceof BufferedImage) {
                bufferedImage = (BufferedImage) image;
            } else if (image != null) {
                int w = image.getWidth(null);
                int h = image.getHeight(null);
                if (w <= 0 || h <= 0) {
                    reportError(UIUtils.msg("ERR_InvalidDimensions"));
                    return null;
                }

                bufferedImage = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            }

            if (bufferedImage != null) {
                return attachImage(bufferedImage, image, targetDir);
            }
        } catch (IOException | RuntimeException e) {
            reportError(UIUtils.msg("ERR_SavePastedImage", ExceptionUtils.getMessage(e)));
        }

        return null;
    }

    private AttachedFile attachImage(BufferedImage bufferedImage, Image image, Path targetDir) throws IOException {
        Graphics2D g2d = bufferedImage.createGraphics();
        g2d.drawImage(image, 0, 0, null);
        g2d.dispose();

        long maxSize = AttachmentManager.maxAttachmentSize();
        long size = (long) bufferedImage.getWidth() * bufferedImage.getHeight() * 4;
        if (size > maxSize) {
            reportError(UIUtils.msg("ERR_FileTooLarge"));
            return null;
        }

        String filename = "paste_" + UUID.randomUUID().toString() + ".png";
        Path tempDir = TempImageDir.ensureCreated(targetDir);
        Path tempFile = TempImageDir.rejectSymlinkTarget(tempDir.resolve(filename));

        boolean success = ImageIO.write(bufferedImage, "png", tempFile.toFile());
        if (!success) {
            reportError(UIUtils.msg("ERR_NoPngWriter"));
            return null;
        }

        try {
            // Bounded read: the PNG is written from an already size-gated image,
            // but the file is still re-checked while reading.
            return AttachedFile.readEmbedded(tempFile.toFile(), maxSize);
        } catch (IOException e) {
            Files.deleteIfExists(tempFile);
            throw e;
        }
    }

    private static boolean isWayland() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String sessionType = System.getenv("XDG_SESSION_TYPE");
        return os.contains("linux") && "wayland".equals(sessionType);
    }

    private static boolean isWlPasteAvailable() {
        Process proc = null;
        try {
            proc = new ProcessBuilder("which", "wl-paste")
                    .redirectErrorStream(true).start();
            proc.getInputStream().readAllBytes();
            return proc.waitFor() == 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (proc != null) proc.destroy();
        }
    }

    private AttachedFile fetchWaylandClipboardImage(Path targetDir) throws Exception {
        // Probe actual MIME types on clipboard
        Process listProc = null;
        try {
            listProc = new ProcessBuilder("wl-paste", "--list-types")
                    .redirectErrorStream(true).start();
            String types = new String(
                    listProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            int listExit = listProc.waitFor();
            if (listExit != 0 || types.isEmpty()) {
                return null;
            }

            // Find first image/* type
            String imageType = null;
            for (String line : types.split("\n")) {
                String t = line.strip();
                if (t.startsWith("image/")) {
                    imageType = t;
                    break;
                }
            }
            if (imageType == null) {
                return null;
            }

            Process proc = null;
            try {
                proc = new ProcessBuilder("wl-paste", "-t", imageType)
                        .redirectErrorStream(true).start();
                byte[] data = proc.getInputStream().readAllBytes();
                int exitCode = proc.waitFor();
                if (exitCode != 0 || data.length == 0) {
                    return null;
                }

                Path tempFile = TempImageDir.rejectSymlinkTarget(TempImageDir.ensureCreated(targetDir).resolve(
                        "paste_" + UUID.randomUUID().toString() + ".png"));
                Files.write(tempFile, data);
                return AttachedFile.readEmbedded(tempFile.toFile(), AttachmentManager.maxAttachmentSize());
            } finally {
                if (proc != null) proc.destroy();
            }
        } finally {
            if (listProc != null) listProc.destroy();
        }
    }
}
