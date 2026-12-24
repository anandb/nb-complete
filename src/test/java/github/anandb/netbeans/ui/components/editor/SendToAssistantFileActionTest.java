package github.anandb.netbeans.ui.components.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.awt.event.ActionEvent;
import java.util.List;

import javax.swing.Action;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.netbeans.api.project.FileOwnerQuery;
import org.netbeans.api.project.Project;
import org.openide.filesystems.FileObject;
import org.openide.loaders.DataObject;
import org.openide.util.Lookup;
import org.openide.util.actions.Presenter;
import org.openide.util.lookup.Lookups;

/** Headless tests for {@link SendToAssistantFileAction} and {@link SendToAssistantMenuAction}. */
class SendToAssistantFileActionTest {

    @Test
    void fileActionIsPopupOnlySoTopLevelToolsMenuDoesNotDuplicateIt() {
        Action action = new SendToAssistantFileAction();
        assertTrue(action instanceof Presenter.Popup);
        assertFalse(action instanceof Presenter.Menu);
        assertFalse(action.isEnabled());
    }

    @Test
    void fileActionEnablesForOneOrMoreNonFolderFilesAndRejectsFolders() {
        FileObject file = mockFile("ChatThreadPanel.java", false);
        FileObject other = mockFile("Other.java", false);
        FileObject folder = mockFile("editor", true);
        DataObject dobj = mock(DataObject.class);
        when(dobj.getPrimaryFile()).thenReturn(file);

        SendToAssistantFileAction root = new SendToAssistantFileAction();

        assertEquals(List.of(file),
                SendToAssistantFileAction.selectedNonFolderFiles(Lookups.singleton(file)));
        assertEquals(List.of(file),
                SendToAssistantFileAction.selectedNonFolderFiles(Lookups.singleton(dobj)));
        assertEquals(List.of(file, other),
                SendToAssistantFileAction.selectedNonFolderFiles(Lookups.fixed(file, other)));
        assertTrue(SendToAssistantFileAction.selectedNonFolderFiles(null).isEmpty());
        assertTrue(SendToAssistantFileAction.selectedNonFolderFiles(Lookup.EMPTY).isEmpty());
        assertTrue(SendToAssistantFileAction.selectedNonFolderFiles(Lookups.singleton(folder)).isEmpty());
        assertTrue(SendToAssistantFileAction.selectedNonFolderFiles(Lookups.fixed(file, folder)).isEmpty());

        Action fileAction = root.createContextAwareInstance(Lookups.singleton(file));
        Action multiAction = root.createContextAwareInstance(Lookups.fixed(file, other));
        Action folderAction = root.createContextAwareInstance(Lookups.singleton(folder));
        Action mixedAction = root.createContextAwareInstance(Lookups.fixed(file, folder));

        assertTrue(fileAction.isEnabled());
        assertTrue(multiAction.isEnabled());
        assertFalse(folderAction.isEnabled());
        assertFalse(mixedAction.isEnabled());
    }

    @Test
    void dispatchFilesAttachesProjectFilesAsReferencesAndExternalFilesAsEmbedded() throws Exception {
        FileObject projectFile = mockFile("ChatThreadPanel.java", false);
        FileObject externalFile = mockFile("notes.txt", false);
        Project owner = mock(Project.class);

        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<FileOwnerQuery> foq = mockStatic(FileOwnerQuery.class);
                    MockedStatic<AssistantTarget> target = mockStatic(AssistantTarget.class)) {
                foq.when(() -> FileOwnerQuery.getOwner(projectFile)).thenReturn(owner);
                foq.when(() -> FileOwnerQuery.getOwner(externalFile)).thenReturn(null);

                SendToAssistantFileAction.dispatchFiles(List.of(projectFile, externalFile));

                target.verify(() -> AssistantTarget.showProjectFile(projectFile));
                target.verify(() -> AssistantTarget.showExternalFile(externalFile));
                target.verify(() -> AssistantTarget.showWithText(org.mockito.ArgumentMatchers.anyString()), never());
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
        return fo;
    }
}
