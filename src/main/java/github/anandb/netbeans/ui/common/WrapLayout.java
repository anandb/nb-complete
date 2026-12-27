package github.anandb.netbeans.ui.common;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;

/**
 * A {@link FlowLayout} that wraps to the next row when the width runs out and reports the wrapped
 * height as its preferred height, so the parent allots room for every row.
 *
 * <p>The available width is the nearest ancestor's width that is already known; before the first
 * layout it is unbounded and everything sits on one row. Callers revalidate when their width
 * changes (the card does, through a resize listener).</p>
 */
public class WrapLayout extends FlowLayout {

    private static final long serialVersionUID = 1L;

    public WrapLayout(int align, int hgap, int vgap) {
        super(align, hgap, vgap);
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        return layoutSize(target, true);
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Dimension minimum = layoutSize(target, false);
        minimum.width -= getHgap() + 1;
        return minimum;
    }

    private Dimension layoutSize(Container target, boolean preferred) {
        synchronized (target.getTreeLock()) {
            int available = availableWidth(target);
            Insets insets = target.getInsets();
            int horizontalInsets = insets.left + insets.right + getHgap() * 2;
            int maxRowWidth = available - horizontalInsets;

            Dimension total = new Dimension(0, 0);
            int rowWidth = 0;
            int rowHeight = 0;
            for (int i = 0; i < target.getComponentCount(); i++) {
                Component component = target.getComponent(i);
                if (!component.isVisible()) {
                    continue;
                }
                Dimension size = preferred ? component.getPreferredSize() : component.getMinimumSize();
                if (rowWidth > 0 && rowWidth + size.width > maxRowWidth) {
                    addRow(total, rowWidth, rowHeight);
                    rowWidth = 0;
                    rowHeight = 0;
                }
                if (rowWidth > 0) {
                    rowWidth += getHgap();
                }
                rowWidth += size.width;
                rowHeight = Math.max(rowHeight, size.height);
            }
            addRow(total, rowWidth, rowHeight);

            total.width += horizontalInsets;
            total.height += insets.top + insets.bottom + getVgap() * 2;
            return total;
        }
    }

    /** The width of the nearest ancestor that already has one; unbounded before first layout. */
    private static int availableWidth(Container target) {
        if (target.getSize().width > 0) {
            return target.getSize().width;
        }
        int nestedInsets = 0;
        Container container = target.getParent();
        while (container != null && container.getSize().width == 0) {
            Insets ins = container.getInsets();
            nestedInsets += ins.left + ins.right;
            container = container.getParent();
        }
        if (container == null) {
            return Integer.MAX_VALUE;
        }
        Insets insets = container.getInsets();
        int inner = container.getSize().width - insets.left - insets.right - nestedInsets;
        return inner > 0 ? inner : Integer.MAX_VALUE;
    }

    private void addRow(Dimension total, int rowWidth, int rowHeight) {
        total.width = Math.max(total.width, rowWidth);
        if (total.height > 0) {
            total.height += getVgap();
        }
        total.height += rowHeight;
    }
}
