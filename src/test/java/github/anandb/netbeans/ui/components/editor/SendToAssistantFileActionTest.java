package github.anandb.netbeans.ui.components.editor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.awt.event.ActionEvent;

import javax.swing.Action;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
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
    void fileActionEnablesOnlyForSingleNonFolderFile() {
        FileObject file = mockFile("ChatThreadPanel.java", false);
        FileObject other = mockFile("Other.java", false);
        FileObject folder = mockFile("editor", true);
        DataObject dobj = mock(DataObject.class);
        when(dobj.getPrimaryFile()).thenReturn(file);

        SendToAssistantFileAction root = new SendToAssistantFileAction();

        assertSame(file, SendToAssistantFileAction.singleNonFolderFile(Lookups.singleton(file)));
        assertSame(file, SendToAssistantFileAction.singleNonFolderFile(Lookups.singleton(dobj)));
        assertNull(SendToAssistantFileAction.singleNonFolderFile(null));
        assertNull(SendToAssistantFileAction.singleNonFolderFile(Lookup.EMPTY));
        assertNull(SendToAssistantFileAction.singleNonFolderFile(Lookups.singleton(folder)));
        assertNull(SendToAssistantFileAction.singleNonFolderFile(Lookups.fixed(file, other)));

        Action fileAction = root.createContextAwareInstance(Lookups.singleton(file));
        Action folderAction = root.createContextAwareInstance(Lookups.singleton(folder));
        Action multiAction = root.createContextAwareInstance(Lookups.fixed(file, other));

        assertTrue(fileAction.isEnabled());
        assertFalse(folderAction.isEnabled());
        assertFalse(multiAction.isEnabled());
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
