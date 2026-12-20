package github.anandb.netbeans.ui.components.miniassistant;

import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import javax.swing.JPanel;

/**
 * Single-child host for the displayed bubble. Painting the children through a translucent
 * composite greys the previous answer out while the turn that superseded it is running,
 * without touching the bubble's own text or its copy behaviour.
 */
final class MiniAssistantResponseHost extends JPanel {

    /** Clearly inactive, still readable. */
    private static final float DIMMED_ALPHA = 0.4f;
    private boolean dimmed;

    MiniAssistantResponseHost() {
        super(new BorderLayout());
        setOpaque(false);
    }

    void setDimmed(boolean dimmed) {
        if (this.dimmed != dimmed) {
            this.dimmed = dimmed;
            repaint();
        }
    }

    @Override
    protected void paintChildren(Graphics g) {
        if (!dimmed) {
            super.paintChildren(g);
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, DIMMED_ALPHA));
        super.paintChildren(g2);
        g2.dispose();
    }
}
