package github.anandb.netbeans.ui.components.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.awt.event.ActionEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.swing.Action;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.util.Lookup;
import org.openide.util.actions.Presenter;
import org.openide.util.lookup.Lookups;

import github.anandb.netbeans.ui.components.composer.AttachmentManager;

/** Headless tests for {@link SendToAssistantFileAction} and {@link SendToAssistantMenuAction}. */
class SendToAssistantFileActionTest {

    @TempDir
    Path tempDir;

    @Test
    void fileActionIsPopupOnlySoTopLevelToolsMenuDoesNotDuplicateIt() {
        Action action = new SendToAssistantFileAction();
        assertTrue(action instanceof Presenter.Popup);
        assertFalse(action instanceof Presenter.Menu);
        assertFalse(action.isEnabled());
    }

    @Test
    void selectedTargetsMergesFileObjectsAndDataObjectsAndRejectsProjectRoots() {
        FileObject file = mockFile("ChatThreadPanel.java", false);
        FileObject other = mockFile("Other.java", false);
        FileObject folder = mockFile("editor", true);
        DataObject dobj = mock(DataObject.class);
        when(dobj.getPrimaryFile()).thenReturn(other);
        Project project = mock(Project.class);

        SendToAssistantFileAction root = new SendToAssistantFileAction();

        assertEquals(List.of(file),
                SendToAssistantFileAction.selectedTargets(Lookups.singleton(file)));
        assertEquals(List.of(other),
                SendToAssistantFileAction.selectedTargets(Lookups.singleton(dobj)));
        // Mixed FileObject + DataObject-only multi-selection merges both without dropping DataObject
        assertEquals(List.of(file, other),
                SendToAssistantFileAction.selectedTargets(Lookups.fixed(file, dobj)));
        assertEquals(List.of(folder),
                SendToAssistantFileAction.selectedTargets(Lookups.singleton(folder)));
        assertTrue(SendToAssistantFileAction.selectedTargets(null).isEmpty());
        assertTrue(SendToAssistantFileAction.selectedTargets(Lookup.EMPTY).isEmpty());
        assertTrue(SendToAssistantFileAction.selectedTargets(Lookups.fixed(project, folder)).isEmpty());

        Action fileAction = root.createContextAwareInstance(Lookups.singleton(file));
        Action multiAction = root.createContextAwareInstance(Lookups.fixed(file, dobj));
        Action folderAction = root.createContextAwareInstance(Lookups.singleton(folder));
        Action projectRootAction = root.createContextAwareInstance(Lookups.fixed(project, folder));

        assertTrue(fileAction.isEnabled());
        assertTrue(multiAction.isEnabled());
        assertTrue(folderAction.isEnabled());
        assertFalse(projectRootAction.isEnabled());
    }

    @Test
    void expandToFilesFiltersSecretsDotfilesArchivesAndCapsAtMaxReferencesPlusOne() throws Exception {
        Path pkg = Files.createDirectories(tempDir.resolve("pkg"));
        Files.writeString(pkg.resolve("Beta.java"), "class Beta {}");
        Files.writeString(pkg.resolve("Alpha.java"), "class Alpha {}");
        Files.writeString(pkg.resolve(".gitignore"), "*");
        Files.writeString(pkg.resolve("credentials.json"), "{}");
        Files.writeString(pkg.resolve("server.key"), "KEY");
        Files.createDirectories(pkg.resolve("sub"));

        FileObject pkgFo = FileUtil.toFileObject(FileUtil.normalizeFile(pkg.toFile()));
        FileObject archiveEntry = FileUtil.createMemoryFileSystem().getRoot().createData("Foo.class");

        List<File> expanded = SendToAssistantFileAction.expandToFiles(List.of(pkgFo, archiveEntry));
        assertEquals(List.of("Alpha.java", "Beta.java"),
                expanded.stream().map(File::getName).toList());

        // Large folder is capped at AttachmentManager.MAX_REFERENCES + 1
        Path bigDir = Files.createDirectories(tempDir.resolve("big"));
        for (int i = 0; i < 30; i++) {
            Files.writeString(bigDir.resolve(String.format("File%02d.java", i)), "class F {}");
        }
        FileObject bigFo = FileUtil.toFileObject(FileUtil.normalizeFile(bigDir.toFile()));
        List<File> capped = SendToAssistantFileAction.expandToFiles(List.of(bigFo));
        assertEquals(AttachmentManager.MAX_REFERENCES + 1, capped.size());
    }

    @Test
    void dispatchFilesRoutesSingleBatchToAssistantTargetAndHandlesEmptyList() throws Exception {
        File first = Files.writeString(tempDir.resolve("One.java"), "class One {}").toFile();
        File second = Files.writeString(tempDir.resolve("Two.java"), "class Two {}").toFile();

        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<AssistantTarget> target = mockStatic(AssistantTarget.class)) {
                SendToAssistantFileAction.dispatchFiles(List.of(first, second));
                target.verify(() -> AssistantTarget.attachFiles(List.of(first, second)));

                SendToAssistantFileAction.dispatchFiles(List.of());
                target.verify(() -> AssistantTarget.attachFiles(List.of()), never());
            }
        });
    }

    @Test
    void menuActionIsAlwaysEnabledAndOpensProjectFilePicker() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SendToAssistantMenuAction action = new SendToAssistantMenuAction();
            assertTrue(action.isEnabled());

            try (MockedStatic<AssistantTarget> target = mockStatic(AssistantTarget.class)) {
                action.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "run"));
                target.verify(AssistantTarget::selectProjectFiles);
            }
        });
    }

    private static FileObject mockFile(String nameExt, boolean folder) {
        FileObject fo = mock(FileObject.class);
        when(fo.isFolder()).thenReturn(folder);
        when(fo.getNameExt()).thenReturn(nameExt);
        when(fo.isValid()).thenReturn(true);
        return fo;
    }
}
