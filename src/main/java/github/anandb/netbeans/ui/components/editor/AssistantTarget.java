package github.anandb.netbeans.ui.components.editor;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

import org.openide.filesystems.FileObject;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;
import github.anandb.netbeans.ui.platform.PlatformBridge;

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
     * Opens the main sidebar (if closed) and shows the project-file reference
     * picker dialog.
     */
    public static void selectProjectFiles() {
        AssistantTopComponent tc = openMainSidebar();
        if (tc != null) {
            tc.selectProjectFiles();
        }
    }

    /**
     * Opens the main sidebar once and attaches a batch of local files as project
     * references (open-project files) or embedded attachments (external files).
     */
    public static void attachFiles(List<File> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        AssistantTopComponent tc = openMainSidebar();
        if (tc != null) {
            tc.attachFiles(files);
        }
    }

    /**
     * Opens the main sidebar and attaches an open-project file as a project
     * reference in the composer attachments.
     */
    public static void showProjectFile(FileObject fo) {
        AssistantTopComponent tc = openMainSidebar();
        if (tc != null) {
            tc.attachProjectFile(fo);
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

    /** Whether the active sidebar session can accept an auxiliary prompt right now. */
    public static boolean canSendAuxiliaryPrompt() {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        return tc != null && tc.canSendAuxiliaryPrompt();
    }

    /**
     * Sends an auxiliary prompt through the active sidebar session without
     * activating or focusing the sidebar window.
     */
    public static boolean sendAuxiliaryPrompt(String prompt, String echoLabel) {
        return sendAuxiliaryPrompt(prompt, echoLabel, null);
    }

    /**
     * Sends an auxiliary prompt through the active sidebar session with an optional
     * EDT error callback invoked if the prompt RPC fails.
     */
    public static boolean sendAuxiliaryPrompt(String prompt, String echoLabel, Consumer<String> onError) {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        return tc != null && tc.sendAuxiliaryPrompt(prompt, echoLabel, onError);
    }

    /**
     * Stops the active turn through the sidebar so pending permissions and sidebar
     * streaming UI reset cleanly; falls back to {@link SessionControl#stopCurrentMessage()}
     * when no sidebar instance is available.
     */
    public static void stopActiveTurn() {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            tc.stopMessage();
            return;
        }
        SessionControl session = PlatformBridge.sessionControl();
        if (session != null) {
            session.stopCurrentMessage();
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
