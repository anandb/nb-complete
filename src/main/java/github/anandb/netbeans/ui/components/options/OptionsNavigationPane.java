package github.anandb.netbeans.ui.components.options;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Rectangle;
import java.util.List;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.JViewport;
import javax.swing.Scrollable;
import javax.swing.ScrollPaneConstants;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;

import org.openide.util.NbBundle;

import github.anandb.netbeans.ui.UIBundle;

/**
 * Master/detail navigation shell: a category tree on the left and one settings page at a
 * time on the right.
 */
final class OptionsNavigationPane {

    record Page(String labelKey, String cardKey, JPanel section) {
    }

    record Category(String labelKey, List<Page> pages) {
    }

    /**
     * Trailing space inside the category tree, past its longest row. The tree sizes itself
     * from that preferred width, so a wider IDE font still fits and no horizontal scroll
     * bar is ever needed.
     */
    private static final int NAV_TRAILING_PADDING = 24;

    /** Room a settings page gets before it scrolls; the dialog can still be resized. */
    private static final int DETAIL_PREF_HEIGHT = 480;

    private final ScrollableCards detailCards = new ScrollableCards();
    private final JLabel detailHeader = new JLabel();
    private final JScrollPane detailScroll;
    private final JPanel body;

    OptionsNavigationPane(List<Category> categories) {
        for (Category category : categories) {
            for (Page page : category.pages()) {
                addCard(page.cardKey(), page.section());
            }
        }

        JTree tree = new JTree(buildNavModel(categories));
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setToggleClickCount(1);
        tree.setCellRenderer(new NavRenderer());
        tree.setBorder(new EmptyBorder(4, 4, 4, NAV_TRAILING_PADDING));
        for (int row = 0; row < tree.getRowCount(); row++) {
            tree.expandRow(row);
        }
        tree.addTreeSelectionListener(evt -> {
            Object last = tree.getLastSelectedPathComponent();
            if (last instanceof DefaultMutableTreeNode node
                    && node.getUserObject() instanceof NavNode nav && nav.cardKey() != null) {
                showPage(nav);
            }
        });

        JPanel navColumn = new JPanel(new BorderLayout(0, 4));
        navColumn.setOpaque(false);
        JLabel categoriesLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_Categories"));
        categoriesLabel.setFont(categoriesLabel.getFont().deriveFont(Font.BOLD));
        JPanel navHeader = new JPanel(new BorderLayout(4, 0));
        navHeader.setOpaque(false);
        navHeader.add(categoriesLabel, BorderLayout.WEST);
        navHeader.add(OptionsUiSupport.createScopeLegendIcon(), BorderLayout.EAST);
        navColumn.add(navHeader, BorderLayout.NORTH);
        JScrollPane navScroll = new JScrollPane(tree);
        navScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        navScroll.getVerticalScrollBar().setUnitIncrement(16);
        navColumn.add(navScroll, BorderLayout.CENTER);

        detailHeader.setFont(detailHeader.getFont().deriveFont(Font.BOLD,
                detailHeader.getFont().getSize2D() + 2f));
        detailScroll = new JScrollPane(detailCards,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        detailScroll.setBorder(null);
        // Width follows the widest page: squeezing a page clips its checkbox labels.
        detailScroll.setPreferredSize(new Dimension(
                detailCards.getPreferredSize().width, DETAIL_PREF_HEIGHT));
        detailScroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel detail = new JPanel(new BorderLayout(0, 6));
        detail.setOpaque(false);
        detail.setBorder(new EmptyBorder(0, 10, 0, 0));
        detail.add(detailHeader, BorderLayout.NORTH);
        detail.add(detailScroll, BorderLayout.CENTER);

        body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        body.add(navColumn, BorderLayout.WEST);
        body.add(detail, BorderLayout.CENTER);
        // A column of BoxLayout children shares one alignment line so the body spans the width.
        body.setAlignmentX(Component.CENTER_ALIGNMENT);
        body.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));

        selectFirstPage(tree);
    }

    JPanel component() {
        return body;
    }

    /** Category tree: three groups, each holding the pages a user opens by name. */
    private static DefaultMutableTreeNode buildNavModel(List<Category> categories) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode();
        for (Category category : categories) {
            root.add(categoryNode(category.labelKey(), category.pages()));
        }
        return root;
    }

    private static DefaultMutableTreeNode categoryNode(String labelKey, List<Page> pages) {
        DefaultMutableTreeNode node = new DefaultMutableTreeNode(
                new NavNode(NbBundle.getMessage(UIBundle.class, labelKey), null));
        for (Page page : pages) {
            node.add(new DefaultMutableTreeNode(
                    new NavNode(NbBundle.getMessage(UIBundle.class, page.labelKey()), page.cardKey())));
        }
        return node;
    }

    /** Registers one page with the card layout; the section keeps its own height. */
    private void addCard(String cardKey, JPanel section) {
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        // The MCP Servers page hosts the JSON editor; it claims the leftover vertical space
        // so the editor grows with the Options dialog instead of staying at its pref height.
        wrapper.add(section, "mcp".equals(cardKey) ? BorderLayout.CENTER : BorderLayout.NORTH);
        detailCards.add(wrapper, cardKey);
    }

    /** Shows the page and names it in the header above the detail pane. */
    private void showPage(NavNode nav) {
        detailHeader.setText(NbBundle.getMessage(UIBundle.class, "LBL_SettingsHeader", nav.label()));
        ((CardLayout) detailCards.getLayout()).show(detailCards, nav.cardKey());
        detailCards.revalidate();
        if (detailScroll != null) {
            detailScroll.getVerticalScrollBar().setValue(0);
        }
    }

    /** Selects the first page so the detail pane is never blank. */
    private static void selectFirstPage(JTree tree) {
        for (int row = 0; row < tree.getRowCount(); row++) {
            Object last = tree.getPathForRow(row).getLastPathComponent();
            if (last instanceof DefaultMutableTreeNode node
                    && node.getUserObject() instanceof NavNode nav && nav.cardKey() != null) {
                tree.setSelectionRow(row);
                return;
            }
        }
    }

    /** One tree entry: a category when {@code cardKey} is null, otherwise a settings page. */
    private record NavNode(String label, String cardKey) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** Card holder that tracks the viewport width, so the detail pane never scrolls sideways. */
    private static final class ScrollableCards extends JPanel implements Scrollable {
        ScrollableCards() {
            super(new CardLayout());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16 * 4;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            Container parent = getParent();
            return parent instanceof JViewport viewport && getPreferredSize().height <= viewport.getHeight();
        }
    }

    /** Category rows are bold; page rows are plain. Neither carries an icon. */
    private static final class NavRenderer extends DefaultTreeCellRenderer {
        NavRenderer() {
            setLeafIcon(null);
            setOpenIcon(null);
            setClosedIcon(null);
        }

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected,
                boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
            if (value instanceof DefaultMutableTreeNode node
                    && node.getUserObject() instanceof NavNode nav) {
                setText(nav.label());
                setFont(navFont(tree, nav.cardKey() == null));
            }
            return this;
        }

        private static Font navFont(JTree tree, boolean bold) {
            Font base = UIManager.getFont("Tree.font");
            if (base == null) {
                base = tree.getFont();
            }
            return base.deriveFont(bold ? Font.BOLD : Font.PLAIN);
        }
    }
}
