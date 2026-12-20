package github.anandb.netbeans.ui.components.editor;

import org.openide.filesystems.FileObject;

import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;

/** Routes "Send to Assistant" / "Ask Assistant" actions to the main assistant sidebar. */
public final class AssistantTarget {

    private AssistantTarget() {
    }

    /**
     * Opens the main sidebar and focuses its input. Never closes an already
     * visible sidebar — this is an "open" semantic, not a toggle.
     */
    public static void open() {
        AssistantTopComponent tc = openMainSidebar();
        if (tc != null) {
            tc.focusInput();
        }
    }

    /** Opens the main sidebar and prefills its input with the given text. */
    public static void showWithText(String text) {
        AssistantTopComponent tc = openMainSidebar();
        if (tc != null) {
            tc.appendInputText(text);
        }
    }

    /**
     * Opens the main sidebar and attaches a project-external file as an
     * embedded attachment (falls back to the path text when the caps reject it).
     */
    public static void showExternalFile(FileObject fo) {
        AssistantTopComponent tc = openMainSidebar();
        if (tc != null) {
            tc.attachExternalFile(fo);
        }
    }

    /** Opens the main sidebar if closed and brings it to front. Returns the instance, or null. */
    private static AssistantTopComponent openMainSidebar() {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            if (!tc.isOpened()) {
                tc.open();
            }
            tc.requestActive();
        }
        return tc;
    }
}
