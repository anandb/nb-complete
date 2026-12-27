package github.anandb.netbeans.ui.components.assistant;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.event.ActionEvent;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.netbeans.api.editor.EditorRegistry;
import org.openide.windows.Mode;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

class ToggleAssistantFocusActionTest {

    @Test
    void focusesAndOpensAssistantWhenInputIsNotFocused() {
        AssistantTopComponent assistant = mock(AssistantTopComponent.class);
        when(assistant.isFocusInside()).thenReturn(false);
        when(assistant.isOpened()).thenReturn(false);

        try (MockedStatic<AssistantTopComponent> assistantStatic =
                mockStatic(AssistantTopComponent.class)) {
            assistantStatic.when(AssistantTopComponent::findInstance).thenReturn(assistant);

            new ToggleAssistantFocusAction().actionPerformed(new ActionEvent(this, 0, "toggle"));

            verify(assistant).open();
            verify(assistant).requestActive();
            verify(assistant).focusInput();
        }
    }

    @Test
    void returnsFocusToActiveEditorWhenInputIsFocused() {
        AssistantTopComponent assistant = mock(AssistantTopComponent.class);
        when(assistant.isFocusInside()).thenReturn(true);
        WindowManager windowManager = mock(WindowManager.class);
        Mode editorMode = mock(Mode.class);
        TopComponent editorTopComponent = mock(TopComponent.class);
        when(windowManager.findMode("editor")).thenReturn(editorMode);
        when(editorMode.getSelectedTopComponent()).thenReturn(editorTopComponent);

        try (MockedStatic<AssistantTopComponent> assistantStatic =
                        mockStatic(AssistantTopComponent.class);
                MockedStatic<WindowManager> windowStatic = mockStatic(WindowManager.class);
                MockedStatic<EditorRegistry> editorStatic = mockStatic(EditorRegistry.class)) {
            assistantStatic.when(AssistantTopComponent::findInstance).thenReturn(assistant);
            windowStatic.when(WindowManager::getDefault).thenReturn(windowManager);
            editorStatic.when(EditorRegistry::lastFocusedComponent).thenReturn(null);
            editorStatic.when(EditorRegistry::componentList).thenReturn(List.of());

            new ToggleAssistantFocusAction().actionPerformed(new ActionEvent(this, 0, "toggle"));

            verify(editorTopComponent).requestActive();
            verify(assistant, never()).open();
            verify(assistant, never()).focusInput();
        }
    }
}
