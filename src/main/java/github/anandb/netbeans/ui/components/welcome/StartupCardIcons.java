package github.anandb.netbeans.ui.components.welcome;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

import javax.swing.Icon;

import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Painted vector icons for {@link StartupInfoBubble}. Drawn programmatically so
 * indicators scale cleanly and never depend on font glyphs that may render as boxes.
 */
final class StartupCardIcons {

    private StartupCardIcons() {
    }

    /** Filled green circle with a contrasting checkmark inside, for a ready session. */
    static Icon readyCheckCircle(Color circleColor, Color checkColor, int size) {
        return UIUtils.paintedIcon(size, circleColor, (g2, s) -> {
            g2.fill(new Ellipse2D.Double(1.0, 1.0, s - 2.0, s - 2.0));
            g2.setColor(checkColor);
            g2.setStroke(new BasicStroke(Math.max(1.5f, s * 0.12f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D check = new Path2D.Double();
            check.moveTo(s * 0.28, s * 0.52);
            check.lineTo(s * 0.44, s * 0.68);
            check.lineTo(s * 0.72, s * 0.35);
            g2.draw(check);
        });
    }

    /** Filled indicator dot for pending/starting/informational states. */
    static Icon filledDot(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) ->
                g2.fill(new Ellipse2D.Double(1.0, 1.0, s - 2.0, s - 2.0)));
    }

    /** Hollow neutral ring for unverified accepted items. */
    static Icon hollowDot(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            float stroke = Math.max(1.2f, s * 0.16f);
            double inset = 1.0 + stroke / 2.0;
            g2.setStroke(new BasicStroke(stroke));
            g2.draw(new Ellipse2D.Double(inset, inset, s - 2.0 * inset, s - 2.0 * inset));
        });
    }

    /** Circular exclamation indicator for failed or rejected states. */
    static Icon attentionMarker(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            float ringStroke = Math.max(1.2f, s * 0.095f);
            double inset = 1.0 + ringStroke / 2.0;
            g2.setStroke(new BasicStroke(ringStroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Ellipse2D.Double(inset, inset, s - 2.0 * inset, s - 2.0 * inset));

            double cx = s / 2.0;
            g2.setStroke(new BasicStroke(Math.max(1.3f, s * 0.105f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Line2D.Double(cx, s * 0.29, cx, s * 0.54));
            double r = Math.max(0.85, s * 0.065);
            g2.fill(new Ellipse2D.Double(cx - r, s * 0.71 - r, 2.0 * r, 2.0 * r));
        });
    }

    /** Stacked server rack icon for the MCP servers section and embedded server row. */
    static Icon serverStack(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            float stroke = Math.max(1.2f, s * 0.09f);
            g2.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            double x = s * 0.12;
            double w = s * 0.76;
            double h = s * 0.30;
            double r = s * 0.10;
            g2.draw(new RoundRectangle2D.Double(x, s * 0.14, w, h, r, r));
            g2.draw(new RoundRectangle2D.Double(x, s * 0.56, w, h, r, r));
            double dotR = Math.max(0.9, s * 0.06);
            g2.fill(new Ellipse2D.Double(s * 0.24 - dotR, s * 0.29 - dotR, dotR * 2, dotR * 2));
            g2.fill(new Ellipse2D.Double(s * 0.24 - dotR, s * 0.71 - dotR, dotR * 2, dotR * 2));
        });
    }

    /** Downward chevron indicating an expanded collapsible section. */
    static Icon chevronDown(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            g2.setStroke(new BasicStroke(Math.max(1.4f, s * 0.13f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D p = new Path2D.Double();
            p.moveTo(s * 0.22, s * 0.36);
            p.lineTo(s * 0.50, s * 0.64);
            p.lineTo(s * 0.78, s * 0.36);
            g2.draw(p);
        });
    }

    /** Rightward chevron indicating a collapsed collapsible section. */
    static Icon chevronRight(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            g2.setStroke(new BasicStroke(Math.max(1.4f, s * 0.13f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D p = new Path2D.Double();
            p.moveTo(s * 0.36, s * 0.22);
            p.lineTo(s * 0.64, s * 0.50);
            p.lineTo(s * 0.36, s * 0.78);
            g2.draw(p);
        });
    }

    /** Paper-plane outline for the startup prompt sent status row. */
    static Icon sendPlane(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            g2.setStroke(new BasicStroke(Math.max(1.2f, s * 0.09f),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D plane = new Path2D.Double();
            plane.moveTo(s * 0.86, s * 0.14);
            plane.lineTo(s * 0.14, s * 0.44);
            plane.lineTo(s * 0.44, s * 0.56);
            plane.lineTo(s * 0.56, s * 0.86);
            plane.closePath();
            g2.draw(plane);
            g2.draw(new Line2D.Double(s * 0.86, s * 0.14, s * 0.44, s * 0.56));
        });
    }

    /** Document outline icon for the context files section. */
    static Icon contextDocument(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D page = new Path2D.Double();
            page.moveTo(s * 0.18, s * 0.10);
            page.lineTo(s * 0.60, s * 0.10);
            page.lineTo(s * 0.82, s * 0.32);
            page.lineTo(s * 0.82, s * 0.90);
            page.lineTo(s * 0.18, s * 0.90);
            page.closePath();
            g2.draw(page);
            Path2D fold = new Path2D.Double();
            fold.moveTo(s * 0.60, s * 0.10);
            fold.lineTo(s * 0.60, s * 0.32);
            fold.lineTo(s * 0.82, s * 0.32);
            g2.draw(fold);
            g2.draw(new Line2D.Double(s * 0.33, s * 0.53, s * 0.67, s * 0.53));
            g2.draw(new Line2D.Double(s * 0.33, s * 0.72, s * 0.60, s * 0.72));
        });
    }

    /** Picture-frame outline icon for the external image tools section. */
    static Icon imageFrame(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new RoundRectangle2D.Double(
                    s * 0.10, s * 0.18, s * 0.80, s * 0.64, s * 0.12, s * 0.12));
            Path2D hills = new Path2D.Double();
            hills.moveTo(s * 0.18, s * 0.72);
            hills.lineTo(s * 0.40, s * 0.48);
            hills.lineTo(s * 0.58, s * 0.64);
            hills.lineTo(s * 0.70, s * 0.54);
            hills.lineTo(s * 0.84, s * 0.72);
            g2.draw(hills);
            g2.fill(new Ellipse2D.Double(s * 0.64, s * 0.28, s * 0.10, s * 0.10));
        });
    }

    /** Cube outline icon for the extensions section. */
    static Icon extensionsCube(Color color, int size) {
        return UIUtils.paintedIcon(size, color, (g2, s) -> {
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D top = new Path2D.Double();
            top.moveTo(s * 0.50, s * 0.10);
            top.lineTo(s * 0.88, s * 0.30);
            top.lineTo(s * 0.50, s * 0.50);
            top.lineTo(s * 0.12, s * 0.30);
            top.closePath();
            g2.draw(top);
            Path2D sides = new Path2D.Double();
            sides.moveTo(s * 0.12, s * 0.30);
            sides.lineTo(s * 0.12, s * 0.70);
            sides.lineTo(s * 0.50, s * 0.90);
            sides.lineTo(s * 0.88, s * 0.70);
            sides.lineTo(s * 0.88, s * 0.30);
            g2.draw(sides);
            g2.draw(new Line2D.Double(s * 0.50, s * 0.50, s * 0.50, s * 0.90));
        });
    }
}
