package github.anandb.netbeans.ui.components.editor;


import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.PluginSettings;

import java.awt.Component;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.JPopupMenu;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A started hook must stay strongly reachable: the toolkit holds AWT listeners
 * weakly, so without the static holder the hook and its probe are GC-eligible
 * and popup injection silently stops mid-session.
 */
class PopupMenuHookTest {

    @Test
    void startedHookIsRetainedInLiveSet() {
        boolean previous = PluginSettings.isViewFileHistoryEnabled();
        PluginSettings.setViewFileHistoryEnabled(true);
        try {
            PopupMenuHook hook = new FakeHook();
            hook.run();
            assertTrue(PopupMenuHook.LIVE.contains(hook),
                    "started hook must be held strongly for the module lifetime");
        } finally {
            PluginSettings.setViewFileHistoryEnabled(previous);
        }
    }

    /** Minimal hook whose probe work is a no-op. */
    private static final class FakeHook extends PopupMenuHook {

        private final AtomicBoolean started = new AtomicBoolean();

        @Override
        protected AtomicBoolean startedFlag() {
            return started;
        }

        @Override
        protected String probeName() {
            return "fake";
        }

        @Override
        protected Predicate<Component> scope() {
            return component -> false;
        }

        @Override
        protected Predicate<JPopupMenu> accepts() {
            return popup -> false;
        }

        @Override
        protected Consumer<JPopupMenu> injectItem() {
            return popup -> { };
        }
    }
}
