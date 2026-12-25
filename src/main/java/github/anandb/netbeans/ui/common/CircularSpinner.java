package github.anandb.netbeans.ui.common;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Small circular loading spinner painted with a rotating arc. The timer only
 * runs while the spinner is spinning and attached to a component hierarchy.
 */
public final class CircularSpinner extends JComponent {

    private static final int FRAME_MS = 40;
    private static final int STEP_DEGREES = 30;
    private static final int ARC_DEGREES = 270;

    private final int size;
    private final Timer timer;
    private int angle;
    private volatile boolean spinning;

    public CircularSpinner(int size) {
        this.size = size;
        setOpaque(false);
        setPreferredSize(new Dimension(size, size));
        setMaximumSize(new Dimension(size, size));
        timer = new Timer(FRAME_MS, e -> {
            angle = (angle + STEP_DEGREES) % 360;
            repaint();
        });
        timer.setRepeats(true);
    }

    /** Starts or stops the rotation. Safe from any thread. */
    public void setSpinning(boolean spinning) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setSpinning(spinning));
            return;
        }
        if (this.spinning == spinning) {
            return;
        }
        this.spinning = spinning;
        if (spinning && isDisplayable()) {
            timer.start();
        } else if (!spinning) {
            timer.stop();
        }
        repaint();
    }

    /** Whether the spinner is currently animating; exposed for tests. */
    public boolean isSpinning() {
        return spinning;
    }

    @Override
    public void addNotify() {
        super.addNotify();
        if (spinning) {
            timer.start();
        }
    }

    @Override
    public void removeNotify() {
        timer.stop();
        super.removeNotify();
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (!spinning) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            float stroke = Math.max(2f, size * 0.12f);
            g2.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            ColorTheme theme = ThemeManager.getCurrentTheme();
            Color accent = theme != null ? theme.accent() : null;
            Color fallback = getForeground();
            g2.setColor(accent != null ? accent : fallback != null ? fallback : Color.GRAY);
            int inset = (int) Math.ceil(stroke / 2f) + 1;
            int arcSize = size - 2 * inset;
            g2.drawArc(inset, inset, arcSize, arcSize, angle, ARC_DEGREES);
        } finally {
            g2.dispose();
        }
    }
}
