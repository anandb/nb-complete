package github.anandb.netbeans.ui.components.diffviewer;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToolBar;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.awt.StatusDisplayer;
import org.openide.explorer.ExplorerManager;
import org.openide.modules.OnStart;
import org.openide.nodes.Node;
import org.openide.util.ImageUtilities;
import org.openide.util.RequestProcessor;
import org.openide.windows.TopComponent;

import github.anandb.netbeans.pattern.StashNamePattern;
import github.anandb.netbeans.pattern.StashRefPattern;
import github.anandb.netbeans.support.BeanbotStashCleaner;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.XmlUtils;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Runtime Swing hook that populates NetBeans' empty {@code ControlToolbar} inside the
 * Git Repository Browser ({@code GitRepositories}) with:
 * <ul>
 * <li>a <b>Stash Diff</b> button enabled when a stash entry is selected,</li>
 * <li>a <b>Clean BeanBot Stashes</b> button paired with an inline retain-count combo box
 * (default {@code 10}) and an irreversible-action confirmation dialog, and</li>
 * <li>an in-place <b>Filter</b> box that filters any currently expanded parts of the
 * browser tree without loading collapsed folders.</li>
 * </ul>
 *
 * <p>Controlled live by {@link PluginSettings#isStashDiffEnabled()}. On any unexpected
 * exception during startup, patching, filtering, or callbacks, the hook rolls back to
 * NetBeans' untouched defaults and aborts permanently for the session so it cannot crash
 * or disrupt the IDE.</p>
 */
@OnStart
public final class GitRepositoryToolbarHook
        implements Runnable, PropertyChangeListener, PreferenceChangeListener {

    static final String GIT_REPOSITORIES_TC_ID = "GitRepositories"; // NOI18N
    static final String GIT_REPOSITORIES_TC_CLASS =
            "org.netbeans.modules.git.ui.repository.GitRepositoryTopComponent"; // NOI18N

    static final String COMPONENT_PREFIX = "beanbot.gitRepoBrowser."; // NOI18N
    static final String STASH_DIFF_BUTTON_NAME = COMPONENT_PREFIX + "stashDiff"; // NOI18N
    static final String CLEAN_STASHES_BUTTON_NAME = COMPONENT_PREFIX + "cleanStashes"; // NOI18N
    static final String RETAIN_COUNT_COMBO_NAME = COMPONENT_PREFIX + "retainCount"; // NOI18N
    static final String CLEAN_SEPARATOR_NAME = COMPONENT_PREFIX + "cleanSeparator"; // NOI18N
    static final String SEPARATOR_NAME = COMPONENT_PREFIX + "separator"; // NOI18N
    static final String FILTER_PANEL_NAME = COMPONENT_PREFIX + "filterPanel"; // NOI18N
    static final String FILTER_FIELD_NAME = COMPONENT_PREFIX + "filterField"; // NOI18N
    static final String FILTER_CLEAR_BUTTON_NAME = COMPONENT_PREFIX + "filterClear"; // NOI18N

    private static final String CLEAR_FILTER_ACTION_KEY = "beanbot.clearFilter"; // NOI18N
    private static final String[] RETAIN_PRESETS = {"0", "5", "10", "20", "50"};
    private static final String DEFAULT_RETAIN = "10";
    private static final int CLEAR_MIN_ICON_SIZE = 14;
    private static final int RETAIN_MIN_WIDTH_PX = 76;
    private static final int FILTER_MIN_WIDTH_PX = 120;
    private static final int FILTER_PREF_WIDTH_PX = 180;
    private static final int FILTER_MAX_WIDTH_PX = 280;
    private static final int SEPARATOR_GAP_PX = 10;
    private static final int TOOLBAR_PAD_TOP_PX = 2;
    private static final int TOOLBAR_PAD_SIDE_PX = 4;
    private static final int TOOLBAR_PAD_BOTTOM_PX = 6;

    private static final Logger LOG = Logger.from(GitRepositoryToolbarHook.class);
    private static final RequestProcessor CLEAN_RP = new RequestProcessor("GitRepoToolbar-clean", 1);

    @FunctionalInterface
    interface StashDiffOpener {
        void open(File repoDir, int stashIndex, String displayName);
    }

    @FunctionalInterface
    interface StashCleanRunner {
        BeanbotStashCleaner.CleanResult clean(File repoDir, int retainCount);
    }

    @FunctionalInterface
    interface ConfirmPrompter {
        boolean confirm(String title, String message);
    }

    @FunctionalInterface
    interface MessageNotifier {
        void show(String message, boolean warning);
    }

    @FunctionalInterface
    interface StatusReporter {
        void report(String statusText);
    }

    @FunctionalInterface
    interface StashRefresher {
        void refresh(ClassLoader loader, File repoDir);
    }

    record SelectedStash(File repoDir, int index, String displayName) {
    }

    private final StashDiffOpener stashDiffOpener;
    private final StashCleanRunner stashCleanRunner;
    private final ConfirmPrompter confirmPrompter;
    private final MessageNotifier messageNotifier;
    private final StatusReporter statusReporter;
    private final StashRefresher stashRefresher;
    private final Executor cleanExecutor;

    private final AtomicBoolean aborted = new AtomicBoolean();
    private final Map<TopComponent, WindowBinding> bindings = new WeakHashMap<>();

    private volatile boolean enabled;
    private boolean registered;

    public GitRepositoryToolbarHook() {
        this(
                StashDiffAction::openStashDiff,
                BeanbotStashCleaner::clean,
                GitRepositoryToolbarHook::defaultConfirm,
                GitRepositoryToolbarHook::defaultNotify,
                GitRepositoryToolbarHook::defaultStatus,
                GitRepositoryToolbarHook::refreshNetBeansStashes,
                CLEAN_RP::post);
    }

    GitRepositoryToolbarHook(
            StashDiffOpener stashDiffOpener,
            StashCleanRunner stashCleanRunner,
            ConfirmPrompter confirmPrompter,
            MessageNotifier messageNotifier,
            StatusReporter statusReporter,
            StashRefresher stashRefresher,
            Executor cleanExecutor) {
        this.stashDiffOpener = stashDiffOpener;
        this.stashCleanRunner = stashCleanRunner;
        this.confirmPrompter = confirmPrompter;
        this.messageNotifier = messageNotifier;
        this.statusReporter = statusReporter;
        this.stashRefresher = stashRefresher;
        this.cleanExecutor = cleanExecutor;
        this.enabled = true;
    }

    @Override
    public void run() {
        if (registered || aborted.get()) {
            return;
        }
        try {
            registered = true;
            enabled = PluginSettings.isStashDiffEnabled();
            TopComponent.getRegistry().addPropertyChangeListener(this);
            PlatformBridge.prefStoreSafe().addChangeListener(this);
            SwingUtilities.invokeLater(this::syncOpenWindows);
        } catch (RuntimeException | LinkageError ex) {
            abort("startup", ex);
        }
    }

    @Override
    public void propertyChange(PropertyChangeEvent evt) {
        if (aborted.get()) {
            return;
        }
        try {
            if (TopComponent.Registry.PROP_OPENED.equals(evt.getPropertyName())) {
                SwingUtilities.invokeLater(this::syncOpenWindows);
            }
        } catch (RuntimeException | LinkageError ex) {
            abort("registry-event", ex);
        }
    }

    @Override
    public void preferenceChange(PreferenceChangeEvent evt) {
        if (aborted.get()) {
            return;
        }
        try {
            if (PreferenceKeys.ACTIONS_STASH_DIFF.equals(evt.getKey())) {
                enabled = PlatformBridge.prefStoreSafe()
                        .getBoolean(PreferenceKeys.ACTIONS_STASH_DIFF, true);
                SwingUtilities.invokeLater(this::syncOpenWindows);
            } else if (PreferenceKeys.TOOLBAR_ICON_SIZE.equals(evt.getKey())) {
                SwingUtilities.invokeLater(this::refreshToolbarIcons);
            }
        } catch (RuntimeException | LinkageError ex) {
            abort("preference-event", ex);
        }
    }

    boolean isAborted() {
        return aborted.get();
    }

    static boolean matchesWindow(String className, String preferredId) {
        if (GIT_REPOSITORIES_TC_ID.equals(preferredId)) {
            return true;
        }
        return GIT_REPOSITORIES_TC_CLASS.equals(className);
    }

    private static boolean matchesWindow(TopComponent tc) {
        if (tc == null) {
            return false;
        }
        TopComponent.Description desc = tc.getClass().getAnnotation(TopComponent.Description.class);
        String preferredId = desc != null ? desc.preferredID() : null;
        for (Class<?> type = tc.getClass(); type != null; type = type.getSuperclass()) {
            if (matchesWindow(type.getName(), preferredId)) {
                return true;
            }
        }
        return false;
    }

    private void refreshToolbarIcons() {
        if (aborted.get()) {
            return;
        }
        try {
            int iconSize = PluginSettings.getToolbarIconSize();
            for (WindowBinding binding : bindings.values()) {
                binding.updateIconSizes(iconSize);
            }
        } catch (RuntimeException | LinkageError ex) {
            abort("refresh-icons", ex);
        }
    }

    private void syncOpenWindows() {
        if (aborted.get()) {
            return;
        }
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::syncOpenWindows);
            return;
        }
        try {
            Set<TopComponent> opened = TopComponent.getRegistry().getOpened();
            for (TopComponent tc : opened) {
                if (matchesWindow(tc)) {
                    if (enabled) {
                        patch(tc);
                    } else {
                        unpatch(tc);
                    }
                }
            }
            List<TopComponent> closed = new ArrayList<>();
            for (TopComponent tc : bindings.keySet()) {
                if (!opened.contains(tc)) {
                    closed.add(tc);
                }
            }
            for (TopComponent tc : closed) {
                unpatch(tc);
            }
        } catch (RuntimeException | LinkageError ex) {
            abort("sync-open-windows", ex);
        }
    }

    void patch(TopComponent tc) {
        if (aborted.get() || tc == null || bindings.containsKey(tc)) {
            return;
        }
        try {
            JToolBar toolbar = UIUtils.findChild(tc, JToolBar.class);
            ExplorerManager.Provider provider = findExplorerProvider(tc);
            JTree tree = UIUtils.findChild(tc, JTree.class);
            if (toolbar == null || provider == null || tree == null) {
                LOG.fine("Git Repository Browser structure not matched; skipping toolbar injection");
                return;
            }
            if (hasInjectedComponents(toolbar)) {
                return;
            }
            ExplorerManager manager = provider.getExplorerManager();
            if (manager == null) {
                LOG.fine("Git Repository Browser ExplorerManager missing; skipping toolbar injection");
                return;
            }
            TreeModel originalModel = tree.getModel();
            if (originalModel == null) {
                LOG.fine("Git Repository Browser TreeModel missing; skipping toolbar injection");
                return;
            }
            WindowBinding binding = createBinding(tc, toolbar, manager, tree, originalModel);
            bindings.put(tc, binding);
            binding.install();
        } catch (RuntimeException | LinkageError ex) {
            abort("patch", ex);
        }
    }

    void unpatch(TopComponent tc) {
        if (tc == null) {
            return;
        }
        WindowBinding binding = bindings.remove(tc);
        if (binding != null) {
            binding.uninstallSafely();
        } else {
            try {
                JToolBar toolbar = UIUtils.findChild(tc, JToolBar.class);
                if (toolbar != null) {
                    removeInjectedComponents(toolbar);
                }
            } catch (RuntimeException | LinkageError ex) {
                LOG.log(Level.FINE, "Best-effort toolbar cleanup failed: {0}",
                        ExceptionUtils.getMessage(ex), ex);
            }
        }
    }

    private void abort(String context, Throwable ex) {
        if (!aborted.compareAndSet(false, true)) {
            return;
        }
        LOG.log(Level.WARNING, "Aborting Git Repository Browser toolbar ({0}): {1}",
                context, ExceptionUtils.getMessage(ex), ex);
        try {
            TopComponent.getRegistry().removePropertyChangeListener(this);
        } catch (RuntimeException | LinkageError ignored) {
            // Best-effort listener cleanup during abort.
        }
        try {
            PlatformBridge.prefStoreSafe().removeChangeListener(this);
        } catch (RuntimeException | LinkageError ignored) {
            // Best-effort listener cleanup during abort.
        }
        Runnable rollback = () -> {
            List<TopComponent> targets = new ArrayList<>(bindings.keySet());
            for (TopComponent tc : targets) {
                WindowBinding binding = bindings.remove(tc);
                if (binding != null) {
                    binding.uninstallSafely();
                }
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            rollback.run();
        } else {
            SwingUtilities.invokeLater(rollback);
        }
    }

    private WindowBinding createBinding(
            TopComponent tc,
            JToolBar toolbar,
            ExplorerManager manager,
            JTree tree,
            TreeModel originalModel) {
        return new WindowBinding(tc, toolbar, manager, tree, originalModel);
    }

    static SelectedStash resolveSelectedStash(ExplorerManager manager) {
        if (manager == null) {
            return null;
        }
        Node[] selected = manager.getSelectedNodes();
        if (selected == null || selected.length != 1 || selected[0] == null) {
            return null;
        }
        Node node = selected[0];
        String displayName = node.getDisplayName();
        if (!StashRefPattern.matches(displayName)) {
            return null;
        }
        File repoDir = node.getLookup().lookup(File.class);
        if (repoDir == null) {
            return null;
        }
        OptionalInt index = StashNamePattern.extractIndex(displayName);
        if (index.isEmpty()) {
            return null;
        }
        return new SelectedStash(repoDir, index.getAsInt(), displayName);
    }

    static File resolveTargetRepository(ExplorerManager manager) {
        if (manager == null) {
            return null;
        }
        Node[] selected = manager.getSelectedNodes();
        if (selected != null && selected.length > 0 && selected[0] != null) {
            File fromSelected = selected[0].getLookup().lookup(File.class);
            if (fromSelected != null) {
                return fromSelected;
            }
        }
        Node root = manager.getRootContext();
        if (root == null) {
            return null;
        }
        File rootFile = root.getLookup().lookup(File.class);
        if (rootFile != null) {
            return rootFile;
        }
        Node[] children = root.getChildren().getNodes();
        File soleRepo = null;
        for (Node child : children) {
            if (child == null) {
                continue;
            }
            File repo = child.getLookup().lookup(File.class);
            if (repo != null) {
                if (soleRepo != null && !soleRepo.equals(repo)) {
                    return null;
                }
                soleRepo = repo;
            }
        }
        return soleRepo;
    }

    private static ExplorerManager.Provider findExplorerProvider(Container root) {
        if (root instanceof ExplorerManager.Provider provider) {
            return provider;
        }
        for (Component child : root.getComponents()) {
            if (child instanceof ExplorerManager.Provider provider) {
                return provider;
            }
            if (child instanceof Container nested) {
                ExplorerManager.Provider found = findExplorerProvider(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean hasInjectedComponents(Container toolbar) {
        for (Component child : toolbar.getComponents()) {
            if (child.getName() != null && child.getName().startsWith(COMPONENT_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    private static void removeInjectedComponents(Container toolbar) {
        List<Component> toRemove = new ArrayList<>();
        for (Component child : toolbar.getComponents()) {
            if (child.getName() != null && child.getName().startsWith(COMPONENT_PREFIX)) {
                toRemove.add(child);
            }
        }
        for (Component c : toRemove) {
            toolbar.remove(c);
        }
        toolbar.revalidate();
        toolbar.repaint();
    }

    private static boolean defaultConfirm(String title, String message) {
        Object choice = DialogDisplayer.getDefault().notify(new NotifyDescriptor.Confirmation(
                message, title, NotifyDescriptor.YES_NO_OPTION, NotifyDescriptor.WARNING_MESSAGE));
        return choice == NotifyDescriptor.YES_OPTION;
    }

    private static void defaultNotify(String message, boolean warning) {
        int type = warning ? NotifyDescriptor.WARNING_MESSAGE : NotifyDescriptor.INFORMATION_MESSAGE;
        DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(message, type));
    }

    private static void defaultStatus(String statusText) {
        StatusDisplayer.getDefault().setStatusText(statusText);
    }

    /** Best-effort off-EDT refresh of NetBeans' cached stashes list for {@code repoDir}. */
    static void refreshNetBeansStashes(ClassLoader loader, File repoDir) {
        if (loader == null || repoDir == null) {
            return;
        }
        try {
            Class<?> repoInfoClass = Class.forName(
                    "org.netbeans.modules.git.ui.repository.RepositoryInfo", false, loader);
            Method getInstance = repoInfoClass.getMethod("getInstance", File.class);
            Object repoInfo = getInstance.invoke(null, repoDir);
            if (repoInfo != null) {
                Method refreshStashes = repoInfoClass.getMethod("refreshStashes");
                refreshStashes.invoke(repoInfo);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            LOG.log(Level.FINE, "Could not trigger NetBeans RepositoryInfo.refreshStashes: {0}",
                    ExceptionUtils.getMessage(ex), ex);
        }
    }

    /** Lightweight text field that paints a muted placeholder when empty. */
    private static final class PlaceholderTextField extends JTextField {
        private static final long serialVersionUID = 1L;
        private final String placeholder;

        PlaceholderTextField(String placeholder) {
            this.placeholder = placeholder;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getText().isEmpty() && placeholder != null && !placeholder.isEmpty()) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                            RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setColor(UIManager.getColor("TextField.inactiveForeground") != null
                            ? UIManager.getColor("TextField.inactiveForeground")
                            : getForeground().brighter());
                    Insets ins = getInsets();
                    FontMetrics fm = g2.getFontMetrics();
                    int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                    g2.drawString(placeholder, ins.left + 2, y);
                } finally {
                    g2.dispose();
                }
            }
        }
    }

    /** Per-window binding owning injected controls, listeners, and model wrapper. */
    private final class WindowBinding {
        private final TopComponent tc;
        private final JToolBar toolbar;
        private final ExplorerManager manager;
        private final JTree tree;
        private final TreeModel originalModel;
        private final FilteringTreeModel filteringModel;
        private final PropertyChangeListener managerListener;

        private final JButton stashDiffButton;
        private final Component cleanSeparator;
        private final JComboBox<String> retainCountCombo;
        private final JButton cleanStashesButton;
        private final Component separator;
        private final JPanel filterPanel;
        private final JTextField filterField;
        private final JButton clearFilterButton;
        private final Border originalToolbarBorder;

        private Set<TreePath> expandedSnapshot = Set.of();
        private TreePath pendingRefreshSelection;
        private boolean cleanInProgress;
        private boolean uninstalled;

        WindowBinding(
                TopComponent tc,
                JToolBar toolbar,
                ExplorerManager manager,
                JTree tree,
                TreeModel originalModel) {
            this.tc = tc;
            this.toolbar = toolbar;
            this.manager = manager;
            this.tree = tree;
            this.originalModel = originalModel;
            this.filteringModel = new FilteringTreeModel(
                    originalModel,
                    this::beforeFilteredTreeRefresh,
                    this::onFilteredTreeRefreshed,
                    ex -> abort("tree-model", ex));
            this.managerListener = evt -> {
                if (aborted.get() || uninstalled) {
                    return;
                }
                try {
                    if (ExplorerManager.PROP_SELECTED_NODES.equals(evt.getPropertyName())
                            || ExplorerManager.PROP_ROOT_CONTEXT.equals(evt.getPropertyName())) {
                        updateButtonStates();
                    }
                } catch (RuntimeException | LinkageError ex) {
                    abort("selection-listener", ex);
                }
            };

            this.originalToolbarBorder = toolbar.getBorder();
            this.stashDiffButton = buildStashDiffButton();
            this.cleanSeparator = Box.createHorizontalStrut(SEPARATOR_GAP_PX);
            this.cleanSeparator.setName(CLEAN_SEPARATOR_NAME);
            this.retainCountCombo = buildRetainCountCombo();
            this.cleanStashesButton = buildCleanStashesButton();
            this.separator = Box.createHorizontalStrut(SEPARATOR_GAP_PX);
            this.separator.setName(SEPARATOR_NAME);
            this.filterField = buildFilterField();
            this.clearFilterButton = buildClearFilterButton();
            this.filterPanel = buildFilterPanel(filterField, clearFilterButton);
        }

        void install() {
            Set<TreePath> existingExpanded = captureExpandedPaths(originalModel);
            TreePath[] existingSelection = tree.getSelectionPaths();
            tree.setModel(filteringModel);
            reexpandPaths(existingExpanded);
            if (existingSelection != null && existingSelection.length > 0) {
                tree.setSelectionPaths(existingSelection);
            }
            manager.addPropertyChangeListener(managerListener);
            Border pad = BorderFactory.createEmptyBorder(
                    TOOLBAR_PAD_TOP_PX, TOOLBAR_PAD_SIDE_PX,
                    TOOLBAR_PAD_BOTTOM_PX, TOOLBAR_PAD_SIDE_PX);
            toolbar.setBorder(originalToolbarBorder != null
                    ? BorderFactory.createCompoundBorder(pad, originalToolbarBorder) : pad);
            toolbar.add(stashDiffButton);
            toolbar.add(cleanSeparator);
            toolbar.add(retainCountCombo);
            toolbar.add(cleanStashesButton);
            toolbar.add(separator);
            toolbar.add(filterPanel);
            updateButtonStates();
            toolbar.revalidate();
            toolbar.repaint();
        }

        void uninstallSafely() {
            if (uninstalled) {
                return;
            }
            uninstalled = true;
            try {
                manager.removePropertyChangeListener(managerListener);
            } catch (RuntimeException | LinkageError ex) {
                LOG.log(Level.FINE, "Failed to detach ExplorerManager listener: {0}",
                        ExceptionUtils.getMessage(ex), ex);
            }
            try {
                boolean wasFiltering = filteringModel.isFiltering();
                Set<TreePath> toRestore = wasFiltering
                        ? expandedSnapshot : captureExpandedPaths(filteringModel);
                TreePath[] existingSelection = tree.getSelectionPaths();
                expandedSnapshot = Set.of();
                filteringModel.detach();
                if (tree.getModel() == filteringModel) {
                    tree.setModel(originalModel);
                }
                if (!toRestore.isEmpty()) {
                    reexpandPaths(toRestore);
                }
                if (existingSelection != null && existingSelection.length > 0) {
                    tree.setSelectionPaths(existingSelection);
                }
            } catch (RuntimeException | LinkageError ex) {
                LOG.log(Level.FINE, "Failed to restore original TreeModel: {0}",
                        ExceptionUtils.getMessage(ex), ex);
            }
            try {
                toolbar.setBorder(originalToolbarBorder);
                removeInjectedComponents(toolbar);
            } catch (RuntimeException | LinkageError ex) {
                LOG.log(Level.FINE, "Failed to remove injected toolbar controls: {0}",
                        ExceptionUtils.getMessage(ex), ex);
            }
        }

        private JButton buildStashDiffButton() {
            JButton btn = UIUtils.createToolbarButton(
                    "stash.png",
                    UIUtils.msg("TT_GitRepoToolbar_StashDiffDisabled"),
                    e -> onStashDiffClicked());
            btn.setName(STASH_DIFF_BUTTON_NAME);
            btn.setFocusable(false);
            return btn;
        }

        private JButton buildCleanStashesButton() {
            JButton btn = UIUtils.createToolbarButton(
                    "stash_clean.svg",
                    UIUtils.msg("TT_GitRepoToolbar_CleanStashesDisabled"),
                    e -> onCleanStashesClicked());
            btn.setName(CLEAN_STASHES_BUTTON_NAME);
            btn.setFocusable(false);
            return btn;
        }

        private JComboBox<String> buildRetainCountCombo() {
            JComboBox<String> combo = new JComboBox<>(RETAIN_PRESETS);
            combo.setName(RETAIN_COUNT_COMBO_NAME);
            combo.setEditable(true);
            combo.setPrototypeDisplayValue("1000");
            combo.setSelectedItem(DEFAULT_RETAIN);
            Dimension pref = combo.getPreferredSize();
            Dimension size = new Dimension(Math.max(pref.width, RETAIN_MIN_WIDTH_PX), pref.height);
            combo.setMinimumSize(size);
            combo.setPreferredSize(size);
            combo.setMaximumSize(size);
            UIUtils.setToolTip(combo, UIUtils.msg("TT_GitRepoToolbar_RetainCount"));
            combo.addActionListener(e -> safeUpdateButtonStates());
            Component editorComp = combo.getEditor().getEditorComponent();
            if (editorComp instanceof JTextComponent editorText) {
                UIUtils.setToolTip(editorText, UIUtils.msg("TT_GitRepoToolbar_RetainCount"));
                editorText.getDocument().addDocumentListener(new SimpleDocumentListener(
                        this::safeUpdateButtonStates));
            }
            return combo;
        }

        private JTextField buildFilterField() {
            JTextField field = new PlaceholderTextField(
                    UIUtils.msg("HINT_GitRepoToolbar_FilterPlaceholder"));
            field.setName(FILTER_FIELD_NAME);
            UIUtils.setToolTip(field, UIUtils.msg("TT_GitRepoToolbar_FilterField"));
            field.getDocument().addDocumentListener(new SimpleDocumentListener(this::onFilterTextChanged));
            field.getInputMap(JComponent.WHEN_FOCUSED).put(
                    KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), CLEAR_FILTER_ACTION_KEY);
            field.getActionMap().put(CLEAR_FILTER_ACTION_KEY, new AbstractAction() {
                private static final long serialVersionUID = 1L;

                @Override
                public void actionPerformed(ActionEvent e) {
                    clearFilterAndFocusTree();
                }
            });
            return field;
        }

        private JButton buildClearFilterButton() {
            int clearSize = Math.max(CLEAR_MIN_ICON_SIZE, PluginSettings.getToolbarIconSize() / 2);
            JButton clear = UIUtils.createToolbarButton(
                    "plan-close.svg",
                    clearSize,
                    UIUtils.msg("TT_GitRepoToolbar_FilterClear"),
                    e -> clearFilterAndFocusTree());
            clear.setName(FILTER_CLEAR_BUTTON_NAME);
            clear.setFocusable(false);
            clear.setVisible(false);
            return clear;
        }

        private JPanel buildFilterPanel(JTextField field, JButton clear) {
            JPanel panel = new JPanel(new BorderLayout(2, 0));
            panel.setName(FILTER_PANEL_NAME);
            panel.setOpaque(false);
            panel.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
            int height = Math.max(field.getPreferredSize().height,
                    retainCountCombo.getPreferredSize().height);
            panel.setMinimumSize(new Dimension(FILTER_MIN_WIDTH_PX, height));
            panel.setPreferredSize(new Dimension(FILTER_PREF_WIDTH_PX, height));
            panel.setMaximumSize(new Dimension(FILTER_MAX_WIDTH_PX, height));
            panel.add(field, BorderLayout.CENTER);
            panel.add(clear, BorderLayout.EAST);
            return panel;
        }

        private void updateIconSizes(int iconSize) {
            if (uninstalled) {
                return;
            }
            applyButtonIcon(stashDiffButton, "stash.png", iconSize);
            applyButtonIcon(cleanStashesButton, "stash_clean.svg", iconSize);
            applyButtonIcon(clearFilterButton, "plan-close.svg",
                    Math.max(CLEAR_MIN_ICON_SIZE, iconSize / 2));
            toolbar.revalidate();
            toolbar.repaint();
        }

        private void applyButtonIcon(JButton button, String iconName, int size) {
            Icon icon = ThemeManager.getIcon(iconName, size);
            button.setIcon(icon);
            if (icon != null) {
                button.setDisabledIcon(ImageUtilities.createDisabledIcon(icon));
            }
        }

        private void safeUpdateButtonStates() {
            if (aborted.get() || uninstalled) {
                return;
            }
            try {
                updateButtonStates();
            } catch (RuntimeException | LinkageError ex) {
                abort("update-button-states", ex);
            }
        }

        private void updateButtonStates() {
            SelectedStash stash = resolveSelectedStash(manager);
            stashDiffButton.setEnabled(stash != null);
            UIUtils.setToolTip(stashDiffButton, stash != null
                    ? UIUtils.msg("TT_GitRepoToolbar_StashDiffEnabled")
                    : UIUtils.msg("TT_GitRepoToolbar_StashDiffDisabled"));

            File targetRepo = resolveTargetRepository(manager);
            boolean canClean = targetRepo != null && !cleanInProgress;
            cleanStashesButton.setEnabled(canClean);
            retainCountCombo.setEnabled(canClean);
            if (cleanInProgress) {
                UIUtils.setToolTip(cleanStashesButton,
                        UIUtils.msg("TT_GitRepoToolbar_CleanStashesRunning"));
            } else if (targetRepo != null) {
                OptionalInt parsed = BeanbotStashCleaner.parseRetainCount(currentRetainText());
                if (parsed.isPresent()) {
                    UIUtils.setToolTip(cleanStashesButton, UIUtils.msg(
                            "TT_GitRepoToolbar_CleanStashesEnabled",
                            XmlUtils.escapeHtml(targetRepo.getName()), parsed.getAsInt()));
                } else {
                    UIUtils.setToolTip(cleanStashesButton,
                            UIUtils.msg("TT_GitRepoToolbar_CleanStashesInvalidRetain"));
                }
            } else {
                UIUtils.setToolTip(cleanStashesButton,
                        UIUtils.msg("TT_GitRepoToolbar_CleanStashesDisabled"));
            }
        }

        private String currentRetainText() {
            Object raw = retainCountCombo.isEditable()
                    ? retainCountCombo.getEditor().getItem()
                    : retainCountCombo.getSelectedItem();
            return raw == null ? "" : raw.toString();
        }

        private void onStashDiffClicked() {
            if (aborted.get() || uninstalled) {
                return;
            }
            try {
                SelectedStash stash = resolveSelectedStash(manager);
                if (stash == null) {
                    updateButtonStates();
                    return;
                }
                stashDiffOpener.open(stash.repoDir(), stash.index(), stash.displayName());
            } catch (RuntimeException | LinkageError ex) {
                abort("stash-diff-click", ex);
            }
        }

        private void onCleanStashesClicked() {
            if (aborted.get() || uninstalled || cleanInProgress) {
                return;
            }
            try {
                File repoDir = resolveTargetRepository(manager);
                if (repoDir == null) {
                    updateButtonStates();
                    return;
                }
                OptionalInt parsed = BeanbotStashCleaner.parseRetainCount(currentRetainText());
                if (parsed.isEmpty()) {
                    messageNotifier.show(UIUtils.msg("MSG_CleanBeanbotStashesInvalidRetain"), true);
                    return;
                }
                int retainCount = parsed.getAsInt();
                String escapedRepo = XmlUtils.escapeHtml(repoDir.getName());
                String confirmMsg = retainCount == 0
                        ? UIUtils.msg("MSG_CleanBeanbotStashesConfirmAll", escapedRepo)
                        : UIUtils.msg("MSG_CleanBeanbotStashesConfirmKeep",
                                escapedRepo, retainCount);
                if (!confirmPrompter.confirm(UIUtils.msg("TITLE_CleanBeanbotStashes"), confirmMsg)) {
                    return;
                }
                cleanInProgress = true;
                updateButtonStates();
                ClassLoader tcLoader = tc.getClass().getClassLoader();
                cleanExecutor.execute(() -> runCleanOffEdt(repoDir, retainCount, tcLoader));
            } catch (RuntimeException | LinkageError ex) {
                abort("clean-stashes-click", ex);
            }
        }

        private void runCleanOffEdt(File repoDir, int retainCount, ClassLoader tcLoader) {
            BeanbotStashCleaner.CleanResult result;
            try {
                result = stashCleanRunner.clean(repoDir, retainCount);
                if (result.dropped() > 0) {
                    stashRefresher.refresh(tcLoader, repoDir);
                }
            } catch (RuntimeException | LinkageError ex) {
                result = new BeanbotStashCleaner.CleanResult(
                        0, 0, 0, ExceptionUtils.getMessage(ex));
            }
            BeanbotStashCleaner.CleanResult finalResult = result;
            Runnable finishOnEdt = () -> {
                cleanInProgress = false;
                if (!aborted.get() && !uninstalled) {
                    safeUpdateButtonStates();
                }
                if (!finalResult.ok()) {
                    messageNotifier.show(UIUtils.msg("MSG_CleanBeanbotStashesFailed",
                            XmlUtils.escapeHtml(repoDir.getName()), finalResult.dropped(),
                            XmlUtils.escapeHtml(finalResult.errorMessage())), true);
                } else if (finalResult.dropped() == 0) {
                    statusReporter.report(UIUtils.msg("STATUS_CleanBeanbotStashesNone",
                            repoDir.getName(), finalResult.retained()));
                } else {
                    statusReporter.report(UIUtils.msg("STATUS_CleanBeanbotStashesDropped",
                            finalResult.dropped(), repoDir.getName(), finalResult.retained()));
                }
            };
            if (SwingUtilities.isEventDispatchThread()) {
                finishOnEdt.run();
            } else {
                SwingUtilities.invokeLater(finishOnEdt);
            }
        }

        private void onFilterTextChanged() {
            if (aborted.get() || uninstalled) {
                return;
            }
            try {
                String text = filterField.getText();
                boolean hasText = text != null && !text.trim().isEmpty();
                clearFilterButton.setVisible(text != null && !text.isEmpty());
                if (hasText) {
                    if (!filteringModel.isFiltering()) {
                        expandedSnapshot = captureExpandedPaths(filteringModel);
                    }
                    TreePath selected = tree.getSelectionPath();
                    filteringModel.setFilter(text, expandedSnapshot);
                    if (aborted.get() || uninstalled) {
                        return;
                    }
                    reexpandPaths(expandedSnapshot);
                    restoreSelectionIfVisible(selected);
                } else if (filteringModel.isFiltering()) {
                    TreePath selected = tree.getSelectionPath();
                    Set<TreePath> toRestore = expandedSnapshot;
                    expandedSnapshot = Set.of();
                    filteringModel.setFilter("", Set.of());
                    if (aborted.get() || uninstalled) {
                        return;
                    }
                    reexpandPaths(toRestore);
                    restoreSelectionIfVisible(selected);
                }
            } catch (RuntimeException | LinkageError ex) {
                abort("filter-change", ex);
            }
        }

        private void clearFilterAndFocusTree() {
            if (aborted.get() || uninstalled) {
                return;
            }
            try {
                if (!filterField.getText().isEmpty()) {
                    filterField.setText("");
                }
                tree.requestFocusInWindow();
            } catch (RuntimeException | LinkageError ex) {
                abort("clear-filter", ex);
            }
        }

        private void beforeFilteredTreeRefresh() {
            if (aborted.get() || uninstalled || !filteringModel.isFiltering()) {
                return;
            }
            if (SwingUtilities.isEventDispatchThread()) {
                pendingRefreshSelection = tree.getSelectionPath();
            }
        }

        private void onFilteredTreeRefreshed() {
            if (aborted.get() || uninstalled || !filteringModel.isFiltering()) {
                pendingRefreshSelection = null;
                return;
            }
            TreePath savedSelection = pendingRefreshSelection;
            pendingRefreshSelection = null;
            Runnable reexpand = () -> {
                if (aborted.get() || uninstalled || !filteringModel.isFiltering()) {
                    return;
                }
                try {
                    reexpandPaths(expandedSnapshot);
                    restoreSelectionIfVisible(savedSelection);
                } catch (RuntimeException | LinkageError ex) {
                    abort("filtered-refresh", ex);
                }
            };
            if (SwingUtilities.isEventDispatchThread()) {
                reexpand.run();
            } else {
                SwingUtilities.invokeLater(reexpand);
            }
        }

        private Set<TreePath> captureExpandedPaths(TreeModel model) {
            Object root = model != null ? model.getRoot() : null;
            if (root == null) {
                return Set.of();
            }
            Set<TreePath> paths = new HashSet<>();
            TreePath rootPath = new TreePath(root);
            Enumeration<TreePath> expanded = tree.getExpandedDescendants(rootPath);
            if (expanded != null) {
                while (expanded.hasMoreElements()) {
                    paths.add(expanded.nextElement());
                }
            }
            int rows = tree.getRowCount();
            for (int r = 0; r < rows; r++) {
                if (tree.isExpanded(r)) {
                    TreePath rowPath = tree.getPathForRow(r);
                    if (rowPath != null) {
                        paths.add(rowPath);
                    }
                }
            }
            return paths;
        }

        private void reexpandPaths(Set<TreePath> paths) {
            if (paths == null || paths.isEmpty()) {
                return;
            }
            List<TreePath> sorted = new ArrayList<>(paths);
            sorted.sort((a, b) -> Integer.compare(a.getPathCount(), b.getPathCount()));
            for (TreePath path : sorted) {
                if (isPathInCurrentModel(path)) {
                    tree.expandPath(path);
                }
            }
        }

        private boolean isPathInCurrentModel(TreePath path) {
            if (path == null || path.getPathCount() == 0) {
                return false;
            }
            TreeModel model = tree.getModel();
            if (model == null || !Objects.equals(model.getRoot(), path.getPathComponent(0))) {
                return false;
            }
            Object parent = path.getPathComponent(0);
            for (int i = 1; i < path.getPathCount(); i++) {
                Object child = path.getPathComponent(i);
                if (model.getIndexOfChild(parent, child) < 0) {
                    return false;
                }
                parent = child;
            }
            return true;
        }

        private void restoreSelectionIfVisible(TreePath selected) {
            if (selected != null && isPathInCurrentModel(selected)) {
                tree.setSelectionPath(selected);
            }
        }
    }

    private static final class SimpleDocumentListener implements DocumentListener {
        private final Runnable onChange;

        SimpleDocumentListener(Runnable onChange) {
            this.onChange = onChange;
        }

        @Override
        public void insertUpdate(DocumentEvent e) {
            onChange.run();
        }

        @Override
        public void removeUpdate(DocumentEvent e) {
            onChange.run();
        }

        @Override
        public void changedUpdate(DocumentEvent e) {
            onChange.run();
        }
    }
}
