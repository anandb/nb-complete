package github.anandb.netbeans.ui.components.diffviewer;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.event.TreeModelEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;

import org.junit.jupiter.api.Test;
import org.openide.explorer.view.Visualizer;
import org.openide.nodes.AbstractNode;
import org.openide.nodes.Children;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Headless unit tests for {@link FilteringTreeModel}. */
class FilteringTreeModelTest {

    private static final class SampleTree {
        final DefaultMutableTreeNode root = new DefaultMutableTreeNode("root", true);
        final DefaultMutableTreeNode repo1 = new DefaultMutableTreeNode("repo1", true);
        final DefaultMutableTreeNode branches = new DefaultMutableTreeNode("Branches", true);
        final DefaultMutableTreeNode local = new DefaultMutableTreeNode("Local", true);
        final DefaultMutableTreeNode branchMain = new DefaultMutableTreeNode("main", false);
        final DefaultMutableTreeNode branchAuth = new DefaultMutableTreeNode("feature-auth", false);
        final DefaultMutableTreeNode tags = new DefaultMutableTreeNode("Tags", true);
        final DefaultMutableTreeNode tagV1 = new DefaultMutableTreeNode("v1.0.0", false);
        final DefaultMutableTreeNode stashes = new DefaultMutableTreeNode("Stashes", true);
        final DefaultMutableTreeNode stash0 = new DefaultMutableTreeNode("stash@{0}: beanbot: fix", false);
        final DefaultMutableTreeNode remotes = new DefaultMutableTreeNode("Remotes", true);
        final DefaultMutableTreeNode remoteOrigin = new DefaultMutableTreeNode("origin", false);
        final DefaultMutableTreeNode repo2 = new DefaultMutableTreeNode("repo2", true);
        final DefaultMutableTreeNode repo2Branches = new DefaultMutableTreeNode("Branches", true);
        final DefaultTreeModel delegate;

        SampleTree() {
            local.add(branchMain);
            local.add(branchAuth);
            branches.add(local);
            tags.add(tagV1);
            stashes.add(stash0);
            remotes.add(remoteOrigin);
            repo1.add(branches);
            repo1.add(tags);
            repo1.add(stashes);
            repo1.add(remotes);
            repo2.add(repo2Branches);
            root.add(repo1);
            root.add(repo2);
            delegate = new DefaultTreeModel(root, true);
        }

        TreePath path(Object... nodes) {
            return new TreePath(nodes);
        }

        Set<TreePath> repo1BranchesTagsStashesExpanded() {
            return Set.of(
                    path(root, repo1),
                    path(root, repo1, branches),
                    path(root, repo1, branches, local),
                    path(root, repo1, tags),
                    path(root, repo1, stashes));
        }
    }

    /** Spying delegate that rejects child queries on forbidden (collapsed) folders. */
    private static final class GuardedTreeModel implements TreeModel {
        private final TreeModel inner;
        private final Set<Object> forbidden;

        GuardedTreeModel(TreeModel inner, Set<Object> forbidden) {
            this.inner = inner;
            this.forbidden = forbidden;
        }

        @Override
        public Object getRoot() {
            return inner.getRoot();
        }

        @Override
        public Object getChild(Object parent, int index) {
            assertFalse(forbidden.contains(parent), "must not query children of collapsed node: " + parent);
            return inner.getChild(parent, index);
        }

        @Override
        public int getChildCount(Object parent) {
            assertFalse(forbidden.contains(parent), "must not query child count of collapsed node: " + parent);
            return inner.getChildCount(parent);
        }

        @Override
        public boolean isLeaf(Object node) {
            return inner.isLeaf(node);
        }

        @Override
        public void valueForPathChanged(TreePath path, Object newValue) {
            inner.valueForPathChanged(path, newValue);
        }

        @Override
        public int getIndexOfChild(Object parent, Object child) {
            return inner.getIndexOfChild(parent, child);
        }

        @Override
        public void addTreeModelListener(TreeModelListener l) {
            inner.addTreeModelListener(l);
        }

        @Override
        public void removeTreeModelListener(TreeModelListener l) {
            inner.removeTreeModelListener(l);
        }
    }

    @Test
    void unfilteredDelegatesDirectlyToUnderlyingModel() {
        SampleTree tree = new SampleTree();
        FilteringTreeModel model = new FilteringTreeModel(tree.delegate, () -> { }, ex -> { });

        assertFalse(model.isFiltering());
        assertSame(tree.delegate, model.delegate());
        assertSame(tree.root, model.getRoot());
        assertEquals(2, model.getChildCount(tree.root));
        assertSame(tree.repo1, model.getChild(tree.root, 0));
        assertSame(tree.repo2, model.getChild(tree.root, 1));
        assertEquals(1, model.getIndexOfChild(tree.root, tree.repo2));
        assertTrue(model.isLeaf(tree.branchMain));
        assertFalse(model.isLeaf(tree.local));
    }

    @Test
    void filtersOnlyExpandedSubtreesAndNeverQueriesCollapsedFolders() {
        SampleTree tree = new SampleTree();
        TreeModel guarded = new GuardedTreeModel(tree.delegate, Set.of(tree.remotes, tree.repo2));
        FilteringTreeModel model = new FilteringTreeModel(guarded, () -> { }, ex -> { });

        model.setFilter("AUTH", tree.repo1BranchesTagsStashesExpanded());

        assertTrue(model.isFiltering());
        assertEquals(1, model.getChildCount(tree.root));
        assertSame(tree.repo1, model.getChild(tree.root, 0));
        assertEquals(1, model.getChildCount(tree.repo1));
        assertSame(tree.branches, model.getChild(tree.repo1, 0));
        assertEquals(1, model.getChildCount(tree.branches));
        assertSame(tree.local, model.getChild(tree.branches, 0));
        assertEquals(1, model.getChildCount(tree.local));
        assertSame(tree.branchAuth, model.getChild(tree.local, 0));
        assertEquals(0, model.getIndexOfChild(tree.local, tree.branchAuth));
        assertEquals(-1, model.getIndexOfChild(tree.local, tree.branchMain));
    }

    @Test
    void matchesTruncatedStashViaShortDescription() {
        AbstractNode stashNode = new AbstractNode(Children.LEAF) {
            @Override
            public String getDisplayName() {
                return "stash@{0}: beanbot: truncated message...";
            }

            @Override
            public String getShortDescription() {
                return "beanbot: truncated message with needle-token at the end";
            }
        };
        TreeNode visualizer = Visualizer.findVisualizer(stashNode);
        String searchable = FilteringTreeModel.defaultSearchableText(visualizer);

        assertTrue(searchable.contains("stash@{0}"));
        assertTrue(searchable.contains("needle-token"));

        DefaultMutableTreeNode root = new DefaultMutableTreeNode("root", true);
        DefaultMutableTreeNode stashes = new DefaultMutableTreeNode("Stashes", true);
        DefaultMutableTreeNode leaf = new DefaultMutableTreeNode(visualizer, false);
        stashes.add(leaf);
        root.add(stashes);
        DefaultTreeModel delegate = new DefaultTreeModel(root, true);
        FilteringTreeModel model = new FilteringTreeModel(
                delegate,
                obj -> obj instanceof DefaultMutableTreeNode n
                        ? FilteringTreeModel.defaultSearchableText(n.getUserObject())
                        : FilteringTreeModel.defaultSearchableText(obj),
                obj -> false,
                () -> { },
                ex -> { });

        model.setFilter("NEEDLE-TOKEN", Set.of(new TreePath(new Object[]{root, stashes})));

        assertEquals(1, model.getChildCount(root));
        assertEquals(1, model.getChildCount(stashes));
        assertSame(leaf, model.getChild(stashes, 0));
    }

    @Test
    void retainsLoadingPlaceholderUnderExpandedFolderWhileFiltered() {
        SampleTree tree = new SampleTree();
        DefaultMutableTreeNode waitLeaf = new DefaultMutableTreeNode("Please wait...", false);
        tree.stashes.removeAllChildren();
        tree.stashes.add(waitLeaf);

        FilteringTreeModel model = new FilteringTreeModel(
                tree.delegate,
                Object::toString,
                node -> node == waitLeaf,
                () -> { },
                ex -> { });

        model.setFilter("auth", tree.repo1BranchesTagsStashesExpanded());

        assertEquals(2, model.getChildCount(tree.repo1), "Branches and loading Stashes stay visible");
        assertSame(tree.branches, model.getChild(tree.repo1, 0));
        assertSame(tree.stashes, model.getChild(tree.repo1, 1));
        assertEquals(1, model.getChildCount(tree.stashes));
        assertSame(waitLeaf, model.getChild(tree.stashes, 0));
    }

    @Test
    void filteringAndClearingUseFineGrainedEventsWithoutRootStructureReset() {
        SampleTree tree = new SampleTree();
        FilteringTreeModel model = new FilteringTreeModel(tree.delegate, () -> { }, ex -> { });
        AtomicInteger structureEvents = new AtomicInteger();
        AtomicInteger removedEvents = new AtomicInteger();
        AtomicInteger insertedEvents = new AtomicInteger();
        model.addTreeModelListener(new TreeModelListener() {
            @Override
            public void treeNodesChanged(TreeModelEvent e) {
            }

            @Override
            public void treeNodesInserted(TreeModelEvent e) {
                insertedEvents.incrementAndGet();
            }

            @Override
            public void treeNodesRemoved(TreeModelEvent e) {
                removedEvents.incrementAndGet();
            }

            @Override
            public void treeStructureChanged(TreeModelEvent e) {
                structureEvents.incrementAndGet();
            }
        });

        model.setFilter("auth", tree.repo1BranchesTagsStashesExpanded());
        assertEquals(1, model.getChildCount(tree.root));
        assertTrue(removedEvents.get() > 0, "filtering should emit treeNodesRemoved");
        assertEquals(0, structureEvents.get(), "filtering must not fire root treeStructureChanged");

        model.setFilter("", Set.of());

        assertFalse(model.isFiltering());
        assertEquals(2, model.getChildCount(tree.root));
        assertEquals(4, model.getChildCount(tree.repo1));
        assertTrue(insertedEvents.get() > 0, "clearing filter should emit treeNodesInserted");
        assertEquals(0, structureEvents.get(), "clearing filter must not fire root treeStructureChanged");
    }

    @Test
    void liveDelegateInsertAndRemoveUpdatesFilteredViewAndCallsRefreshHook() {
        SampleTree tree = new SampleTree();
        AtomicInteger refreshCalls = new AtomicInteger();
        FilteringTreeModel model = new FilteringTreeModel(
                tree.delegate, refreshCalls::incrementAndGet, ex -> { });

        model.setFilter("auth", tree.repo1BranchesTagsStashesExpanded());
        assertEquals(1, model.getChildCount(tree.local));

        DefaultMutableTreeNode secondAuth = new DefaultMutableTreeNode("feature-auth-2", false);
        tree.delegate.insertNodeInto(secondAuth, tree.local, tree.local.getChildCount());
        assertEquals(2, model.getChildCount(tree.local));
        assertSame(secondAuth, model.getChild(tree.local, 1));
        assertEquals(1, refreshCalls.get());

        tree.delegate.removeNodeFromParent(tree.branchAuth);
        assertEquals(1, model.getChildCount(tree.local));
        assertSame(secondAuth, model.getChild(tree.local, 0));
        assertEquals(2, refreshCalls.get());
    }

    @Test
    void delegateExceptionInvokesFailureHandlerWithoutRethrowing() {
        TreeModel throwing = new TreeModel() {
            @Override
            public Object getRoot() {
                return "root";
            }

            @Override
            public Object getChild(Object parent, int index) {
                throw new IllegalStateException("boom");
            }

            @Override
            public int getChildCount(Object parent) {
                throw new IllegalStateException("boom");
            }

            @Override
            public boolean isLeaf(Object node) {
                throw new IllegalStateException("boom");
            }

            @Override
            public void valueForPathChanged(TreePath path, Object newValue) {
            }

            @Override
            public int getIndexOfChild(Object parent, Object child) {
                throw new IllegalStateException("boom");
            }

            @Override
            public void addTreeModelListener(TreeModelListener l) {
            }

            @Override
            public void removeTreeModelListener(TreeModelListener l) {
            }
        };
        AtomicReference<Throwable> captured = new AtomicReference<>();
        FilteringTreeModel model = new FilteringTreeModel(throwing, () -> { }, captured::set);

        assertEquals(0, model.getChildCount("root"));
        assertNull(model.getChild("root", 0));
        assertTrue(model.isLeaf("root"));
        assertEquals(-1, model.getIndexOfChild("root", "x"));
        assertTrue(captured.get() instanceof IllegalStateException);
    }

    @Test
    void detachRemovesDelegateListener() {
        SampleTree tree = new SampleTree();
        FilteringTreeModel model = new FilteringTreeModel(tree.delegate, () -> { }, ex -> { });
        List<TreeModelEvent> received = new ArrayList<>();
        model.addTreeModelListener(new TreeModelListener() {
            @Override
            public void treeNodesChanged(TreeModelEvent e) {
                received.add(e);
            }

            @Override
            public void treeNodesInserted(TreeModelEvent e) {
                received.add(e);
            }

            @Override
            public void treeNodesRemoved(TreeModelEvent e) {
                received.add(e);
            }

            @Override
            public void treeStructureChanged(TreeModelEvent e) {
                received.add(e);
            }
        });

        model.detach();
        tree.delegate.insertNodeInto(new DefaultMutableTreeNode("extra", false), tree.local, 0);

        assertTrue(received.isEmpty());
    }
}
