package github.anandb.netbeans.ui.editor;

import org.apache.commons.lang3.exception.ExceptionUtils;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyChangeListener;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;
import java.util.regex.Matcher;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.event.ListSelectionEvent;
import javax.swing.text.JTextComponent;
import org.netbeans.api.diff.DiffController;
import org.netbeans.api.diff.StreamSource;
import org.openide.awt.ActionID;
import org.openide.nodes.Node;
import org.openide.util.ImageUtilities;
import org.openide.util.Lookup;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;
import org.openide.util.Utilities;
import org.openide.util.actions.Presenter;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;
import org.openide.util.lookup.ServiceProvider;
import org.openide.NotifyDescriptor;
import org.openide.DialogDisplayer;

import github.anandb.netbeans.contract.StashDiffControl;
import github.anandb.netbeans.pattern.FatalPrefixPattern;
import github.anandb.netbeans.pattern.StashNamePattern;
import github.anandb.netbeans.pattern.StashRefPattern;
import github.anandb.netbeans.support.LanguageResolver;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.VcsUtils;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import javax.swing.JScrollPane;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.components.UIUtils;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Shows a side-by-side diff of a selected stash.
 * Toolbar toggles between "Diff to HEAD" and "Diff to Working Tree".
 */
@ActionID(category = "Tools", id = "github.anandb.netbeans.ui.StashDiffAction")
@ServiceProvider(service = StashDiffControl.class)
public final class StashDiffAction extends AbstractAction implements Presenter.Toolbar, StashDiffControl {



    private static final Logger LOG = Logger.from(StashDiffAction.class);

    /** {@code preferredID} of the Git module's repositories window. */
    private static final String GIT_REPOSITORIES_TC_ID = "GitRepositories"; // NOI18N

    private final Supplier<Node> selectedStashSupplier;
    private final Runnable openGitRepositoriesOp;

    public StashDiffAction() {
        this(StashDiffAction::getSelectedStashNode, StashDiffAction::openGitRepositories);
    }

    StashDiffAction(Supplier<Node> selectedStashSupplier, Runnable openGitRepositoriesOp) {
        this.selectedStashSupplier = selectedStashSupplier;
        this.openGitRepositoriesOp = openGitRepositoriesOp;
        setEnabled(PluginSettings.isStashDiffEnabled());
    }

    // --- Toolbar presenter ---

    /** Toolbar button, hidden (not greyed) while stash diff is switched off. */
    @Override
    public Component getToolbarPresenter() {
        return new ToolbarButton(this);
    }

    /** Main-toolbar button; package-visible so tests can drive preference refreshes headlessly. */
    static final class ToolbarButton extends JButton {
        private static final long serialVersionUID = 1L;
        private final StashDiffAction action;
        private final PreferenceChangeListener prefListener = this::preferenceChanged;

        ToolbarButton(StashDiffAction action) {
            this.action = action;
            Icon enabledIcon = ThemeManager.getIcon("stash.png", PluginSettings.getToolbarIconSize());
            setIcon(enabledIcon);
            if (enabledIcon != null) {
                setDisabledIcon(ImageUtilities.createDisabledIcon(enabledIcon));
            }
            UIUtils.styleToolbarButton(this);
            UIUtils.useLafToolbarSize(this);
            addActionListener(action);
            updateState();
        }

        @Override
        public Point getToolTipLocation(MouseEvent event) {
            return UIUtils.tooltipAboveButton(event, this);
        }

        @Override
        public void addNotify() {
            super.addNotify();
            updateState();
            PlatformBridge.prefStoreSafe().addChangeListener(prefListener);
        }

        @Override
        public void removeNotify() {
            PlatformBridge.prefStoreSafe().removeChangeListener(prefListener);
            super.removeNotify();
        }

        /** One preference event, whatever thread delivered it. */
        void preferenceChanged(PreferenceChangeEvent evt) {
            if (PreferenceKeys.ACTIONS_STASH_DIFF.equals(evt.getKey())) {
                SwingUtilities.invokeLater(this::updateState);
            }
        }

        private void updateState() {
            boolean enabled = PluginSettings.isStashDiffEnabled();
            boolean visibilityChanged = isVisible() != enabled;
            setVisible(enabled);
            setEnabled(enabled);
            action.setEnabled(enabled);
            String tip = enabled ? NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_Tip")
                    : NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_DisabledTip");
            setToolTipText(tip);
            getAccessibleContext().setAccessibleName(tip);
            getAccessibleContext().setAccessibleDescription(tip);
            if (visibilityChanged) {
                Container parent = getParent();
                if (parent != null) {
                    parent.revalidate();
                    parent.repaint();
                }
            }
        }
    }

    /** Opens and activates the NetBeans Git Repositories window. */
    private static void openGitRepositories() {
        openGitRepositories(WindowManager.getDefault());
    }

    static void openGitRepositories(WindowManager windowManager) {
        TopComponent tc = windowManager.findTopComponent(GIT_REPOSITORIES_TC_ID);
        if (tc == null) {
            LOG.warn("Git Repositories window ({0}) not found", GIT_REPOSITORIES_TC_ID);
            return;
        }
        if (!tc.isOpened()) {
            tc.open();
        }
        tc.requestActive();
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        if (!PluginSettings.isStashDiffEnabled()) {
            return;
        }
        Node node = selectedStashSupplier.get();
        if (node == null) {
            LOG.info("No stash node selected in global context; opening Git Repositories window");
            openGitRepositoriesOp.run();
            return;
        }

        File repoDir = node.getLookup().lookup(File.class);
        if (repoDir == null) {
            LOG.warn("Selected stash node has no repository File in lookup");
            return;
        }

        String displayName = node.getDisplayName();
        LOG.info("Selected stash: displayName=\"{0}\", repo={1}", displayName, repoDir.getAbsolutePath());

        Matcher m = StashNamePattern.matcher(displayName);
        if (!m.find()) {
            LOG.warn("Display name \"{0}\" does not match stash pattern", displayName);
            return;
        }
        int stashIndex = Integer.parseInt(m.group(1));
        LOG.info("Extracted stash index: {0}", stashIndex);

        loadDiffs(repoDir, stashIndex, displayName);
    }

    private static Node getSelectedStashNode() {
        return findSelectedStashNode(Utilities.actionsGlobalContext());
    }

    static Node findSelectedStashNode(Lookup lookup) {
        Node node = lookup.lookup(Node.class);
        if (node == null) return null;
        String name = node.getDisplayName();
        return (name != null && StashRefPattern.matches(name)) ? node : null;
    }

    // --- Git helpers ---

    private static final RequestProcessor GIT_RP = new RequestProcessor("StashDiff-git", 1);
    /** Lifecycle-managed pool for diff loading. Replaces the previous unmanaged
     *  {@code Executors.newFixedThreadPool(4)} to avoid starving
     *  {@code ForkJoinPool.commonPool} and to tie threads to the NetBeans
     *  lifecycle (daemon, auto-cleanup). Thin {@link Executor} adapter delegates
     *  to {@link RequestProcessor#post(Runnable)} — fire-and-forget; no
     *  cancellation/backpressure is needed as diff tasks are short-lived and
     *  bounded by stash count. */
    private static final RequestProcessor LOAD_RP = new RequestProcessor("StashDiff-load", 4);
    private static final Executor LOAD_EXECUTOR = r -> LOAD_RP.post(r);

    private static String runGit(File dir, String... cmd) throws Exception {
        VcsUtils.CapturedCommand result = VcsUtils.runCaptured(dir, 60, cmd);
        if (result.timedOut()) {
            throw new RuntimeException("git command timed out after 60 seconds: " + String.join(" ", cmd));
        }
        if (result.truncated()) {
            throw new IOException("git command output exceeded the capture limit: " + String.join(" ", cmd));
        }
        return result.output();
    }

    private static String stripFatal(String output) {
        return FatalPrefixPattern.stripFrom(output);
    }

    /** Simulate a 3-way merge in-memory using git merge-file. Returns merged content. */
    private static String threeWayMerge(File repoDir, String base, String ours, String theirs) {
        // Trivial cases: file added or deleted in stash
        if (theirs == null || theirs.isEmpty()) return ours != null ? ours : "";
        if ((base == null || base.isEmpty()) && (ours == null || ours.isEmpty())) return theirs;
        File baseF = null;
        File oursF = null;
        File theirsF = null;
        try {
            baseF = File.createTempFile("gmerge-base-", ".tmp");
            oursF = File.createTempFile("gmerge-ours-", ".tmp");
            theirsF = File.createTempFile("gmerge-theirs-", ".tmp");
            Files.writeString(baseF.toPath(), base == null ? "" : base);
            Files.writeString(oursF.toPath(), ours == null ? "" : ours);
            Files.writeString(theirsF.toPath(), theirs == null ? "" : theirs);
            return runGit(repoDir, "git", "merge-file", "-p",
                    oursF.getAbsolutePath(), baseF.getAbsolutePath(), theirsF.getAbsolutePath());
        } catch (Exception e) {
            return theirs;
        } finally {
            deleteTempFile(baseF);
            deleteTempFile(oursF);
            deleteTempFile(theirsF);
        }
    }

    /** True if merge output contains standard conflict markers. */
    private static boolean hasConflictMarkers(String content) {
        return content.contains("<<<<<<<") || content.contains("=======") || content.contains(">>>>>>>");
    }

    /**
     * Removes unpaired surrogate characters from diff content.
     * NetBeans' EditableDiffView fails with "Cannot encode input data using
     * UTF8 encoding" when a Reader-backed StreamSource contains lone
     * surrogates (e.g. from binary or mis-decoded file content). Replaces
     * them with U+FFFD so the diff view renders instead of erroring out.
     */
    static String sanitizeDiffContent(String content) {
        if (content == null || content.isEmpty()) {
            return content;
        }
        StringBuilder sb = null;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < content.length() && Character.isLowSurrogate(content.charAt(i + 1))) {
                    // Valid surrogate pair — keep both.
                    if (sb != null) {
                        sb.append(c).append(content.charAt(i + 1));
                    }
                    i++;
                } else {
                    // Lone high surrogate.
                    if (sb == null) {
                        sb = new StringBuilder(content.length());
                        sb.append(content, 0, i);
                    }
                    sb.append('\uFFFD');
                }
            } else if (Character.isLowSurrogate(c)) {
                // Lone low surrogate.
                if (sb == null) {
                    sb = new StringBuilder(content.length());
                    sb.append(content, 0, i);
                }
                sb.append('\uFFFD');
            } else if (sb != null) {
                sb.append(c);
            }
        }
        return sb != null ? sb.toString() : content;
    }

    private static void deleteTempFile(File f) {
        if (f == null) return;
        try {
            Files.deleteIfExists(f.toPath());
        } catch (IOException ignored) {
            // Temp file cleanup is best-effort
        }
    }

    private static String statusName(String code) {
        if (code == null || code.isEmpty()) return "Modified";
        return switch (code.charAt(0)) {
            case 'A' -> "Added";
            case 'D' -> "Deleted";
            case 'M' -> "Modified";
            case 'R' -> "Renamed";
            case 'C' -> "Copied";
            case 'T' -> "Type changed";
            default -> code;
        };
    }

    /**
     * Opens the stash diff viewer for a given stash index in the specified repository.
     * Called via {@link StashDiffControl} from non-UI layers (e.g. MCP tools).
     */
    @Override
    public void openStashDiff(File repoDir, int stashIndex) {
        String stashName = "stash@{" + stashIndex + "}";
        loadDiffs(repoDir, stashIndex, stashName);
    }

    @Override
    public String validateStash(File repoDir, int stashIndex) {
        try {
            String stashRef = "stash@{" + stashIndex + "}";
            String result = stripFatal(runGit(repoDir, "git", "rev-parse", "--verify", stashRef)).trim();
            if (result.isEmpty()) {
                return "Stash " + stashRef + " does not exist";
            }
            return null; // valid
        } catch (Exception e) {
            String msg = ExceptionUtils.getMessage(e);
            return msg != null ? msg : "Failed to validate stash";
        }
    }

    private void loadDiffs(File repoDir, int stashIndex, String stashName) {
        CompletableFuture.supplyAsync(() -> {
            try {
                String stashRef = "stash@{" + stashIndex + "}";
                String baseRef = stashRef + "^";
                String baseShortHash = stripFatal(runGit(repoDir, "git", "rev-parse", "--short", baseRef)).trim();
                // Get file statuses from git stash show (files actually in the stash)
                String statusOutput = runGit(repoDir, "git", "stash", "show", "--name-status", "--no-renames", stashRef);
                List<String[]> fileStatusPairs = new ArrayList<>();
                for (String line : statusOutput.split("\n")) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) continue;
                    String[] parts = trimmed.split("\t", 2);
                    if (parts.length == 2) {
                        fileStatusPairs.add(new String[]{parts[0].trim(), parts[1].trim()});
                    } else if (parts.length == 1) {
                        fileStatusPairs.add(new String[]{"M", parts[0].trim()});
                    }
                }

                // For each file, get full HEAD, stash, base (stash parent), and working tree contents in parallel
                List<FileDiff> headDiffs = new ArrayList<>();
                List<FileDiff> workTreeDiffs = new ArrayList<>();
                List<FileDiff> baseDiffs = new ArrayList<>();
                for (String[] pair : fileStatusPairs) {
                    String status = pair[0];
                    String filePath = pair[1];
                    CompletableFuture<String> headContent = CompletableFuture.supplyAsync(() -> {
                        try { return stripFatal(runGit(repoDir, "git", "show", "HEAD:" + filePath)); }
                        catch (Exception e) {
                            LOG.warn("Failed HEAD content for {0}: {1}", filePath, ExceptionUtils.getMessage(e), e);
                            return "";
                        }
                    }, LOAD_EXECUTOR);
                    CompletableFuture<String> stashContent = CompletableFuture.supplyAsync(() -> {
                        try { return stripFatal(runGit(repoDir, "git", "show", stashRef + ":" + filePath)); }
                        catch (Exception e) {
                            LOG.warn("Failed stash content for {0}: {1}", filePath, ExceptionUtils.getMessage(e), e);
                            return "";
                        }
                    }, LOAD_EXECUTOR);
                    CompletableFuture<String> baseContent = CompletableFuture.supplyAsync(() -> {
                        try { return stripFatal(runGit(repoDir, "git", "show", stashRef + "^:" + filePath)); }
                        catch (Exception e) {
                            LOG.warn("Failed base content for {0}: {1}", filePath, ExceptionUtils.getMessage(e), e);
                            return "";
                        }
                    }, LOAD_EXECUTOR);
                    CompletableFuture<String> workTreeContent = CompletableFuture.supplyAsync(() -> {
                        try {
                            File f = new File(repoDir, filePath);
                            return f.exists() ? Files.readString(f.toPath()) : "";
                        } catch (Exception e) {
                            LOG.warn("Failed work-tree content for {0}: {1}", filePath, ExceptionUtils.getMessage(e), e);
                            return "";
                        }
                    }, LOAD_EXECUTOR);

                    String h = headContent.join();
                    String s = stashContent.join();
                    String b = baseContent.join();
                    String w = workTreeContent.join();
                    // Simulate applying stash to HEAD and to working tree via 3-way merge
                    String headMerge = threeWayMerge(repoDir, b, h, s);
                    boolean headConflict = hasConflictMarkers(headMerge);
                    String workTreeMerge = threeWayMerge(repoDir, b, w, s);
                    boolean workTreeConflict = hasConflictMarkers(workTreeMerge);
                    headDiffs.add(new FileDiff(filePath, status, h, headMerge, headConflict, "HEAD"));
                    // Working tree status: real uncommitted changes, not stash status
                    String workTreeLabel = w.equals(h) ? "Unchanged in tree" : "Modified in tree";
                    workTreeDiffs.add(new FileDiff(filePath, status, w, workTreeMerge, workTreeConflict, workTreeLabel));
                    baseDiffs.add(new FileDiff(filePath, status, b, s, false, "Base (" + baseShortHash + ")"));
                }
                return new DiffContext(true, stashName, repoDir, stashIndex, baseDiffs, headDiffs, workTreeDiffs);
            } catch (Exception ex) {
                return new DiffContext(true, stashName, repoDir, stashIndex, List.of(), List.of(), List.of());
            }
        }, LOAD_EXECUTOR).thenAcceptAsync(data -> SwingUtilities.invokeLater(() -> openPanel(data)));
    }

    // --- UI ---

    static void openPanel(DiffContext data) {
        if (data.primaryDiffs().isEmpty() && data.headDiffs().isEmpty() && data.workTreeDiffs().isEmpty()) {
            DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(
                    NbBundle.getMessage(UIBundle.class, "MSG_StashDiffEmpty", data.title()),
                    NotifyDescriptor.WARNING_MESSAGE));
            return;
        }

        DefaultListModel<FileDiff> listModel = new DefaultListModel<>();
        JList<FileDiff> fileList = new JList<>(listModel);
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setCellRenderer(new FileDiffCellRenderer());

        // Right-click context menu to apply a single file from the stash
        fileList.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (data.isStash() && e.isPopupTrigger()) showFilePopup(e);
            }
            @Override
            public void mouseReleased(MouseEvent e) {
                if (data.isStash() && e.isPopupTrigger()) showFilePopup(e);
            }
            private void showFilePopup(MouseEvent e) {
                int idx = fileList.locationToIndex(e.getPoint());
                if (idx < 0) return;
                FileDiff fd = listModel.getElementAt(idx);
                JPopupMenu popup = new JPopupMenu();
                JMenuItem applyItem = new JMenuItem(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_ApplyChange"));
                applyItem.addActionListener(ev -> {
                    applyItem.setEnabled(false);
                    GIT_RP.post(() -> {
                        try {
                            String stashRef = "stash@{" + data.stashIndex() + "}";
                            runGit(data.repoDir(), "git", "checkout", stashRef, "--", fd.filePath());
                            LOG.info("Applied {0} from {1}", fd.filePath(), stashRef);
                        } catch (Exception ex) {
                            LOG.warn("Failed to apply {0}: {1}", fd.filePath(), ExceptionUtils.getMessage(ex));
                        } finally {
                            SwingUtilities.invokeLater(() -> applyItem.setEnabled(true));
                        }
                    });
                });
                popup.add(applyItem);
                popup.show(fileList, e.getX(), e.getY());
            }
        });

        JPanel diffPanel = new JPanel(new BorderLayout());

        // Toolbar with toggle buttons
        JToggleButton btnBase = new JToggleButton(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_DiffToBase"));
        JToggleButton btnHead = new JToggleButton(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_DiffToHead"));
        JToggleButton btnWork = new JToggleButton(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_DiffToWorking"));
        ButtonGroup group = new ButtonGroup();
        group.add(btnBase);
        group.add(btnHead);
        group.add(btnWork);
        btnBase.setSelected(true);
        btnHead.setSelected(false);
        btnWork.setSelected(false);

        JToolBar toolbar = new JToolBar();
        toolbar.setFloatable(false);
        if (data.isStash()) {
            toolbar.add(btnBase);
            toolbar.add(btnHead);
            toolbar.add(btnWork);
        }

        // --- Stash lifecycle buttons (use holder array for tc reference) ---
        final TopComponent[] tcRef = new TopComponent[1];
        toolbar.add(Box.createHorizontalStrut(32));

        JButton btnDropStash = new JButton(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_Drop"),
                ThemeManager.getIcon("stash_drop.svg", PluginSettings.getToolbarIconSize()));
        JButton btnApplyStash = new JButton(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_Apply"),
                ThemeManager.getIcon("stash_apply.svg", PluginSettings.getToolbarIconSize()));
        btnApplyStash.setHorizontalTextPosition(SwingConstants.RIGHT);
        btnApplyStash.setToolTipText(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_ApplyStashTooltip"));
        btnApplyStash.addActionListener(ev -> {
            btnApplyStash.setEnabled(false);
            btnDropStash.setEnabled(false);
            GIT_RP.post(() -> {
                try {
                    String stashRef = "stash@{" + data.stashIndex() + "}";
                    runGit(data.repoDir(), "git", "stash", "apply", stashRef);
                    SwingUtilities.invokeLater(() -> {
                        DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(
                                NbBundle.getMessage(UIBundle.class, "MSG_StashApplied"),
                                NotifyDescriptor.INFORMATION_MESSAGE));
                        btnApplyStash.setEnabled(true);
                        btnDropStash.setEnabled(true);
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        LOG.warn("Failed to apply stash: {0}", ExceptionUtils.getMessage(ex));
                        showStashError(tcRef[0], ex);
                        btnApplyStash.setEnabled(true);
                        btnDropStash.setEnabled(true);
                    });
                }
            });
        });

        btnDropStash.setHorizontalTextPosition(SwingConstants.RIGHT);
        btnDropStash.setToolTipText(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_DropStashTooltip"));
        btnDropStash.addActionListener(ev -> {
            Object confirm = DialogDisplayer.getDefault().notify(new NotifyDescriptor.Confirmation(
                    NbBundle.getMessage(UIBundle.class, "MSG_ConfirmDropStash", data.stashIndex()),
                    NbBundle.getMessage(UIBundle.class, "TITLE_DropStash"),
                    NotifyDescriptor.YES_NO_OPTION,
                    NotifyDescriptor.WARNING_MESSAGE));
            if (confirm != NotifyDescriptor.YES_OPTION) return;

            btnApplyStash.setEnabled(false);
            btnDropStash.setEnabled(false);
            GIT_RP.post(() -> {
                try {
                    String stashRef = "stash@{" + data.stashIndex() + "}";
                    runGit(data.repoDir(), "git", "stash", "drop", stashRef);
                    SwingUtilities.invokeLater(() -> {
                        if (tcRef[0] != null) tcRef[0].close();
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        LOG.warn("Failed to drop stash: {0}", ExceptionUtils.getMessage(ex));
                        showStashError(tcRef[0], ex);
                        btnApplyStash.setEnabled(true);
                        btnDropStash.setEnabled(true);
                    });
                }
            });
        });

        if (data.isStash()) {
            toolbar.add(btnApplyStash);
            toolbar.add(btnDropStash);
        }

        // Wire toggle → swap file list contents
        btnBase.addActionListener((ActionEvent ev) -> {
            switchTo(listModel, fileList, diffPanel, data.primaryDiffs());
        });
        btnHead.addActionListener((ActionEvent ev) -> {
            switchTo(listModel, fileList, diffPanel, data.headDiffs());
        });
        btnWork.addActionListener((ActionEvent ev) -> {
            switchTo(listModel, fileList, diffPanel, data.workTreeDiffs());
        });

        // Wire file selection → diff view
        fileList.addListSelectionListener((ListSelectionEvent ev) -> {
            if (ev.getValueIsAdjusting()) return;
            FileDiff sel = fileList.getSelectedValue();
            if (sel != null) updateDiffView(diffPanel, sel, fileList, data.isStash());
        });

        // Layout: toolbar on top, file list left, diff right
        JPanel leftPanel = new JPanel(new BorderLayout());
        leftPanel.add(toolbar, BorderLayout.NORTH);

        JScrollPane listScroll = new JScrollPane(fileList);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        leftPanel.add(listScroll, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, diffPanel);
        // Size left panel to fit widest content: toolbar total width + file names
        toolbar.doLayout();
        split.setDividerLocation(listPanelWidth(fileList, toolbar.getPreferredSize().width,
                List.of(data.primaryDiffs(), data.headDiffs(), data.workTreeDiffs())));
        split.setResizeWeight(0.0);

        TopComponent tc = new TopComponent();
        tcRef[0] = tc;
        tc.setLayout(new BorderLayout());
        tc.add(split, BorderLayout.CENTER);
        tc.setDisplayName(data.isStash()
                ? NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_TopComponentName", data.title())
                : data.title());
        tc.putClientProperty("PersistenceType", "Never");

        // Key bindings for navigating files in the list
        listModel.clear();
        tc.getActionMap().put("prevFile", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { navigateFileToList(fileList, -1); }
        });
        tc.getActionMap().put("nextFile", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { navigateFileToList(fileList, 1); }
        });
        tc.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, InputEvent.CTRL_DOWN_MASK), "prevFile");
        tc.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_PERIOD, InputEvent.CTRL_DOWN_MASK), "nextFile");

        tc.open();
        tc.requestActive();

        // Start with primary diffs
        switchTo(listModel, fileList, diffPanel, data.primaryDiffs());
    }

    /**
     * Width for the file list: the widest rendered label, plus 50px for the icon, gap and
     * scroll bar, but never narrower than the toolbar it sits above.
     */
    static int listPanelWidth(JList<FileDiff> fileList, int toolbarWidth, List<List<FileDiff>> groups) {
        Font font = fileList.getFont();
        if (font == null) font = UIManager.getFont("Label.font");
        FontMetrics fm = fileList.getFontMetrics(font);
        int widestCell = groups.stream()
                .flatMap(List::stream)
                .mapToInt(fd -> fm.stringWidth(displayName(fd)))
                .max().orElse(0);
        return Math.max(widestCell + 50, toolbarWidth);
    }

    private static void switchTo(DefaultListModel<FileDiff> model, JList<FileDiff> list,
                          JPanel diffPanel, List<FileDiff> diffs) {
        Runnable task = () -> {
            model.clear();
            diffs.forEach(model::addElement);
            diffPanel.removeAll();
            diffPanel.revalidate();
            diffPanel.repaint();
            if (!diffs.isEmpty()) list.setSelectedIndex(0);
        };
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    private static void updateDiffView(JPanel diffPanel, FileDiff fd, JList<FileDiff> fileList, boolean isStash) {
        Runnable task = () -> {
            diffPanel.removeAll();
            String name = new File(fd.filePath()).getName();
            String baseContent = sanitizeDiffContent(fd.headContent());
            String stashContent = sanitizeDiffContent(fd.stashContent());
            try {
                if (fd.binary()) {
                    JLabel binaryLabel = new JLabel(NbBundle.getMessage(
                            UIBundle.class, "CTL_StashDiffAction_BinaryFile"), JLabel.CENTER);
                    binaryLabel.setFont(binaryLabel.getFont().deriveFont(Font.ITALIC, 16f));
                    binaryLabel.setForeground(new Color(128, 128, 128));
                    diffPanel.add(binaryLabel, BorderLayout.CENTER);
                    diffPanel.revalidate();
                    diffPanel.repaint();
                    return;
                }
                // Identical content: show clear message instead of empty diff view
                if (baseContent.equals(stashContent)) {
                    JLabel identicalLabel = new JLabel(NbBundle.getMessage(
                            UIBundle.class, "CTL_StashDiffAction_FilesIdentical"), JLabel.CENTER);
                    identicalLabel.setFont(identicalLabel.getFont().deriveFont(Font.ITALIC, 16f));
                    identicalLabel.setForeground(new Color(128, 128, 128));
                    diffPanel.add(identicalLabel, BorderLayout.CENTER);
                    diffPanel.revalidate();
                    diffPanel.repaint();
                    return;
                }

                String mime = LanguageResolver.fromPathToMime(name);
                String baseTitle = fd.leftLabel() != null
                        ? fd.leftLabel()
                        : "Base (" + statusName(fd.status()) + ")";
                StreamSource base = StreamSource.createSource(
                        name + " (base)", baseTitle, mime,
                        new InputStreamReader(
                            new ByteArrayInputStream(baseContent.getBytes(StandardCharsets.UTF_8)),
                            StandardCharsets.UTF_8));
                String modifiedTitle = fd.rightLabel() != null ? fd.rightLabel()
                        : !isStash ? "Modified" : (fd.conflict()
                        ? "<html>Stash (<font color='red'>Conflict</font>)</html>"
                        : "Stash");
                StreamSource modified = StreamSource.createSource(
                        name + " (modified)", modifiedTitle, mime,
                        new InputStreamReader(
                            new ByteArrayInputStream(stashContent.getBytes(StandardCharsets.UTF_8)),
                            StandardCharsets.UTF_8));
                DiffController ctrl = DiffController.createEnhanced(base, modified);
                JComponent diffView = ctrl.getJComponent();
                PropertyChangeListener diffListener = evt -> {
                    if (DiffController.PROP_DIFFERENCES.equals(evt.getPropertyName())) {
                        SwingUtilities.invokeLater(() -> applyDiffFont(diffView));
                    }
                };
                ctrl.addPropertyChangeListener(diffListener);

                // Wrap diff view: nav buttons above the view, aligned left
                JPanel wrapper = new JPanel(new BorderLayout());
                int navIconSize = 16;
                JPanel navBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
                navBar.setOpaque(false);
                JButton prevBtn = new JButton(ThemeManager.getIcon("up.svg", navIconSize));
                JButton nextBtn = new JButton(ThemeManager.getIcon("down.svg", navIconSize));
                prevBtn.setMargin(new Insets(4, 8, 4, 8));
                nextBtn.setMargin(new Insets(4, 8, 4, 8));
                prevBtn.setToolTipText(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_PrevDiff"));
                nextBtn.setToolTipText(NbBundle.getMessage(UIBundle.class, "CTL_StashDiffAction_NextDiff"));
                prevBtn.addActionListener(e -> {
                    int i = ctrl.getDifferenceIndex();
                    if (i > 0) ctrl.setLocation(DiffController.DiffPane.Base,
                            DiffController.LocationType.DifferenceIndex, i - 1);
                });
                nextBtn.addActionListener(e -> {
                    int i = ctrl.getDifferenceIndex();
                    int cnt = ctrl.getDifferenceCount();
                    if (i < cnt - 1) ctrl.setLocation(DiffController.DiffPane.Base,
                            DiffController.LocationType.DifferenceIndex, i + 1);
                });
                navBar.add(prevBtn);
                navBar.add(nextBtn);
                wrapper.add(navBar, BorderLayout.NORTH);
                wrapper.add(diffView, BorderLayout.CENTER);

                // Register file-navigation shortcuts on wrapper so they work even
                // when focus is inside the DiffController component hierarchy.
                wrapper.getActionMap().put("prevFile", new AbstractAction() {
                    @Override public void actionPerformed(ActionEvent e) { navigateFileToList(fileList, -1); }
                });
                wrapper.getActionMap().put("nextFile", new AbstractAction() {
                    @Override public void actionPerformed(ActionEvent e) { navigateFileToList(fileList, 1); }
                });
                wrapper.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
                        KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, InputEvent.CTRL_DOWN_MASK), "prevFile");
                wrapper.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
                        KeyStroke.getKeyStroke(KeyEvent.VK_PERIOD, InputEvent.CTRL_DOWN_MASK), "nextFile");

                diffPanel.add(wrapper, BorderLayout.CENTER);
                // Apply font immediately and re-apply on property changes (tab switches)
                SwingUtilities.invokeLater(() -> applyDiffFont(diffView));
                // Also re-apply when component becomes visible (covers initial render)
                diffView.addHierarchyListener(e -> {
                    if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0
                            && diffView.isShowing()) {
                        SwingUtilities.invokeLater(() -> applyDiffFont(diffView));
                    }
                });
            } catch (Exception ex) {
                LOG.warn("Enhanced diff view failed for {0}: {1}", fd.filePath(), ExceptionUtils.getMessage(ex));
                // Resilient fallback: a corrupted/undecodable stream must still
                // show its (sanitized) content instead of bailing out to an
                // error pane. Render both sides as read-only monospace text.
                diffPanel.add(buildPlainTextFallback(name, baseContent, stashContent), BorderLayout.CENTER);
            }
            diffPanel.revalidate();
            diffPanel.repaint();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            SwingUtilities.invokeLater(task);
        }
    }

    private static void applyDiffFont(JComponent diffView) {
        Font diffFont = ThemeManager.getDiffMonospaceFont();
        setFontRecursive(diffView, diffFont);
        diffView.revalidate();
        diffView.repaint();
    }

    /**
     * Read-only fallback shown when the enhanced diff view cannot render a
     * (possibly corrupted) stream. Presents both sides as monospace text so the
     * user still sees the data instead of an empty error pane.
     */
    private static JComponent buildPlainTextFallback(String name, String baseContent, String stashContent) {
        Font mono = ThemeManager.getDiffMonospaceFont();
        JTextArea baseArea = createReadOnlyTextArea(baseContent, mono);
        JTextArea modArea = createReadOnlyTextArea(stashContent, mono);
        JPanel basePane = wrapTextArea(name + " (base)", baseArea);
        JPanel modPane = wrapTextArea(name + " (modified)", modArea);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, basePane, modPane);
        split.setResizeWeight(0.5);
        return split;
    }

    private static JTextArea createReadOnlyTextArea(String content, Font font) {
        JTextArea area = new JTextArea(content);
        area.setEditable(false);
        area.setFont(font);
        area.setLineWrap(false);
        area.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        return area;
    }

    private static JPanel wrapTextArea(String title, JTextArea area) {
        JPanel pane = new JPanel(new BorderLayout());
        JLabel header = new JLabel(title);
        header.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        pane.add(header, BorderLayout.NORTH);
        pane.add(new JScrollPane(area), BorderLayout.CENTER);
        return pane;
    }

    private static void setFontRecursive(Component c, Font font) {
        if (c instanceof JTextComponent) {
            c.setFont(font);
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                setFontRecursive(child, font);
            }
        }
    }




    /** Show a user-friendly error dialog. */
    private static void showStashError(Component parent, Exception ex) {
        String msg = ExceptionUtils.getMessage(ex);
        DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(
                msg != null ? msg : NbBundle.getMessage(UIBundle.class, "MSG_UnknownError"),
                NotifyDescriptor.ERROR_MESSAGE));
    }

    // --- Inner types ---

    static class FileDiffCellRenderer extends DefaultListCellRenderer {
        private static final Icon FILE_ICON = ThemeManager.getIcon("file.svg", 16);

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof FileDiff fd) {
                Font mono = getFont().deriveFont(Font.PLAIN);
                setFont(mono);
                setIcon(FILE_ICON);
                setIconTextGap(8);
                setText(displayName(fd));
                setToolTipText(fd.filePath());
                setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
            }
            return this;
        }
    }

    /** File-list label: the file's base name plus the hunk label when present. */
    private static String displayName(FileDiff fd) {
        String name = new File(fd.filePath()).getName();
        return fd.hunkLabel() != null ? name + " : " + fd.hunkLabel() : name;
    }

    /**
     * Opens the same file-list + diff view for any set of file changes that
     * already carry both sides. Used by commit-range and permission diffs.
     */
    public static void openMultiFileDiff(String title, List<FileDiff> diffs) {
        openPanel(new DiffContext(false, title, null, -1, diffs, List.of(), List.of()));
    }

    /**
     * Opens a TopComponent with the same file-list + diff view layout as stash
     * diff, but for permission-request file changes. Each diff view includes
     * prev/next hunk navigation buttons.
     */
    public static void openPermissionDiffView(List<FileChange> changes) {
        // Count occurrences per file path to detect multi-hunk files
        Map<String, Integer> pathCount = new HashMap<>();
        for (FileChange fc : changes) {
            pathCount.merge(fc.filePath(), 1, Integer::sum);
        }
        Map<String, Integer> hunkIndex = new HashMap<>();

        List<FileDiff> diffs = new ArrayList<>();
        for (FileChange fc : changes) {
            String hunkLabel = null;
            int count = pathCount.getOrDefault(fc.filePath(), 1);
            if (count > 1) {
                int n = hunkIndex.merge(fc.filePath(), 1, Integer::sum);
                hunkLabel = "H" + n;
            }
            diffs.add(fileChangeToFileDiff(fc, hunkLabel));
        }

        DiffContext context = new DiffContext(false, "Changed Files (" + changes.size() + ")",
                null, -1, diffs, List.of(), List.of());
        openPanel(context);
    }

    private static FileDiff fileChangeToFileDiff(FileChange fc, String hunkLabel) {
        return new FileDiff(fc.filePath(), String.valueOf(fc.status()),
                fc.oldContent(), fc.newContent(), false, null, hunkLabel);
    }

    private static void navigateFileToList(JList<FileDiff> list, int direction) {
        int idx = list.getSelectedIndex();
        int next = Math.max(0, Math.min(idx + direction, list.getModel().getSize() - 1));
        if (next != idx) list.setSelectedIndex(next);
    }

    /** One file in a multi-file diff. {@code leftLabel}, {@code rightLabel} and {@code hunkLabel}
     *  may be null to select the default titles. */
    record FileDiff(String filePath, String status, String headContent, String stashContent,
            boolean conflict, String leftLabel, String hunkLabel, String rightLabel, boolean binary) {

        FileDiff(String filePath, String status, String headContent, String stashContent) {
            this(filePath, status, headContent, stashContent, false, null, null);
        }

        FileDiff(String filePath, String status, String headContent, String stashContent, boolean conflict) {
            this(filePath, status, headContent, stashContent, conflict, null, null);
        }

        FileDiff(String filePath, String status, String headContent, String stashContent, boolean conflict,
                String leftLabel) {
            this(filePath, status, headContent, stashContent, conflict, leftLabel, null);
        }

        FileDiff(String filePath, String status, String headContent, String stashContent, boolean conflict,
                String leftLabel, String hunkLabel) {
            this(filePath, status, headContent, stashContent, conflict, leftLabel, hunkLabel, null, false);
        }

        /** A file from a commit-range diff; both side labels are the revisions. */
        static FileDiff forRange(String filePath, String status, String before, String after,
                String leftLabel, String rightLabel, boolean binary) {
            return new FileDiff(filePath, status, before, after, false, leftLabel, null, rightLabel, binary);
        }
    }

    /** The file lists and labels for one diff panel. */
    private record DiffContext(boolean isStash, String title, File repoDir, int stashIndex,
            List<FileDiff> primaryDiffs, List<FileDiff> headDiffs, List<FileDiff> workTreeDiffs) {
    }
}
