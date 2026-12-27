package github.anandb.netbeans.ui.components.diffviewer;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToolBar;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.openide.explorer.ExplorerManager;
import org.openide.nodes.Children;
import org.openide.nodes.Node;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;
import org.openide.windows.TopComponent;

import github.anandb.netbeans.support.BeanbotStashCleaner;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.EdtTestMethodExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Headless EDT tests for {@link GitRepositoryToolbarHook}. */
@ExtendWith(EdtTestMethodExtension.class)
class GitRepositoryToolbarHookTest {

    @TopComponent.Description(
            preferredID = "GitRepositories",
            persistenceType = TopComponent.PERSISTENCE_NEVER)
    private static final class FakeGitRepositoriesTopComponent extends TopComponent {
        private static final long serialVersionUID = 1L;
        final FakeBrowserPanel panel;

        FakeGitRepositoriesTopComponent(Node root, JTree tree) {
            setLayout(new BorderLayout());
            this.panel = new FakeBrowserPanel(root, tree);
            add(panel, BorderLayout.CENTER);
        }
    }

    private static final class FakeBrowserPanel extends JPanel implements ExplorerManager.Provider {
        private static final long serialVersionUID = 1L;
        final ExplorerManager manager = mock(ExplorerManager.class);
        final PropertyChangeSupport pcs = new PropertyChangeSupport(manager);
        final JToolBar toolbar = new JToolBar();
        final JTree tree;
        private Node rootContext;
        private Node[] selectedNodes = new Node[0];

        FakeBrowserPanel(Node root, JTree tree) {
            setLayout(new BorderLayout());
            this.rootContext = root;
            this.tree = tree;
            when(manager.getRootContext()).thenAnswer(inv -> rootContext);
            when(manager.getSelectedNodes()).thenAnswer(inv -> selectedNodes);
            doAnswer(inv -> {
                pcs.addPropertyChangeListener(inv.getArgument(0, PropertyChangeListener.class));
                return null;
            }).when(manager).addPropertyChangeListener(any(PropertyChangeListener.class));
            doAnswer(inv -> {
                pcs.removePropertyChangeListener(inv.getArgument(0, PropertyChangeListener.class));
                return null;
            }).when(manager).removePropertyChangeListener(any(PropertyChangeListener.class));
            add(toolbar, BorderLayout.PAGE_START);
            add(tree, BorderLayout.CENTER);
        }

        void selectNodes(Node... nodes) {
            Node[] old = this.selectedNodes;
            this.selectedNodes = nodes;
            pcs.firePropertyChange(ExplorerManager.PROP_SELECTED_NODES, old, nodes);
        }

        @Override
        public ExplorerManager getExplorerManager() {
            return manager;
        }
    }

    private static Node leafNode(String displayName, File repo) {
        return containerNode(displayName, repo);
    }

    private static Node containerNode(String displayName, File repo, Node... children) {
        Node node = mock(Node.class);
        Children ch = mock(Children.class);
        when(ch.getNodes()).thenReturn(children);
        when(node.getChildren()).thenReturn(ch);
        when(node.getDisplayName()).thenReturn(displayName);
        when(node.getLookup()).thenReturn(repo != null ? Lookups.singleton(repo) : Lookup.EMPTY);
        return node;
    }

    private static JTree sampleSwingTree() {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("root", true);
        DefaultMutableTreeNode repo = new DefaultMutableTreeNode("my-repo", true);
        DefaultMutableTreeNode branches = new DefaultMutableTreeNode("Branches", true);
        branches.add(new DefaultMutableTreeNode("main", false));
        branches.add(new DefaultMutableTreeNode("feature-login", false));
        DefaultMutableTreeNode stashes = new DefaultMutableTreeNode("Stashes", true);
        stashes.add(new DefaultMutableTreeNode("stash@{0}: beanbot: login fix", false));
        DefaultMutableTreeNode remotes = new DefaultMutableTreeNode("Remotes", true);
        remotes.add(new DefaultMutableTreeNode("origin", false));
        repo.add(branches);
        repo.add(stashes);
        repo.add(remotes);
        root.add(repo);
        JTree tree = new JTree(new DefaultTreeModel(root, true));
        tree.setRootVisible(false);
        tree.expandPath(new TreePath(new Object[]{root, repo}));
        tree.expandPath(new TreePath(new Object[]{root, repo, branches}));
        tree.expandPath(new TreePath(new Object[]{root, repo, stashes}));
        return tree;
    }

    private static Component findByName(Container root, String name) {
        for (Component c : root.getComponents()) {
            if (name.equals(c.getName())) {
                return c;
            }
            if (c instanceof Container nested) {
                Component found = findByName(nested, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void matchesGitRepositoriesByPreferredIdOrClassName() {
        assertTrue(GitRepositoryToolbarHook.matchesWindow("some.Other", "GitRepositories"));
        assertTrue(GitRepositoryToolbarHook.matchesWindow(
                "org.netbeans.modules.git.ui.repository.GitRepositoryTopComponent", null));
        assertFalse(GitRepositoryToolbarHook.matchesWindow("some.Other", "OtherWindow"));
        assertFalse(GitRepositoryToolbarHook.matchesWindow("some.Other", null));
    }

    @Test
    void patchInjectsControlsWithClearTooltipsAndIsIdempotent(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("repo1", repo));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();

        hook.patch(tc);
        int countAfterFirst = tc.panel.toolbar.getComponentCount();
        hook.patch(tc);

        assertEquals(countAfterFirst, tc.panel.toolbar.getComponentCount(), "patching must be idempotent");
        JButton diffBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.STASH_DIFF_BUTTON_NAME);
        JButton cleanBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
        JComboBox<?> retainCombo = (JComboBox<?>) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.RETAIN_COUNT_COMBO_NAME);
        JTextField filterField = (JTextField) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_FIELD_NAME);
        JButton clearBtn = (JButton) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_CLEAR_BUTTON_NAME);

        assertNotNull(diffBtn);
        assertNotNull(cleanBtn);
        assertNotNull(retainCombo);
        assertNotNull(filterField);
        assertNotNull(clearBtn);
        assertTrue(retainCombo.isEditable());
        assertEquals("10", retainCombo.getSelectedItem());
        assertFalse(clearBtn.isVisible());

        assertTrue(diffBtn.getToolTipText().contains("select a stash entry"));
        assertTrue(cleanBtn.getToolTipText().contains("Drop old beanbot backup stashes"));
        assertTrue(cleanBtn.getToolTipText().contains("<br>"),
                "Clean button tooltip should break onto two lines");
        assertTrue(retainCombo.getToolTipText().contains("most recent beanbot backup stashes"));
        assertTrue(filterField.getToolTipText().contains("expanded folders"));
        assertTrue(clearBtn.getToolTipText().contains("Clear"));

        int diffIdx = tc.panel.toolbar.getComponentIndex(diffBtn);
        int retainIdx = tc.panel.toolbar.getComponentIndex(retainCombo);
        int cleanIdx = tc.panel.toolbar.getComponentIndex(cleanBtn);
        int filterIdx = tc.panel.toolbar.getComponentIndex(
                findByName(tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_PANEL_NAME));
        assertTrue(diffIdx < retainIdx, "Stash Diff comes before retain combo");
        assertTrue(retainIdx < cleanIdx, "Delete/Clean button sits to the right of retain combo");
        assertTrue(cleanIdx < filterIdx, "Filter box sits to the right of Delete/Clean button");
        assertTrue(tc.panel.toolbar.getInsets().bottom >= 6,
                "Toolbar should have bottom padding separating it from the tree");
    }

    @Test
    void stashDiffButtonEnablesOnlyForSelectedStashAndOpensViewer(@TempDir Path tempDir) throws Exception {
        File repo = tempDir.toFile();
        Node branch = leafNode("main", repo);
        Node stash = leafNode("stash@{2}: beanbot: Foo.java", repo);
        Node root = containerNode("root", null, containerNode("repo1", repo, branch, stash));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());

        List<String> opened = new ArrayList<>();
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook(
                (dir, idx, name) -> opened.add(dir.getName() + "#" + idx + "#" + name),
                (dir, retain) -> new BeanbotStashCleaner.CleanResult(0, 0, 0, null),
                (title, msg) -> false,
                (msg, warn) -> { },
                status -> { },
                (cl, dir) -> { },
                Runnable::run);

        hook.patch(tc);
        JButton diffBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.STASH_DIFF_BUTTON_NAME);

        assertFalse(diffBtn.isEnabled());
        tc.panel.selectNodes(branch);
        assertFalse(diffBtn.isEnabled());
        assertTrue(diffBtn.getToolTipText().contains("select a stash entry"));

        tc.panel.selectNodes(stash);
        assertTrue(diffBtn.isEnabled());
        assertTrue(diffBtn.getToolTipText().contains("side-by-side Stash Diff Viewer"));

        diffBtn.doClick();
        assertEquals(List.of(repo.getName() + "#2#stash@{2}: beanbot: Foo.java"), opened);
    }

    @Test
    void cleanButtonResolvesSelectedRepoOrSoleRepoAndDisablesWhenAmbiguous(@TempDir Path tempDir) throws Exception {
        File repo1 = tempDir.resolve("alpha").toFile();
        File repo2 = tempDir.resolve("beta").toFile();
        repo1.mkdirs();
        repo2.mkdirs();
        Node branchInBeta = leafNode("main", repo2);
        Node root = containerNode("root", null,
                containerNode("alpha", repo1),
                containerNode("beta", repo2, branchInBeta));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();

        hook.patch(tc);
        JButton cleanBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
        JComboBox<?> retainCombo = (JComboBox<?>) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.RETAIN_COUNT_COMBO_NAME);

        assertFalse(cleanBtn.isEnabled(), "multi-repo with no selection disables Clean");
        assertFalse(retainCombo.isEnabled());
        assertTrue(cleanBtn.getToolTipText().contains("select a repository"));

        tc.panel.selectNodes(branchInBeta);
        assertTrue(cleanBtn.isEnabled());
        assertTrue(retainCombo.isEnabled());
        assertTrue(cleanBtn.getToolTipText().contains("beta"));
        assertTrue(cleanBtn.getToolTipText().contains("10"));
    }

    @Test
    void cleanButtonRejectsInvalidRetainCountWithoutPromptingOrRunning(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("repo1", repo));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());

        List<String> warnings = new ArrayList<>();
        AtomicInteger confirms = new AtomicInteger();
        AtomicInteger runs = new AtomicInteger();
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook(
                (dir, idx, name) -> { },
                (dir, retain) -> {
                    runs.incrementAndGet();
                    return new BeanbotStashCleaner.CleanResult(0, 0, 0, null);
                },
                (title, msg) -> {
                    confirms.incrementAndGet();
                    return true;
                },
                (msg, warn) -> warnings.add(msg),
                status -> { },
                (cl, dir) -> { },
                Runnable::run);

        hook.patch(tc);
        JButton cleanBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
        JComboBox<?> retainCombo = (JComboBox<?>) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.RETAIN_COUNT_COMBO_NAME);

        for (String bad : List.of("-1", "abc", "", "999999999999")) {
            retainCombo.setSelectedItem(bad);
            cleanBtn.doClick();
        }

        assertEquals(4, warnings.size());
        assertEquals(0, confirms.get());
        assertEquals(0, runs.get());
    }

    @Test
    void cleanButtonRequiresConfirmationAndRespectsCancelAndConfirm(@TempDir Path tempDir) {
        File repo = tempDir.resolve("my-project").toFile();
        repo.mkdirs();
        Node root = containerNode("root", null, containerNode("my-project", repo));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());

        AtomicReference<Boolean> answer = new AtomicReference<>(false);
        List<String> confirmMessages = new ArrayList<>();
        List<String> cleanCalls = new ArrayList<>();
        List<String> statuses = new ArrayList<>();
        AtomicInteger refreshes = new AtomicInteger();

        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook(
                (dir, idx, name) -> { },
                (dir, retain) -> {
                    cleanCalls.add(dir.getName() + ":" + retain);
                    return new BeanbotStashCleaner.CleanResult(12, 2, 10, null);
                },
                (title, msg) -> {
                    confirmMessages.add(msg);
                    return answer.get();
                },
                (msg, warn) -> { },
                statuses::add,
                (cl, dir) -> refreshes.incrementAndGet(),
                Runnable::run);

        hook.patch(tc);
        JButton cleanBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
        JComboBox<?> retainCombo = (JComboBox<?>) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.RETAIN_COUNT_COMBO_NAME);

        cleanBtn.doClick();
        assertEquals(1, confirmMessages.size());
        assertTrue(confirmMessages.get(0).contains("cannot be undone"));
        assertTrue(confirmMessages.get(0).contains("my-project"));
        assertTrue(cleanCalls.isEmpty(), "cancelled confirmation must not drop stashes");

        answer.set(true);
        cleanBtn.doClick();
        assertEquals(List.of("my-project:10"), cleanCalls);
        assertEquals(1, refreshes.get());
        assertEquals(1, statuses.size());
        assertTrue(statuses.get(0).contains("Dropped 2"));

        retainCombo.setSelectedItem("0");
        cleanBtn.doClick();
        assertTrue(confirmMessages.get(2).contains("all beanbot"));
        assertEquals(List.of("my-project:10", "my-project:0"), cleanCalls);
    }

    @Test
    void filterBoxFiltersExpandedTreeAndClearsViaClearButtonOrEscape(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("my-repo", repo));
        JTree tree = sampleSwingTree();
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, tree);
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();

        hook.patch(tc);
        JTextField filterField = (JTextField) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_FIELD_NAME);
        JButton clearBtn = (JButton) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_CLEAR_BUTTON_NAME);

        filterField.setText("login");
        assertTrue(clearBtn.isVisible());
        FilteringTreeModel model = (FilteringTreeModel) tree.getModel();
        assertTrue(model.isFiltering());
        DefaultMutableTreeNode rootNode = (DefaultMutableTreeNode) model.getRoot();
        DefaultMutableTreeNode repoNode = (DefaultMutableTreeNode) model.getChild(rootNode, 0);
        DefaultMutableTreeNode branchesNode = (DefaultMutableTreeNode) model.getChild(repoNode, 0);
        DefaultMutableTreeNode stashesNode = (DefaultMutableTreeNode) model.getChild(repoNode, 1);
        assertEquals(2, model.getChildCount(repoNode), "Branches and Stashes match; collapsed Remotes hidden");
        assertTrue(tree.isExpanded(new TreePath(new Object[]{rootNode, repoNode})),
                "repo node must remain expanded while filtering");
        assertTrue(tree.isExpanded(new TreePath(new Object[]{rootNode, repoNode, branchesNode})),
                "Branches node must remain expanded while filtering");
        assertTrue(tree.isExpanded(new TreePath(new Object[]{rootNode, repoNode, stashesNode})),
                "Stashes node must remain expanded while filtering");

        clearBtn.doClick();
        assertEquals("", filterField.getText());
        assertFalse(clearBtn.isVisible());
        assertFalse(model.isFiltering());
        assertEquals(3, model.getChildCount(repoNode));
        assertTrue(tree.isExpanded(new TreePath(new Object[]{rootNode, repoNode, stashesNode})),
                "Stashes node must remain expanded after clearing filter");

        filterField.setText("main");
        assertTrue(model.isFiltering());
        Action escapeAction = filterField.getActionMap().get("beanbot.clearFilter");
        assertNotNull(escapeAction);
        escapeAction.actionPerformed(new ActionEvent(filterField, ActionEvent.ACTION_PERFORMED, "escape"));
        assertEquals("", filterField.getText());
        assertFalse(model.isFiltering());
    }

    @Test
    void unpatchRestoresOriginalTreeModelAndRemovesInjectedControls(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("repo1", repo));
        JTree tree = sampleSwingTree();
        TreeModel originalModel = tree.getModel();
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, tree);
        JButton preExisting = new JButton("Native");
        tc.panel.toolbar.add(preExisting);
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();

        hook.patch(tc);
        assertTrue(tree.getModel() instanceof FilteringTreeModel);
        assertTrue(tc.panel.toolbar.getComponentCount() > 1);

        hook.unpatch(tc);

        assertSame(originalModel, tree.getModel());
        assertEquals(1, tc.panel.toolbar.getComponentCount());
        assertSame(preExisting, tc.panel.toolbar.getComponent(0));
        assertNull(findByName(tc.panel.toolbar, GitRepositoryToolbarHook.STASH_DIFF_BUTTON_NAME));
    }

    @Test
    void failSafeAbortRollsBackToolbarAndTreeModelAndStopsRetrying(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("repo1", repo));
        DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("root", true);
        DefaultMutableTreeNode childNode = new DefaultMutableTreeNode("repo1", true);
        childNode.add(new DefaultMutableTreeNode("main", false));
        rootNode.add(childNode);
        AtomicInteger callsAfterFailure = new AtomicInteger();
        TreeModel throwingModel = new DefaultTreeModel(rootNode, true) {
            private static final long serialVersionUID = 1L;
            boolean failOnRead;

            @Override
            public int getChildCount(Object parent) {
                if (failOnRead) {
                    throw new IllegalStateException("simulated NetBeans model failure");
                }
                return super.getChildCount(parent);
            }

            @Override
            public int getIndexOfChild(Object parent, Object child) {
                if (failOnRead) {
                    callsAfterFailure.incrementAndGet();
                }
                return super.getIndexOfChild(parent, child);
            }
        };
        JTree tree = new JTree(throwingModel);
        tree.expandPath(new TreePath(new Object[]{rootNode, childNode}));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, tree);
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();

        hook.patch(tc);
        assertFalse(hook.isAborted());
        assertTrue(tree.getModel() instanceof FilteringTreeModel);

        // Trigger a runtime failure inside FilteringTreeModel -> must abort & roll back cleanly.
        try {
            var field = throwingModel.getClass().getDeclaredField("failOnRead");
            field.setAccessible(true);
            field.setBoolean(throwingModel, true);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }

        JTextField filterField = (JTextField) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_FIELD_NAME);
        filterField.setText("anything");

        assertTrue(hook.isAborted());
        assertSame(throwingModel, tree.getModel(), "original TreeModel must be restored on abort");
        assertEquals(0, tc.panel.toolbar.getComponentCount(), "injected toolbar controls must be removed on abort");
        assertEquals(0, callsAfterFailure.get(),
                "must stop touching the rolled-back model immediately after abort");

        // Subsequent patch attempts after abort must be no-ops.
        hook.patch(tc);
        assertEquals(0, tc.panel.toolbar.getComponentCount());
        assertSame(throwingModel, tree.getModel());
    }

    @Test
    void cleanDialogsEscapeHtmlInRepoNameAndErrorMessage(@TempDir Path tempDir) {
        File repo = tempDir.resolve("a&b<repo>").toFile();
        repo.mkdirs();
        Node root = containerNode("root", null, containerNode("a&b<repo>", repo));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());

        List<String> confirms = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook(
                (dir, idx, name) -> { },
                (dir, retain) -> new BeanbotStashCleaner.CleanResult(
                        3, 1, 2, "fatal: <stash> & error"),
                (title, msg) -> {
                    confirms.add(msg);
                    return true;
                },
                (msg, warn) -> errors.add(msg),
                status -> { },
                (cl, dir) -> { },
                Runnable::run);

        hook.patch(tc);
        JButton cleanBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
        cleanBtn.doClick();

        assertEquals(1, confirms.size());
        assertTrue(confirms.get(0).contains("a&amp;b&lt;repo"));
        assertFalse(confirms.get(0).contains("<repo>"));
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("a&amp;b&lt;repo"));
        assertTrue(errors.get(0).contains("&lt;stash") && errors.get(0).contains("&amp; error"));
        assertFalse(errors.get(0).contains("<stash>"));
    }

    @Test
    void liveFilteredDelegateUpdatePreservesTreeSelection(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("my-repo", repo));
        JTree tree = sampleSwingTree();
        DefaultTreeModel delegate = (DefaultTreeModel) tree.getModel();
        DefaultMutableTreeNode rootNode = (DefaultMutableTreeNode) delegate.getRoot();
        DefaultMutableTreeNode repoNode = (DefaultMutableTreeNode) rootNode.getChildAt(0);
        DefaultMutableTreeNode branchesNode = (DefaultMutableTreeNode) repoNode.getChildAt(0);
        DefaultMutableTreeNode stashesNode = (DefaultMutableTreeNode) repoNode.getChildAt(1);
        DefaultMutableTreeNode stashLeaf = (DefaultMutableTreeNode) stashesNode.getChildAt(0);

        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, tree);
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();
        hook.patch(tc);

        JTextField filterField = (JTextField) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_FIELD_NAME);
        filterField.setText("login");

        TreePath stashPath = new TreePath(new Object[]{rootNode, repoNode, stashesNode, stashLeaf});
        tree.setSelectionPath(stashPath);
        assertEquals(stashPath, tree.getSelectionPath());

        delegate.insertNodeInto(new DefaultMutableTreeNode("login-extra", false), branchesNode, 0);

        assertEquals(stashPath, tree.getSelectionPath(),
                "live delegate update while filtered must preserve still-visible selection");
    }

    @Test
    void cleanTooltipReflectsInvalidRetainInputCleanly(@TempDir Path tempDir) {
        File repo = tempDir.toFile();
        Node root = containerNode("root", null, containerNode("repo1", repo));
        FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());
        GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();
        hook.patch(tc);

        JButton cleanBtn = (JButton) findByName(tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
        JComboBox<?> retainCombo = (JComboBox<?>) findByName(
                tc.panel.toolbar, GitRepositoryToolbarHook.RETAIN_COUNT_COMBO_NAME);

        retainCombo.setSelectedItem("");
        assertFalse(cleanBtn.getToolTipText().contains("keeping the 10 most recent"),
                "blank retain box must not falsely claim it will keep 10");
        assertTrue(cleanBtn.getToolTipText().contains("0 or greater"));

        retainCombo.setSelectedItem("abc");
        assertFalse(cleanBtn.getToolTipText().contains("keeping the abc most recent"));
        assertTrue(cleanBtn.getToolTipText().contains("0 or greater"));
    }

    @Test
    void toolbarIconsUsePluginToolbarIconSizeAndControlsDoNotClip(@TempDir Path tempDir) {
        int originalSize = PluginSettings.getToolbarIconSize();
        try {
            PluginSettings.setToolbarIconSize(28);
            File repo = tempDir.toFile();
            Node root = containerNode("root", null, containerNode("repo1", repo));
            FakeGitRepositoriesTopComponent tc = new FakeGitRepositoriesTopComponent(root, sampleSwingTree());
            GitRepositoryToolbarHook hook = new GitRepositoryToolbarHook();
            hook.patch(tc);

            JButton diffBtn = (JButton) findByName(
                    tc.panel.toolbar, GitRepositoryToolbarHook.STASH_DIFF_BUTTON_NAME);
            JButton cleanBtn = (JButton) findByName(
                    tc.panel.toolbar, GitRepositoryToolbarHook.CLEAN_STASHES_BUTTON_NAME);
            JComboBox<?> retainCombo = (JComboBox<?>) findByName(
                    tc.panel.toolbar, GitRepositoryToolbarHook.RETAIN_COUNT_COMBO_NAME);
            JPanel filterPanel = (JPanel) findByName(
                    tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_PANEL_NAME);
            JTextField filterField = (JTextField) findByName(
                    tc.panel.toolbar, GitRepositoryToolbarHook.FILTER_FIELD_NAME);

            assertEquals(28, diffBtn.getIcon().getIconWidth());
            assertEquals(28, cleanBtn.getIcon().getIconWidth());
            assertTrue(retainCombo.getPreferredSize().width >= 76,
                    "retain combo must be wide enough for digits plus dropdown arrow");
            assertTrue(filterPanel.getPreferredSize().height >= filterField.getPreferredSize().height,
                    "filter panel height must not clip text field");
        } finally {
            PluginSettings.setToolbarIconSize(originalSize);
        }
    }
}
