package github.anandb.netbeans.ui.components.mdproject;

import java.net.URL;
import java.util.Collection;
import java.util.logging.Level;

import org.openide.filesystems.Repository;
import org.openide.util.Lookup;
import org.openide.util.lookup.ServiceProvider;

import github.anandb.netbeans.support.Logger;

/**
 * Dynamic read-only layer provider for the <em>Markdown Project</em> New Project wizard entry.
 *
 * <p>Contributes {@code mdproject-layer.xml} in memory only while enabled, so toggling or
 * uninstalling the plugin never writes files into {@code FileUtil.getConfigRoot()}.</p>
 */
@ServiceProvider(service = Repository.LayerProvider.class)
public final class MarkdownProjectLayer extends Repository.LayerProvider {

    private static final Logger LOG = Logger.from(MarkdownProjectLayer.class);
    private static final String LAYER = "mdproject-layer.xml";

    /** Test seam for observing or failing layer refresh calls. */
    private static volatile Runnable refreshForTest;

    private volatile boolean active;

    @Override
    protected void registerLayers(Collection<? super URL> context) {
        if (active) {
            URL url = MarkdownProjectLayer.class.getResource(LAYER);
            if (url != null) {
                context.add(url);
            }
        }
    }

    boolean isActive() {
        return active;
    }

    void setActive(boolean active) {
        if (this.active == active) {
            return;
        }
        if (active && MarkdownProjectLayer.class.getResource(LAYER) == null) {
            LOG.log(Level.WARNING, "Markdown project layer resource not found: {0}", LAYER);
            return;
        }
        boolean previous = this.active;
        this.active = active;
        try {
            refreshLayers();
        } catch (RuntimeException ex) {
            this.active = previous;
            LOG.log(Level.WARNING, "Could not refresh the Markdown project template layer", ex);
        }
    }

    private void refreshLayers() {
        Runnable override = refreshForTest;
        if (override != null) {
            override.run();
            return;
        }
        refresh();
    }

    static void setRefreshForTest(Runnable override) {
        refreshForTest = override;
    }

    static MarkdownProjectLayer find() {
        for (Repository.LayerProvider provider : Lookup.getDefault().lookupAll(Repository.LayerProvider.class)) {
            if (provider instanceof MarkdownProjectLayer layer) {
                return layer;
            }
        }
        return null;
    }
}
