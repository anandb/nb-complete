package github.anandb.netbeans.ui.components.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.awt.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.Preferences;

import javax.swing.JEditorPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import github.anandb.netbeans.support.AssistantMessageSaver;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;

/** Headless tests for {@link OpenScratchpadAction} and its toolbar presenter. */
class OpenScratchpadActionTest {

    private String originalSaveDir;

    @BeforeEach
    void rememberSetting() {
        originalSaveDir = PluginSettings.getMessageSaveDirectory();
    }

    @AfterEach
    void restoreSetting() throws Exception {
        PluginSettings.setMessageSaveDirectory(originalSaveDir);
        pumpEdt();
    }

    @Test
    void toolbarButtonHidesWhenNoSaveDirectoryConfiguredAndFollowsChanges() throws Exception {
        PluginSettings.setMessageSaveDirectory("");
        OpenScratchpadAction.ToolbarButton button = toolbarButton();
        assertFalse(button.isVisible());
        assertFalse(button.isEnabled());

        PluginSettings.setMessageSaveDirectory("/tmp/my-notes");
        prefChange(button, PreferenceKeys.MESSAGE_SAVE_DIRECTORY, "/tmp/my-notes");
        pumpEdt();
        assertTrue(button.isVisible());
        assertTrue(button.isEnabled());
        assertTrue(button.getToolTipText().contains("scratchpad.txt"));
        assertTrue(button.getToolTipText().contains("/tmp/my-notes"));

        // Updating to a different directory refreshes the tooltip while staying visible.
        PluginSettings.setMessageSaveDirectory("/tmp/other-notes");
        prefChange(button, PreferenceKeys.MESSAGE_SAVE_DIRECTORY, "/tmp/other-notes");
        pumpEdt();
        assertTrue(button.isVisible());
        assertTrue(button.getToolTipText().contains("/tmp/other-notes"));

        // Clearing the directory hides the button again.
        PluginSettings.setMessageSaveDirectory("");
        prefChange(button, PreferenceKeys.MESSAGE_SAVE_DIRECTORY, "");
        pumpEdt();
        assertFalse(button.isVisible());
        assertFalse(button.isEnabled());
    }

    @Test
    void unrelatedPreferenceKeyDoesNotToggleToolbarButton() throws Exception {
        PluginSettings.setMessageSaveDirectory("/tmp/my-notes");
        OpenScratchpadAction.ToolbarButton button = toolbarButton();
        assertTrue(button.isVisible());

        prefChange(button, "some.unrelated.key", "");
        pumpEdt();

        assertTrue(button.isVisible());
        assertTrue(button.isEnabled());
    }

    @Test
    void openScratchpadCreatesMissingFileAndPreservesExistingContent(@TempDir Path dir) throws IOException {
        Path nested = dir.resolve("notes");
        List<Path> opened = new ArrayList<>();

        assertTrue(OpenScratchpadAction.openScratchpad(nested.toString(), opened::add));
        Path scratchpad = nested.resolve(AssistantMessageSaver.SCRATCHPAD_NAME);
        assertEquals(List.of(scratchpad), opened);
        assertTrue(Files.isRegularFile(scratchpad));
        assertEquals("", Files.readString(scratchpad, StandardCharsets.UTF_8));

        Files.writeString(scratchpad, "first note\nsecond note\n", StandardCharsets.UTF_8);
        assertTrue(OpenScratchpadAction.openScratchpad(nested.toString(), opened::add));
        assertEquals(2, opened.size());
        assertEquals("first note\nsecond note\n", Files.readString(scratchpad, StandardCharsets.UTF_8));
    }

    @Test
    void openScratchpadRejectsBlankDirectoryAndOpenerFailure(@TempDir Path dir) {
        List<Path> opened = new ArrayList<>();
        assertFalse(OpenScratchpadAction.openScratchpad("", opened::add));
        assertFalse(OpenScratchpadAction.openScratchpad("   ", opened::add));
        assertTrue(opened.isEmpty());

        assertFalse(OpenScratchpadAction.openScratchpad(dir.toString(), file -> {
            throw new IOException("boom");
        }));
    }

    @Test
    void scrollPaneToBottomMovesCaretToDocumentEnd() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JEditorPane pane = new JEditorPane("text/plain", "line 1\nline 2\nline 3");
            pane.setSize(200, 80);
            pane.setCaretPosition(0);

            OpenScratchpadAction.scrollPaneToBottom(pane);

            assertEquals(pane.getDocument().getLength(), pane.getCaretPosition());
        });
    }

    private static OpenScratchpadAction.ToolbarButton toolbarButton() throws Exception {
        AtomicReference<Component> ref = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> ref.set(new OpenScratchpadAction().getToolbarPresenter()));
        return (OpenScratchpadAction.ToolbarButton) ref.get();
    }

    private static void prefChange(OpenScratchpadAction.ToolbarButton button, String key, String value) {
        button.preferenceChanged(new PreferenceChangeEvent(mock(Preferences.class), key, value));
    }

    private static void pumpEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> { });
    }
}
