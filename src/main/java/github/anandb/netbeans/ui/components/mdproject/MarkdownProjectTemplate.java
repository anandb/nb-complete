package github.anandb.netbeans.ui.components.mdproject;


import java.io.IOException;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.prefs.PreferenceChangeListener;

import javax.swing.SwingUtilities;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.modules.OnStart;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.PrefStore;

/**
 * Keeps the <em>Markdown Project</em> entry in the New Project wizard in step with
 * <em>Enable Markdown Project Type</em>.
 *
 * <p>The wizard entry is served in memory through {@link MarkdownProjectLayer} rather than
 * {@code layer.xml} or {@code FileUtil.getConfigRoot()}: switching the option off unmounts the
 * dynamic layer without an IDE restart, and uninstalling the plugin leaves zero files behind in the
 * user's {@code config/} directory. Any legacy entry written to {@code config/} by an older release
 * is removed while the dynamic layer is inactive so {@code MultiFileSystem} deletes it cleanly
 * without writing {@code *_hidden} mask files.</p>
 */
@OnStart
public final class MarkdownProjectTemplate implements Runnable {

    private static final Logger LOG = Logger.from(MarkdownProjectTemplate.class);

    /** Category folder shown in the New Project wizard. */
    static final String CATEGORY = "Templates/Project/Coding Assistant";

    /** Layers the wizard iterates; the name is arbitrary but stable. */
    static final String ENTRY = "github-anandb-netbeans-ui-mdproject-MdProjectWizardIterator.instance";

    /**
     * Serialises the layer updates, and keeps them ordered: {@link #apply()}'s EDT branch must not
     * use the unlimited-parallelism default processor, or a quick disable/enable double-toggle
     * could land disable after enable and leave the entry unmounted while the preference says on.
     */
    static final RequestProcessor LAYER_EDITS =
            new RequestProcessor("Markdown project wizard entry", 1);

    /** Guards legacy userdir cleanup, dynamic layer toggles, and listener registration. */
    private static final Object LOCK = new Object();

    private static final PreferenceChangeListener LISTENER = evt -> {
        if (PreferenceKeys.ACTIONS_MARKDOWN_PROJECT.equals(evt.getKey())) {
            apply();
        }
    };

    private static PrefStore registeredStore;

    @Override
    public void run() {
        apply();
        registerListener(PlatformBridge.prefStoreSafe());
    }

    static void registerListener(PrefStore store) {
        if (store == null) {
            return;
        }
        synchronized (LOCK) {
            if (registeredStore == store) {
                return;
            }
            if (registeredStore != null) {
                try {
                    registeredStore.removeChangeListener(LISTENER);
                } catch (RuntimeException ex) {
                    LOG.log(Level.FINE, "Could not remove previous Markdown project preference listener", ex);
                }
            }
            store.addChangeListener(LISTENER);
            registeredStore = store;
        }
    }

    /** Mounts or unmounts the wizard entry for the current setting. Safe to call repeatedly. */
    static void apply() {
        if (SwingUtilities.isEventDispatchThread()) {
            // Layer refreshes and legacy file cleanup do filesystem work and must stay off the EDT.
            LAYER_EDITS.post(MarkdownProjectTemplate::applyNow);
            return;
        }
        applyNow();
    }

    private static void applyNow() {
        synchronized (LOCK) {
            MarkdownProjectLayer layer = MarkdownProjectLayer.find();
            boolean enabled = PluginSettings.isMarkdownProjectEnabled();
            if (layer == null) {
                cleanupLegacyUserLayer();
                LOG.log(Level.WARNING, "MarkdownProjectLayer is not registered in Lookup");
            } else if (enabled) {
                if (!layer.isActive()) {
                    cleanupLegacyUserLayer();
                    layer.setActive(true);
                }
            } else {
                layer.setActive(false);
                if (!layer.isActive()) {
                    cleanupLegacyUserLayer();
                }
            }
        }
        // The project manager caches "this directory is not a project" answers, and the factory
        // refuses every directory while the type is off: without this an existing folder that was
        // probed in the disabled state stays invisible after the option is switched back on.
        cacheClear().run();
    }

    /** The clear call, reroutable so tests can observe it (see {@link #setCacheClearForTest}). */
    private static Runnable cacheClear() {
        Runnable override = cacheClearForTest;
        return override != null ? override : MdProjectCache::clear;
    }

    /** Test seam only: a bare unit-test classpath has no project manager to observe. */
    private static volatile Runnable cacheClearForTest;

    static void setCacheClearForTest(Runnable override) {
        cacheClearForTest = override;
    }

    /** Test seam only: avoids booting NetBeans' module system inside Surefire tests. */
    private static volatile Supplier<FileObject> configRootForTest;

    static void setConfigRootForTest(Supplier<FileObject> override) {
        configRootForTest = override;
    }

    private static FileObject configRoot() {
        Supplier<FileObject> override = configRootForTest;
        return override != null ? override.get() : FileUtil.getConfigRoot();
    }

    /**
     * Removes any legacy userdir {@code config/} template written by older releases. Must only be
     * called while {@link MarkdownProjectLayer} is inactive so {@code MultiFileSystem} physically
     * deletes the userdir entry instead of masking a read-only back layer with {@code *_hidden}.
     */
    private static void cleanupLegacyUserLayer() {
        FileObject root = configRoot();
        FileObject folder = root != null ? root.getFileObject(CATEGORY) : null;
        if (folder == null) {
            return;
        }
        try {
            FileObject entry = folder.getFileObject(ENTRY);
            if (entry != null) {
                entry.delete();
            }
            // ...but a category with nothing left in it must not linger in the wizard.
            if (folder.getChildren().length == 0) {
                folder.delete();
            }
        } catch (IOException ex) {
            LOG.log(Level.WARNING, "Could not remove legacy Markdown project template from user config", ex);
        }
    }

    /**
     * Removes the wizard entry and an empty category when the module stops (see
     * {@link MarkdownProjectTemplateCleanup}), so an uninstalled module leaves no template whose
     * iterator class the New Project wizard would fail to load. Unmounts the dynamic layer first
     * so {@link #cleanupLegacyUserLayer()} keeps its documented precondition — the layer inactive
     * while the userdir entry is deleted — instead of masking it with a {@code *_hidden} file.
     */
    static void cleanup() {
        synchronized (LOCK) {
            MarkdownProjectLayer layer = MarkdownProjectLayer.find();
            if (layer != null && layer.isActive()) {
                layer.setActive(false);
            }
            cleanupLegacyUserLayer();
        }
    }
}
