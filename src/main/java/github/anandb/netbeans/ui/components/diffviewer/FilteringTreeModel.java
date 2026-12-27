package github.anandb.netbeans.ui.components.diffviewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.swing.event.TreeModelEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;

import org.openide.explorer.view.Visualizer;
import org.openide.nodes.Node;

/**
 * In-place filtering {@link TreeModel} wrapper around NetBeans' {@code NodeTreeModel}.
 * Preserves the delegate's original {@code VisualizerNode} instances so NetBeans
 * selection, right-click actions, and {@code ExplorerManager} lookups continue to work
 * unchanged, while filtering only inside already-expanded subtrees and emitting
 * fine-grained {@code treeNodesRemoved}/{@code treeNodesInserted} diffs so expanded
 * branches stay open while typing.
 */
final class FilteringTreeModel implements TreeModel {

    private final TreeModel delegate;
    private final Function<Object, String> searchableTextExtractor;
    private final Predicate<Object> loadingPlaceholderPredicate;
    private final Runnable beforeFilteredRefresh;
    private final Runnable onFilteredRefresh;
    private final Consumer<Throwable> failureHandler;
    private final CopyOnWriteArrayList<TreeModelListener> listeners = new CopyOnWriteArrayList<>();
    private final TreeModelListener delegateListener = new DelegateListener();

    private String normalizedQuery = "";
    private Set<TreePath> expandedSnapshot = Set.of();
    private Map<Object, List<Object>> filteredChildren = new HashMap<>();
    private boolean detached;

    FilteringTreeModel(
            TreeModel delegate,
            Runnable onFilteredRefresh,
            Consumer<Throwable> failureHandler) {
        this(delegate, FilteringTreeModel::defaultSearchableText,
                FilteringTreeModel::defaultIsLoadingPlaceholder,
                () -> { }, onFilteredRefresh, failureHandler);
    }

    FilteringTreeModel(
            TreeModel delegate,
            Runnable beforeFilteredRefresh,
            Runnable onFilteredRefresh,
            Consumer<Throwable> failureHandler) {
        this(delegate, FilteringTreeModel::defaultSearchableText,
                FilteringTreeModel::defaultIsLoadingPlaceholder,
                beforeFilteredRefresh, onFilteredRefresh, failureHandler);
    }

    FilteringTreeModel(
            TreeModel delegate,
            Function<Object, String> searchableTextExtractor,
            Predicate<Object> loadingPlaceholderPredicate,
            Runnable onFilteredRefresh,
            Consumer<Throwable> failureHandler) {
        this(delegate, searchableTextExtractor, loadingPlaceholderPredicate,
                () -> { }, onFilteredRefresh, failureHandler);
    }

    FilteringTreeModel(
            TreeModel delegate,
            Function<Object, String> searchableTextExtractor,
            Predicate<Object> loadingPlaceholderPredicate,
            Runnable beforeFilteredRefresh,
            Runnable onFilteredRefresh,
            Consumer<Throwable> failureHandler) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.searchableTextExtractor = Objects.requireNonNull(searchableTextExtractor, "searchableTextExtractor");
        this.loadingPlaceholderPredicate = Objects.requireNonNull(
                loadingPlaceholderPredicate, "loadingPlaceholderPredicate");
        this.beforeFilteredRefresh = beforeFilteredRefresh != null ? beforeFilteredRefresh : () -> { };
        this.onFilteredRefresh = onFilteredRefresh != null ? onFilteredRefresh : () -> { };
        this.failureHandler = failureHandler != null ? failureHandler : ex -> { };
        this.delegate.addTreeModelListener(delegateListener);
    }

    TreeModel delegate() {
        return delegate;
    }

    boolean isFiltering() {
        return !normalizedQuery.isEmpty();
    }

    void setFilter(String query, Set<TreePath> expandedPaths) {
        try {
            boolean wasFiltering = isFiltering();
            Set<TreePath> previousExpanded = this.expandedSnapshot;
            String trimmed = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            Object root = delegate.getRoot();
            if (trimmed.isEmpty()) {
                if (!wasFiltering) {
                    return;
                }
                if (root != null) {
                    Map<Object, List<Object>> fullMap = snapshotUnfilteredChildren(root, previousExpanded);
                    applyDiff(root, new TreePath(root), previousExpanded, fullMap);
                }
                this.normalizedQuery = "";
                this.expandedSnapshot = Set.of();
                this.filteredChildren = new HashMap<>();
                return;
            }

            Set<TreePath> nextExpanded = expandedPaths == null
                    ? Set.of() : new HashSet<>(expandedPaths);
            if (!wasFiltering && root != null) {
                this.filteredChildren = snapshotUnfilteredChildren(root, nextExpanded);
            }
            this.normalizedQuery = trimmed;
            this.expandedSnapshot = nextExpanded;
            if (root != null) {
                Map<Object, List<Object>> targetMap = buildFilteredMap(root, nextExpanded);
                applyDiff(root, new TreePath(root), nextExpanded, targetMap);
            }
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
        }
    }

    void detach() {
        if (detached) {
            return;
        }
        detached = true;
        try {
            delegate.removeTreeModelListener(delegateListener);
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
        }
        listeners.clear();
    }

    @Override
    public Object getRoot() {
        try {
            return delegate.getRoot();
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
            return null;
        }
    }

    @Override
    public Object getChild(Object parent, int index) {
        try {
            if (!isFiltering()) {
                return delegate.getChild(parent, index);
            }
            List<Object> children = filteredChildren.get(parent);
            if (children == null || index < 0 || index >= children.size()) {
                return null;
            }
            return children.get(index);
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
            return null;
        }
    }

    @Override
    public int getChildCount(Object parent) {
        try {
            if (!isFiltering()) {
                return delegate.getChildCount(parent);
            }
            List<Object> children = filteredChildren.get(parent);
            return children == null ? 0 : children.size();
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
            return 0;
        }
    }

    @Override
    public boolean isLeaf(Object node) {
        try {
            return delegate.isLeaf(node);
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
            return true;
        }
    }

    @Override
    public void valueForPathChanged(TreePath path, Object newValue) {
        try {
            delegate.valueForPathChanged(path, newValue);
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
        }
    }

    @Override
    public int getIndexOfChild(Object parent, Object child) {
        try {
            if (parent == null || child == null) {
                return -1;
            }
            if (!isFiltering()) {
                return delegate.getIndexOfChild(parent, child);
            }
            List<Object> children = filteredChildren.get(parent);
            if (children == null) {
                return -1;
            }
            for (int i = 0; i < children.size(); i++) {
                if (Objects.equals(children.get(i), child)) {
                    return i;
                }
            }
            return -1;
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
            return -1;
        }
    }

    @Override
    public void addTreeModelListener(TreeModelListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    @Override
    public void removeTreeModelListener(TreeModelListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    /**
     * Extracts plain searchable text from a NetBeans {@code VisualizerNode} (combining
     * {@link Node#getDisplayName()} and {@link Node#getShortDescription()} so messages
     * truncated by NetBeans past 75 characters remain searchable).
     */
    static String defaultSearchableText(Object treeNode) {
        if (treeNode == null) {
            return "";
        }
        Node node = tryFindNode(treeNode);
        if (node == null || node == Node.EMPTY) {
            return treeNode.toString();
        }
        String display = node.getDisplayName();
        String description = node.getShortDescription();
        if (description == null || description.isBlank() || description.equals(display)) {
            return display != null ? display : "";
        }
        return (display != null ? display : "") + '\n' + description;
    }

    /** Detects NetBeans async loading placeholder nodes ({@code WaitNode}). */
    static boolean defaultIsLoadingPlaceholder(Object treeNode) {
        if (treeNode == null) {
            return false;
        }
        Node node = tryFindNode(treeNode);
        return node != null && node != Node.EMPTY && node.getClass().getSimpleName().contains("Wait");
    }

    private static Node tryFindNode(Object treeNode) {
        if (treeNode instanceof Node node) {
            return node;
        }
        try {
            return Visualizer.findNode(treeNode);
        } catch (ClassCastException ex) {
            return null;
        }
    }

    private Map<Object, List<Object>> snapshotUnfilteredChildren(Object root, Set<TreePath> expanded) {
        Map<Object, List<Object>> snapshot = new HashMap<>();
        collectUnfilteredChildren(root, new TreePath(root), expanded, snapshot);
        return snapshot;
    }

    private void collectUnfilteredChildren(
            Object parent, TreePath parentPath, Set<TreePath> expanded, Map<Object, List<Object>> target) {
        int count = delegate.getChildCount(parent);
        List<Object> children = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Object child = delegate.getChild(parent, i);
            if (child == null) {
                continue;
            }
            children.add(child);
            if (!delegate.isLeaf(child)) {
                TreePath childPath = parentPath.pathByAddingChild(child);
                if (expanded.contains(childPath)) {
                    collectUnfilteredChildren(child, childPath, expanded, target);
                }
            }
        }
        target.put(parent, children.isEmpty()
                ? Collections.emptyList() : Collections.unmodifiableList(children));
    }

    private Map<Object, List<Object>> buildFilteredMap(Object root, Set<TreePath> expanded) {
        Map<Object, List<Object>> rebuilt = new HashMap<>();
        collectVisibleChildren(root, new TreePath(root), expanded, rebuilt);
        return rebuilt;
    }

    private List<Object> collectVisibleChildren(
            Object parent, TreePath parentPath, Set<TreePath> expanded, Map<Object, List<Object>> target) {
        int count = delegate.getChildCount(parent);
        List<Object> visible = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Object child = delegate.getChild(parent, i);
            if (child == null) {
                continue;
            }
            if (delegate.isLeaf(child)) {
                if (loadingPlaceholderPredicate.test(child) || matchesQuery(child)) {
                    visible.add(child);
                }
            } else {
                TreePath childPath = parentPath.pathByAddingChild(child);
                if (expanded.contains(childPath)) {
                    List<Object> descendants = collectVisibleChildren(child, childPath, expanded, target);
                    if (!descendants.isEmpty()) {
                        visible.add(child);
                    }
                }
            }
        }
        List<Object> stored = visible.isEmpty()
                ? Collections.emptyList() : Collections.unmodifiableList(visible);
        target.put(parent, stored);
        return stored;
    }

    private void applyDiff(
            Object parent,
            TreePath parentPath,
            Set<TreePath> expanded,
            Map<Object, List<Object>> targetMap) {
        List<Object> oldList = filteredChildren.getOrDefault(parent, Collections.emptyList());
        List<Object> newList = targetMap.getOrDefault(parent, Collections.emptyList());
        if (oldList.equals(newList)) {
            for (Object child : newList) {
                TreePath childPath = parentPath.pathByAddingChild(child);
                if (expanded.contains(childPath)) {
                    applyDiff(child, childPath, expanded, targetMap);
                }
            }
            return;
        }

        Set<Object> newSet = new HashSet<>(newList);
        List<Integer> removedIndices = new ArrayList<>();
        List<Object> removedNodes = new ArrayList<>();
        List<Object> surviving = new ArrayList<>();
        for (int i = 0; i < oldList.size(); i++) {
            Object item = oldList.get(i);
            if (newSet.contains(item)) {
                surviving.add(item);
            } else {
                removedIndices.add(i);
                removedNodes.add(item);
            }
        }

        if (!isSubsequence(surviving, newList)) {
            copySubtree(parent, targetMap);
            fireStructureChanged(parentPath);
            return;
        }

        if (!removedIndices.isEmpty()) {
            filteredChildren.put(parent, Collections.unmodifiableList(surviving));
            fireNodesRemoved(parentPath, toIntArray(removedIndices), removedNodes.toArray());
        }

        Set<Object> survivingSet = new HashSet<>(surviving);
        List<Integer> insertedIndices = new ArrayList<>();
        List<Object> insertedNodes = new ArrayList<>();
        for (int i = 0; i < newList.size(); i++) {
            Object item = newList.get(i);
            if (!survivingSet.contains(item)) {
                insertedIndices.add(i);
                insertedNodes.add(item);
                copySubtree(item, targetMap);
            }
        }

        filteredChildren.put(parent, newList);
        if (!insertedIndices.isEmpty()) {
            fireNodesInserted(parentPath, toIntArray(insertedIndices), insertedNodes.toArray());
        }

        for (Object child : surviving) {
            TreePath childPath = parentPath.pathByAddingChild(child);
            if (expanded.contains(childPath)) {
                applyDiff(child, childPath, expanded, targetMap);
            }
        }
    }

    private void copySubtree(Object node, Map<Object, List<Object>> source) {
        List<Object> children = source.get(node);
        if (children == null) {
            filteredChildren.remove(node);
            return;
        }
        filteredChildren.put(node, children);
        for (Object child : children) {
            copySubtree(child, source);
        }
    }

    private static boolean isSubsequence(List<Object> sub, List<Object> full) {
        int idx = 0;
        for (Object item : full) {
            if (idx < sub.size() && Objects.equals(sub.get(idx), item)) {
                idx++;
            }
        }
        return idx == sub.size();
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] arr = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }

    private boolean matchesQuery(Object treeNode) {
        String text = searchableTextExtractor.apply(treeNode);
        return text != null && text.toLowerCase(Locale.ROOT).contains(normalizedQuery);
    }

    private void fireNodesRemoved(TreePath parentPath, int[] indices, Object[] children) {
        TreeModelEvent event = new TreeModelEvent(this, parentPath, indices, children);
        for (TreeModelListener listener : listeners) {
            listener.treeNodesRemoved(event);
        }
    }

    private void fireNodesInserted(TreePath parentPath, int[] indices, Object[] children) {
        TreeModelEvent event = new TreeModelEvent(this, parentPath, indices, children);
        for (TreeModelListener listener : listeners) {
            listener.treeNodesInserted(event);
        }
    }

    private void fireStructureChanged(TreePath path) {
        TreeModelEvent event = new TreeModelEvent(this, path);
        for (TreeModelListener listener : listeners) {
            listener.treeStructureChanged(event);
        }
    }

    private TreeModelEvent retarget(TreeModelEvent event) {
        return new TreeModelEvent(this, event.getTreePath(),
                event.getChildIndices(), event.getChildren());
    }

    private void handleDelegateUpdate(Runnable forwardWhenUnfiltered) {
        if (detached) {
            return;
        }
        try {
            if (!isFiltering()) {
                forwardWhenUnfiltered.run();
                return;
            }
            Object root = delegate.getRoot();
            if (root != null) {
                Map<Object, List<Object>> targetMap = buildFilteredMap(root, expandedSnapshot);
                beforeFilteredRefresh.run();
                applyDiff(root, new TreePath(root), expandedSnapshot, targetMap);
            }
            onFilteredRefresh.run();
        } catch (RuntimeException | LinkageError ex) {
            reportFailure(ex);
        }
    }

    private void reportFailure(Throwable ex) {
        try {
            failureHandler.accept(ex);
        } catch (RuntimeException | LinkageError ignored) {
            // Never propagate a secondary failure back onto the EDT.
        }
    }

    private final class DelegateListener implements TreeModelListener {

        @Override
        public void treeNodesChanged(TreeModelEvent e) {
            handleDelegateUpdate(() -> {
                TreeModelEvent evt = retarget(e);
                for (TreeModelListener l : listeners) {
                    l.treeNodesChanged(evt);
                }
            });
        }

        @Override
        public void treeNodesInserted(TreeModelEvent e) {
            handleDelegateUpdate(() -> {
                TreeModelEvent evt = retarget(e);
                for (TreeModelListener l : listeners) {
                    l.treeNodesInserted(evt);
                }
            });
        }

        @Override
        public void treeNodesRemoved(TreeModelEvent e) {
            handleDelegateUpdate(() -> {
                TreeModelEvent evt = retarget(e);
                for (TreeModelListener l : listeners) {
                    l.treeNodesRemoved(evt);
                }
            });
        }

        @Override
        public void treeStructureChanged(TreeModelEvent e) {
            handleDelegateUpdate(() -> {
                TreeModelEvent evt = retarget(e);
                for (TreeModelListener l : listeners) {
                    l.treeStructureChanged(evt);
                }
            });
        }
    }
}
