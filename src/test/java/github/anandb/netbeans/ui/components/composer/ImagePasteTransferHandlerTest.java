package github.anandb.netbeans.ui.components.composer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.Point;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.TransferHandler.TransferSupport;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.nodes.AbstractNode;
import org.openide.nodes.Children;
import org.netbeans.spi.editor.hints.ErrorDescription;
import org.openide.nodes.Node;
import org.openide.nodes.NodeTransfer;
import org.openide.text.PositionBounds;
import org.openide.text.PositionRef;
import org.openide.util.Lookup;
import org.openide.util.datatransfer.ExTransferable;
import org.openide.util.lookup.Lookups;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/** Headless tests for OS file drops, NetBeans node drags, text drops, caps, and stale guards. */
class ImagePasteTransferHandlerTest {

    @TempDir
    Path tempDir;

    private static final class RecordingCallback implements PasteCallback {
        final List<String> events = new ArrayList<>();

        @Override
        public boolean canAddAttachment() {
            return true;
        }

        @Override
        public void onAttachmentAdded(AttachedFile file) {
            events.add((file.reference() ? "ref:" : "emb:") + file.filename());
        }

        @Override
        public void onFilesAttached(List<AttachedFile> added) {
            events.add("batch:" + added.size());
        }

        @Override
        public void onError(String message) {
            events.add("error:" + message);
        }

        @Override
        public void onAttachmentLimitReached() {
            events.add("limit");
        }

        @Override
        public void onReferenceLimitReached() {
            events.add("refLimit");
        }

        @Override
        public void onAttachmentTooLarge() {
            events.add("tooLarge");
        }
    }

    @Test
    void osFileListDropAttachesAllProjectFilesAsSingleBatchWithoutTempCopy() throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve("proj"));
        File f1 = Files.writeString(projectDir.resolve("A.java"), "class A {}").toFile();
        File f2 = Files.writeString(projectDir.resolve("B.java"), "class B {}").toFile();
        File f3 = Files.writeString(projectDir.resolve("C.java"), "class C {}").toFile();

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> f.toPath().startsWith(projectDir));

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea();
            TransferSupport support = mockDropSupport(target, fileListTransferable(List.of(f1, f2, f3)),
                    TransferHandler.COPY_OR_MOVE);
            assertTrue(handler.canImport(support));
            verify(support).setDropAction(TransferHandler.COPY);
            assertTrue(handler.importData(support));
        });

        assertEquals(3, manager.size());
        assertTrue(manager.getAttachments().stream().allMatch(AttachedFile::reference));
        assertEquals(List.of("A.java", "B.java", "C.java"),
                manager.getAttachments().stream().map(AttachedFile::filename).toList());
        assertTrue(manager.getAttachments().stream().noneMatch(a -> a.filename().startsWith("paste_")));
        assertEquals(List.of("batch:3"), sink.events);
    }

    @Test
    void canImportRejectsMoveOnlyDropsAndDisabledOrNonEditableTargets() throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve("proj"));
        File f1 = Files.writeString(projectDir.resolve("A.java"), "class A {}").toFile();
        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> true);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea enabled = new JTextArea();
            TransferSupport moveOnly = mockDropSupport(enabled, fileListTransferable(List.of(f1)),
                    TransferHandler.MOVE);
            assertFalse(handler.canImport(moveOnly));
            verify(moveOnly, never()).setDropAction(anyInt());

            JTextArea disabled = new JTextArea();
            disabled.setEnabled(false);
            TransferSupport onDisabled = mockDropSupport(disabled, fileListTransferable(List.of(f1)),
                    TransferHandler.COPY);
            assertFalse(handler.canImport(onDisabled));
            assertFalse(handler.importData(onDisabled));

            JTextArea readOnly = new JTextArea();
            readOnly.setEditable(false);
            TransferSupport onReadOnly = mockDropSupport(readOnly, fileListTransferable(List.of(f1)),
                    TransferHandler.COPY);
            assertFalse(handler.canImport(onReadOnly));
            assertFalse(handler.importData(onReadOnly));
        });

        assertEquals(0, manager.size());
    }

    @Test
    void osFileListDropHandlesMixedProjectAndExternalFilesAndIndependentCaps() throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve("proj"));
        Path externalDir = Files.createDirectories(tempDir.resolve("ext"));
        File p1 = Files.writeString(projectDir.resolve("Main.java"), "class Main {}").toFile();
        File e1 = Files.writeString(externalDir.resolve("notes1.txt"), "one").toFile();
        File e2 = Files.writeString(externalDir.resolve("notes2.txt"), "two").toFile();
        File e3 = Files.writeString(externalDir.resolve("notes3.txt"), "three").toFile();

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> f.toPath().startsWith(projectDir));

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea();
            TransferSupport support = mockDropSupport(target,
                    fileListTransferable(List.of(e1, e2, e3, p1)), TransferHandler.COPY);
            assertTrue(handler.importData(support));
        });

        assertEquals(3, manager.size());
        assertEquals(Set.of("notes1.txt", "notes2.txt", "Main.java"),
                manager.getAttachments().stream().map(AttachedFile::filename).collect(Collectors.toSet()));
        assertEquals(1, manager.getAttachments().stream().filter(AttachedFile::reference).count());
        assertEquals(2, manager.getAttachments().stream().filter(a -> !a.reference()).count());
        // Single prioritized status notification (limit warning, not clobbered by batch confirmation)
        assertEquals(List.of("limit"), sink.events);
    }

    @Test
    void netBeansNodeDragsSupportSingleMultiDataObjectAndRejectProjectRootsAndNonFileNodes() throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve("proj"));
        File f1 = Files.writeString(projectDir.resolve("One.java"), "class One {}").toFile();
        File f2 = Files.writeString(projectDir.resolve("Two.java"), "class Two {}").toFile();
        File f3 = Files.writeString(projectDir.resolve("Three.java"), "class Three {}").toFile();

        Node n1 = fileNode(f1);
        Node n2 = fileNode(f2);
        DataObject dobj3 = mock(DataObject.class);
        when(dobj3.getPrimaryFile()).thenReturn(FileUtil.toFileObject(FileUtil.normalizeFile(f3)));
        Node dataObjectOnlyNode = new AbstractNode(Children.LEAF, Lookups.singleton(dobj3));

        Project project = mock(Project.class);
        FileObject projectFo = FileUtil.toFileObject(FileUtil.normalizeFile(projectDir.toFile()));
        Node projectRootNode = new AbstractNode(Children.LEAF, Lookups.fixed(project, projectFo));

        Node nonFileNode = new AbstractNode(Children.LEAF, Lookup.EMPTY);

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> f.toPath().startsWith(projectDir));

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea("existing");

            // Single NetBeans node drop
            TransferSupport singleSupport = mockDropSupport(
                    target, NodeTransfer.transferable(n1, NodeTransfer.DND_COPY_OR_MOVE),
                    TransferHandler.COPY_OR_MOVE);
            assertTrue(handler.canImport(singleSupport));
            verify(singleSupport).setDropAction(TransferHandler.COPY);
            assertTrue(handler.importData(singleSupport));

            // Multi NetBeans node drop (duplicate n1 + n2 + DataObject-only n3)
            Transferable multi = new ExTransferable.Multi(new Transferable[] {
                    NodeTransfer.transferable(n1, NodeTransfer.DND_COPY_OR_MOVE),
                    NodeTransfer.transferable(n2, NodeTransfer.DND_COPY_OR_MOVE),
                    NodeTransfer.transferable(dataObjectOnlyNode, NodeTransfer.DND_COPY_OR_MOVE)
            });
            TransferSupport multiSupport = mockDropSupport(target, multi, TransferHandler.COPY_OR_MOVE);
            assertTrue(handler.canImport(multiSupport));
            assertTrue(handler.importData(multiSupport));

            // Project root node is ignored and does not fall through to string paste
            TransferSupport projectSupport = mockDropSupport(
                    target, NodeTransfer.transferable(projectRootNode, NodeTransfer.DND_COPY_OR_MOVE),
                    TransferHandler.COPY_OR_MOVE);
            assertFalse(handler.importData(projectSupport));

            // Non-file node returns false without mutating text
            TransferSupport nonFileSupport = mockDropSupport(
                    target, NodeTransfer.transferable(nonFileNode, NodeTransfer.DND_COPY_OR_MOVE),
                    TransferHandler.COPY_OR_MOVE);
            assertFalse(handler.importData(nonFileSupport));
            assertEquals("existing", target.getText());
        });

        assertEquals(3, manager.size());
        assertEquals(List.of("One.java", "Two.java", "Three.java"),
                manager.getAttachments().stream().map(AttachedFile::filename).toList());
        assertTrue(manager.getAttachments().stream().allMatch(AttachedFile::reference));
    }

    @Test
    void nonFileNodeDropInsertsNodeTextInsteadOfAttaching() throws Exception {
        Path src = Files.writeString(tempDir.resolve("App.java"), "class App {}");
        FileObject problemFile = FileUtil.toFileObject(src.toFile());
        PositionRef pos = mock(PositionRef.class);
        when(pos.getLine()).thenReturn(41);
        PositionBounds range = mock(PositionBounds.class);
        when(range.getBegin()).thenReturn(pos);
        ErrorDescription problem = mock(ErrorDescription.class);
        when(problem.getFile()).thenReturn(problemFile);
        when(problem.getRange()).thenReturn(range);
        when(problem.getDescription()).thenReturn("Unused import");
        Node problemNode = new AbstractNode(Children.LEAF, Lookups.singleton(problem));

        Node namedLeaf = new AbstractNode(Children.LEAF);
        namedLeaf.setDisplayName("SomeClass");

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> false);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea("existing");
            target.setCaretPosition(target.getText().length());

            assertTrue(handler.importData(mockDropSupport(target,
                    NodeTransfer.transferable(problemNode, NodeTransfer.DND_COPY_OR_MOVE),
                    TransferHandler.COPY)));
            assertEquals("existing" + FileUtil.getFileDisplayName(problemFile) + ":42: Unused import",
                    target.getText());

            assertTrue(handler.importData(mockDropSupport(target,
                    NodeTransfer.transferable(namedLeaf, NodeTransfer.DND_COPY_OR_MOVE),
                    TransferHandler.COPY)));
            assertTrue(target.getText().endsWith(":42: Unused importSomeClass"), target.getText());
        });

        assertEquals(0, manager.size());
    }

    @Test
    void folderDropFiltersDotfilesSecretPathsAndSubdirectoriesAndReportsEmptyFolders() throws Exception {
        Path pkg = Files.createDirectories(tempDir.resolve("pkg"));
        Files.writeString(pkg.resolve("Beta.java"), "class Beta {}");
        Files.writeString(pkg.resolve("Alpha.java"), "class Alpha {}");
        Files.writeString(pkg.resolve(".hidden"), "secret");
        Files.writeString(pkg.resolve("credentials.json"), "{}");
        Files.writeString(pkg.resolve("server.key"), "PRIVATE");
        Path emptyOnlySub = Files.createDirectories(tempDir.resolve("onlysub"));
        Files.createDirectories(emptyOnlySub.resolve("nested"));

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> true);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea();
            assertTrue(handler.importData(mockDropSupport(
                    target, NodeTransfer.transferable(fileNode(pkg.toFile()), NodeTransfer.DND_COPY_OR_MOVE),
                    TransferHandler.COPY)));

            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(emptyOnlySub.toFile())), TransferHandler.COPY)));
        });

        assertEquals(List.of("Alpha.java", "Beta.java"),
                manager.getAttachments().stream().map(AttachedFile::filename).toList());
        assertTrue(sink.events.stream().anyMatch(e -> e.startsWith("error:")));
    }

    @Test
    void duplicateDropAtReferenceCapDoesNotTriggerFalseLimitWarning() throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve("proj"));
        List<File> files = new ArrayList<>();
        for (int i = 0; i < AttachmentManager.MAX_REFERENCES; i++) {
            files.add(Files.writeString(projectDir.resolve("F" + i + ".java"), "class F {}").toFile());
        }
        File extra = Files.writeString(projectDir.resolve("Extra.java"), "class Extra {}").toFile();

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> true);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea();
            // Fill up to MAX_REFERENCES (20)
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(files), TransferHandler.COPY)));
            sink.events.clear();

            // Re-dropping an already-attached file must NOT fire refLimit
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(files.get(0))), TransferHandler.COPY)));
            assertTrue(sink.events.isEmpty());

            // Dropping a brand-new 21st file DOES fire refLimit
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(extra)), TransferHandler.COPY)));
            assertEquals(List.of("refLimit"), sink.events);
        });

        assertEquals(AttachmentManager.MAX_REFERENCES, manager.size());
    }

    @Test
    void oversizeExternalFileAndTransferIoErrorReportDistinctFailuresWithoutFallthrough() throws Exception {
        Path big = tempDir.resolve("huge.bin");
        try (RandomAccessFile raf = new RandomAccessFile(big.toFile(), "rw")) {
            raf.setLength(AttachmentManager.maxAttachmentSize() + 1);
        }

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), Runnable::run, f -> false);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea("keep");
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(big.toFile())), TransferHandler.COPY)));
            assertEquals(List.of("tooLarge"), sink.events);

            sink.events.clear();
            Transferable broken = new Transferable() {
                @Override
                public DataFlavor[] getTransferDataFlavors() {
                    return new DataFlavor[] {DataFlavor.javaFileListFlavor, DataFlavor.stringFlavor};
                }

                @Override
                public boolean isDataFlavorSupported(DataFlavor flavor) {
                    return DataFlavor.javaFileListFlavor.equals(flavor)
                            || DataFlavor.stringFlavor.equals(flavor);
                }

                @Override
                public Object getTransferData(DataFlavor flavor) throws IOException {
                    if (DataFlavor.javaFileListFlavor.equals(flavor)) {
                        throw new IOException("clipboard broken");
                    }
                    return "should-not-paste";
                }
            };
            assertFalse(handler.importData(mockDropSupport(target, broken, TransferHandler.COPY)));
            assertEquals("keep", target.getText());
            assertEquals(1, sink.events.size());
            assertTrue(sink.events.get(0).startsWith("error:"));
        });
    }

    @Test
    void staleAsyncDeliveryIsDroppedAfterClearSessionSwitchOrDisable() throws Exception {
        File f1 = Files.writeString(tempDir.resolve("Slow.java"), "class Slow {}").toFile();
        AtomicReference<Runnable> pending = new AtomicReference<>();
        AtomicReference<String> sessionId = new AtomicReference<>("s1");

        RecordingCallback sink = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, sink, null);
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(
                button.createPasteBridge(), pending::set, f -> true, sessionId::get);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea target = new JTextArea();

            // 1. Session switch while in flight drops result
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(f1)), TransferHandler.COPY)));
            sessionId.set("s2");
            pending.getAndSet(null).run();
            assertEquals(0, manager.size());

            // 2. Attachment clear (send) while in flight drops result
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(f1)), TransferHandler.COPY)));
            manager.clear();
            pending.getAndSet(null).run();
            assertEquals(0, manager.size());

            // 3. Disabling target while in flight drops result
            assertTrue(handler.importData(mockDropSupport(
                    target, fileListTransferable(List.of(f1)), TransferHandler.COPY)));
            target.setEnabled(false);
            pending.getAndSet(null).run();
            assertEquals(0, manager.size());
        });
    }

    @Test
    void textDropInsertsAtDropLocationAndIntraComponentMoveAdjustsBounds() throws Exception {
        RecordingCallback sink = new RecordingCallback();
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(sink, Runnable::run, f -> false);

        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = new JTextArea("hello world");
            area.select(6, 11); // "world"
            Transferable dragged = handler.createTransferable(area);

            TransferSupport dropAtStart = mockDropSupport(area, dragged, TransferHandler.COPY_OR_MOVE);
            JTextComponent.DropLocation loc = mock(JTextComponent.DropLocation.class);
            when(loc.getIndex()).thenReturn(0);
            when(dropAtStart.getDropLocation()).thenReturn(loc);

            assertTrue(handler.importData(dropAtStart));
            handler.exportDone(area, dragged, TransferHandler.MOVE);

            assertEquals("worldhello ", area.getText());
        });
    }

    @Test
    void platformBridgeIsInOpenProjectRejectsClosedProjectsSiblingPrefixesAndEscapingSymlinks() throws Exception {
        Path openRoot = Files.createDirectories(tempDir.resolve("proj"));
        Path siblingRoot = Files.createDirectories(tempDir.resolve("proj-closed"));
        File inside = Files.writeString(openRoot.resolve("In.java"), "class In {}").toFile();
        File sibling = Files.writeString(siblingRoot.resolve("Out.java"), "class Out {}").toFile();
        Path symlink = openRoot.resolve("escape.java");
        Files.createSymbolicLink(symlink, sibling.toPath());

        Project openProject = mock(Project.class);
        when(openProject.getProjectDirectory())
                .thenReturn(FileUtil.toFileObject(FileUtil.normalizeFile(openRoot.toFile())));
        ProjectQuery pq = mock(ProjectQuery.class);
        when(pq.getAllOpenProjects()).thenReturn(new Project[] {openProject});

        try (MockedStatic<PlatformBridge> pb = mockStatic(PlatformBridge.class)) {
            pb.when(() -> PlatformBridge.serviceSafe(ProjectQuery.class)).thenReturn(pq);
            pb.when(() -> PlatformBridge.isInOpenProject(ArgumentMatchers.any())).thenCallRealMethod();

            assertTrue(PlatformBridge.isInOpenProject(inside));
            assertFalse(PlatformBridge.isInOpenProject(sibling));
            assertFalse(PlatformBridge.isInOpenProject(symlink.toFile()));
            assertFalse(PlatformBridge.isInOpenProject(null));
        }
    }

    private static Node fileNode(File file) {
        FileObject fo = FileUtil.toFileObject(FileUtil.normalizeFile(file));
        return new AbstractNode(Children.LEAF, Lookups.singleton(fo));
    }

    private static TransferSupport mockDropSupport(
            JTextComponent component, Transferable transferable, int sourceActions) {
        TransferSupport support = mock(TransferSupport.class);
        when(support.getComponent()).thenReturn(component);
        when(support.getTransferable()).thenReturn(transferable);
        when(support.isDrop()).thenReturn(true);
        when(support.getSourceDropActions()).thenReturn(sourceActions);
        DataFlavor[] flavors = transferable.getTransferDataFlavors();
        when(support.getDataFlavors()).thenReturn(flavors);
        when(support.isDataFlavorSupported(ArgumentMatchers.any(DataFlavor.class)))
                .thenAnswer(inv -> transferable.isDataFlavorSupported(inv.getArgument(0)));
        return support;
    }

    private static Transferable fileListTransferable(List<File> files) {
        return new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[] {DataFlavor.javaFileListFlavor};
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return DataFlavor.javaFileListFlavor.equals(flavor);
            }

            @Override
            public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException, IOException {
                if (!isDataFlavorSupported(flavor)) {
                    throw new UnsupportedFlavorException(flavor);
                }
                return files;
            }
        };
    }

    @Test
    void pasteStringUsesSelectionWithoutDropLocation() throws Exception {
        RecordingCallback sink = new RecordingCallback();
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(sink, Runnable::run, f -> false);
        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = new JTextArea("abc def");
            area.select(4, 7);
            TransferSupport paste = new TransferSupport(area, new StringSelection("XYZ"));
            assertTrue(handler.importData(paste));
            assertEquals("abc XYZ", area.getText());
        });
    }

    @Test
    void dropLocationPointGuardHandlesExternalStringDrop() throws Exception {
        RecordingCallback sink = new RecordingCallback();
        ImagePasteTransferHandler handler = new ImagePasteTransferHandler(sink, Runnable::run, f -> false);
        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = new JTextArea("hello world");
            area.setCaretPosition(11);
            TransferSupport drop = mockDropSupport(area, new StringSelection("big "), TransferHandler.COPY);
            JTextComponent.DropLocation loc = mock(JTextComponent.DropLocation.class);
            when(loc.getIndex()).thenReturn(6);
            when(loc.getDropPoint()).thenReturn(new Point(10, 10));
            when(drop.getDropLocation()).thenReturn(loc);
            assertTrue(handler.importData(drop));
            assertEquals("hello big world", area.getText());
        });
    }
}
