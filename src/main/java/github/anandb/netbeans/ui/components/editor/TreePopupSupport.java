package github.anandb.netbeans.ui.components.editor;


import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JPopupMenu;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import org.openide.explorer.ExplorerManager;
import org.openide.nodes.Node;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.UIBundle;
import org.openide.util.NbBundle;

/**
 * Shared popup plumbing for explorer-tree context menus (Inspector, Test
 * Results). Row-selects the node under the cursor, builds a menu with
 * <b>Copy</b> and <b>Send to Assistant</b> plus caller-supplied extra items,
 * and shows it.
 */
final class TreePopupSupport {

    private TreePopupSupport() {
    }

    /**
     * @param e the mouse event (only popup triggers are processed)
     * @param tree the tree the menu is shown on
     * @param textBuilder converts the selected nodes into the text for
     *        Copy / Send to Assistant
     * @param extraItems optional builder for additional menu items, invoked
     *        only when the context-menu additions flag is enabled
     */
    static void showPopup(MouseEvent e, JTree tree,
            Function<Node[], String> textBuilder, Consumer<JPopupMenu> extraItems) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int row = tree.getRowForLocation(e.getX(), e.getY());
        if (row != -1 && !tree.isRowSelected(row)) {
            tree.setSelectionRow(row);
        }
        Node[] selected = ExplorerManager.find(tree).getSelectedNodes();
        if (selected.length == 0) {
            return;
        }
        final JPopupMenu menu = new JPopupMenu();
        // Extract the text lazily on menu action, not while building the popup,
        // so right-clicking a huge subtree (e.g. a large test suite) never
        // freezes the EDT.
        menu.add(new AbstractAction(NbBundle.getMessage(UIBundle.class, "CTL_Copy")) {
            @Override public void actionPerformed(ActionEvent ev) {
                Clipboard clip = Toolkit.getDefaultToolkit().getSystemClipboard();
                clip.setContents(new StringSelection(textBuilder.apply(selected)), null);
            }
        });
        AbstractAction send = new AbstractAction(
                NbBundle.getMessage(UIBundle.class, "CTL_SendToAssistantAction")) {
            @Override public void actionPerformed(ActionEvent ev) {
                String text = textBuilder.apply(selected);
                SwingUtilities.invokeLater(() -> AssistantTarget.showWithText(text));
            }
        };
        send.putValue(Action.SMALL_ICON, ThemeManager.getIcon("send-to-assistant.svg", 16));
        menu.add(send);
        if (extraItems != null) {
            extraItems.accept(menu);
        }
        menu.show(tree, e.getX(), e.getY());
    }
}
