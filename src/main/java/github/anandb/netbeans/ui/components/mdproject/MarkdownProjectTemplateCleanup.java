package github.anandb.netbeans.ui.components.mdproject;

import org.openide.modules.OnStop;

/**
 * Removes the Markdown project wizard entry from the writable user layer when the module
 * stops, so an uninstalled module leaves no template whose iterator class the New Project
 * wizard would fail to load.
 */
@OnStop
public final class MarkdownProjectTemplateCleanup implements Runnable {

    @Override
    public void run() {
        MarkdownProjectTemplate.cleanup();
    }
}
