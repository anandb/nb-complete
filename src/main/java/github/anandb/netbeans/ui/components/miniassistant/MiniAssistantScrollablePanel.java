package github.anandb.netbeans.ui.components.miniassistant;

import java.awt.Dimension;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import javax.swing.JPanel;
import javax.swing.JViewport;
import javax.swing.Scrollable;

import github.anandb.netbeans.support.PluginSettings;

/** Response pane content that tracks the viewport width and fills it while shorter. */
final class MiniAssistantScrollablePanel extends JPanel implements Scrollable {

    MiniAssistantScrollablePanel(LayoutManager layout) {
        super(layout);
    }

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle r, int o, int d) {
        return PluginSettings.getChatScrollSpeed();
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle r, int o, int d) {
        return 16;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        if (getParent() instanceof JViewport vp) {
            return getPreferredSize().height < vp.getHeight();
        }
        return false;
    }
}
