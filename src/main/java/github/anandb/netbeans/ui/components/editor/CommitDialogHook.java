package github.anandb.netbeans.ui.components.editor;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.HeadlessException;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;

import javax.swing.Box;
import javax.swing.GroupLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.openide.modules.OnStart;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.support.CommitMessageSupport;
import github.anandb.netbeans.support.CommitMessageSupport.CommitDiffContext;
import github.anandb.netbeans.support.CommitMessageSupport.DiffScope;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.VcsUtils;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Runtime Swing hook that injects a Generate / Cancel button and inline status label above the
 * commit message text area in NetBeans' Git ({@code GitCommitPanel}) and Mercurial
 * ({@code CommitPanel}) Commit dialogs.
 *
 * <p>Controlled live by {@link PluginSettings#isAiCommitMessageEnabled()}: keeps zero AWT
 * listeners registered while disabled and degrades silently (logging at {@code FINE}) if
 * NetBeans dialog internals differ.</p>
 */
@OnStart
public final class CommitDialogHook implements Runnable, PreferenceChangeListener {

    private static final Logger LOG = Logger.from(CommitDialogHook.class);

    static final String GIT_COMMIT_PANEL_CLASS = "org.netbeans.modules.git.ui.commit.GitCommitPanel"; // NOI18N
    static final String HG_COMMIT_PANEL_CLASS = "org.netbeans.modules.mercurial.ui.commit.CommitPanel"; // NOI18N

    static final String CLIENT_PROP_INJECTED = "beanbot.aiCommitMessageInjected"; // NOI18N
    static final String WRAPPER_NAME = "beanbot.aiCommitMessageWrapper"; // NOI18N
    static final String ACTION_BUTTON_NAME = "beanbot.aiCommitMessageButton"; // NOI18N
    static final String STATUS_LABEL_NAME = "beanbot.aiCommitMessageStatus"; // NOI18N

    /** Maximum displayed characters on the inline status label to prevent dialog width distortion. */
    static final int MAX_STATUS_CHARS = 90;

    /** Strong reference so the singleton survives while installed. */
    private static CommitDialogHook instance;

    private final AWTEventListener awtListener = this::onAwtEvent;
    private boolean awtListenerInstalled;

    /** Detected NetBeans commit panel and its VCS flavor. */
    record DetectedPanel(Container panel, VcsUtils.VcsType vcsType) {}

    /** Snapshot of commit dialog state captured on the EDT before running VCS commands off-EDT. */
    record CommitDialogSnapshot(
            VcsUtils.VcsType vcsType,
            File repositoryRoot,
            List<File> includedFiles,
            File sampleFile,
            DiffScope scope) {}

    @Override
    public void run() {
        if (instance != null) {
            return;
        }
        instance = this;
        PlatformBridge.prefStoreSafe().addChangeListener(this);
        SwingUtilities.invokeLater(() -> syncAwtListener(PluginSettings.isAiCommitMessageEnabled()));
    }

    @Override
    public void preferenceChange(PreferenceChangeEvent evt) {
        if (PreferenceKeys.AI_COMMIT_MESSAGE.equals(evt.getKey())) {
            boolean enabled = PlatformBridge.prefStoreSafe()
                    .getBoolean(PreferenceKeys.AI_COMMIT_MESSAGE, true);
            SwingUtilities.invokeLater(() -> syncAwtListener(enabled));
        }
    }

    void syncAwtListener(boolean enabled) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> syncAwtListener(enabled));
            return;
        }
        try {
            Toolkit toolkit = Toolkit.getDefaultToolkit();
            if (enabled && !awtListenerInstalled) {
                toolkit.addAWTEventListener(awtListener, AWTEvent.WINDOW_EVENT_MASK);
                awtListenerInstalled = true;
            } else if (!enabled && awtListenerInstalled) {
                toolkit.removeAWTEventListener(awtListener);
                awtListenerInstalled = false;
            }
        } catch (HeadlessException | SecurityException ex) {
            LOG.log(Level.FINE, "Could not update CommitDialogHook AWT listener: {0}", ex.getMessage());
        }
    }

    boolean isAwtListenerInstalled() {
        return awtListenerInstalled;
    }

    private void onAwtEvent(AWTEvent event) {
        if (!(event instanceof WindowEvent we) || we.getID() != WindowEvent.WINDOW_OPENED) {
            return;
        }
        Window window = we.getWindow();
        if (window == null) {
            return;
        }
        DetectedPanel detected = detectCommitPanel(window);
        if (detected != null) {
            attachToPanel(detected.panel(), window, detected.vcsType());
        }
    }

    /** Finds a Git or Mercurial Commit panel anywhere inside {@code root}, or {@code null}. */
    static DetectedPanel detectCommitPanel(Container root) {
        if (root == null) {
            return null;
        }
        VcsUtils.VcsType self = classifyCommitPanel(root.getClass());
        if (self != null) {
            return new DetectedPanel(root, self);
        }
        for (Component child : root.getComponents()) {
            if (child instanceof Container container) {
                DetectedPanel found = detectCommitPanel(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static VcsUtils.VcsType classifyCommitPanel(Class<?> type) {
        for (Class<?> k = type; k != null; k = k.getSuperclass()) {
            String name = k.getName();
            if (GIT_COMMIT_PANEL_CLASS.equals(name)) {
                return VcsUtils.VcsType.GIT;
            }
            if (HG_COMMIT_PANEL_CLASS.equals(name)) {
                return VcsUtils.VcsType.HG;
            }
        }
        return null;
    }

    /**
     * Injects the Generate/Cancel toolbar above {@code commitPanel}'s {@code messageTextArea}
     * scroll pane and wires up {@link CommitMessageGenerator} plus window-close cleanup.
     *
     * @return {@code true} if the bar was newly injected, {@code false} if already injected or
     *         the expected dialog structure was not found
     */
    static boolean attachToPanel(Container commitPanel, Window ownerWindow, VcsUtils.VcsType vcsType) {
        if (commitPanel == null || vcsType == null) {
            return false;
        }
        JTextArea messageTextArea = findMessageTextArea(commitPanel);
        if (messageTextArea == null) {
            LOG.log(Level.FINE, "Commit dialog has no messageTextArea; skipping AI commit hook");
            return false;
        }
        JScrollPane scrollPane = (JScrollPane) SwingUtilities.getAncestorOfClass(
                JScrollPane.class, messageTextArea);
        if (scrollPane == null) {
            LOG.log(Level.FINE, "Commit dialog messageTextArea is not inside a JScrollPane; skipping");
            return false;
        }
        if (scrollPane.getClientProperty(CLIENT_PROP_INJECTED) != null) {
            return false;
        }

        JButton actionButton = new JButton(UIUtils.msg("BTN_GenerateCommitMessage"));
        actionButton.setName(ACTION_BUTTON_NAME);
        actionButton.setToolTipText(UIUtils.msg("TT_GenerateCommitMessage"));
        actionButton.setFocusPainted(false);
        actionButton.setMargin(new Insets(2, 8, 2, 8));

        JLabel statusLabel = new JLabel("");
        statusLabel.setName(STATUS_LABEL_NAME);
        try {
            statusLabel.setForeground(ThemeManager.getCurrentTheme().base1());
        } catch (RuntimeException ignored) {
            // Keep LAF default foreground in minimal headless environments.
        }

        JLabel messageLabel = findMessageLabel(commitPanel, messageTextArea);
        boolean injected = messageLabel != null
                && injectNextToLabel(messageLabel, scrollPane, actionButton, statusLabel);
        if (!injected) {
            JPanel bar = new JPanel(new BorderLayout(8, 0));
            bar.setOpaque(false);
            bar.add(actionButton, BorderLayout.WEST);
            bar.add(statusLabel, BorderLayout.CENTER);
            if (!injectBarAboveScrollPane(scrollPane, bar)) {
                return false;
            }
        }

        CommitMessageGenerator generator = new CommitMessageGenerator(
                messageTextArea,
                () -> {
                    CommitDialogSnapshot snapshot = extractSnapshot(commitPanel, vcsType);
                    return () -> collectFromSnapshot(snapshot);
                },
                busy -> {
                    actionButton.setText(UIUtils.msg(
                            busy ? "BTN_CancelCommitMessage" : "BTN_GenerateCommitMessage"));
                    actionButton.setToolTipText(UIUtils.msg(
                            busy ? "TT_CancelCommitMessage" : "TT_GenerateCommitMessage"));
                },
                text -> applyStatus(statusLabel, text));

        actionButton.addActionListener(e -> {
            if (generator.isBusy()) {
                generator.cancel();
            } else {
                generator.start();
            }
        });

        if (ownerWindow != null) {
            ownerWindow.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    generator.dispose();
                }

                @Override
                public void windowClosed(WindowEvent e) {
                    generator.dispose();
                    ownerWindow.removeWindowListener(this);
                }
            });
        }
        return true;
    }

    /** Updates {@code statusLabel} with a single-line capped summary while keeping the full collapsed text in its tooltip. */
    static void applyStatus(JLabel statusLabel, String text) {
        String collapsed = collapseStatusText(text);
        statusLabel.setText(formatStatusText(collapsed));
        statusLabel.setToolTipText(collapsed.isEmpty() ? null : collapsed);
    }

    static String collapseStatusText(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean inWhitespace = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!inWhitespace) {
                    out.append(' ');
                    inWhitespace = true;
                }
            } else {
                out.append(c);
                inWhitespace = false;
            }
        }
        return out.toString().strip();
    }

    static String formatStatusText(String text) {
        String collapsed = collapseStatusText(text);
        if (collapsed.length() <= MAX_STATUS_CHARS) {
            return collapsed;
        }
        return collapsed.substring(0, MAX_STATUS_CHARS - 1).stripTrailing() + "\u2026";
    }

    /**
     * Wraps {@code messageLabel} in a baseline-aligned horizontal container placing
     * {@code actionButton} and {@code statusLabel} immediately to its right with spacing.
     */
    static boolean injectNextToLabel(
            JLabel messageLabel, JScrollPane scrollPane, JButton actionButton, JLabel statusLabel) {
        if (messageLabel == null || scrollPane == null || actionButton == null || statusLabel == null
                || scrollPane.getClientProperty(CLIENT_PROP_INJECTED) != null) {
            return false;
        }
        Container parent = messageLabel.getParent();
        if (parent == null) {
            return false;
        }
        FlowLayout flow = new FlowLayout(FlowLayout.LEFT, 0, 0);
        flow.setAlignOnBaseline(true);
        JPanel wrapper = new JPanel(flow) {
            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }
        };
        wrapper.setName(WRAPPER_NAME);
        wrapper.setOpaque(false);
        wrapper.setAlignmentX(messageLabel.getAlignmentX());
        wrapper.setAlignmentY(messageLabel.getAlignmentY());

        if (!replaceInParent(parent, messageLabel, wrapper, () -> {
            wrapper.add(messageLabel);
            wrapper.add(Box.createHorizontalStrut(10));
            wrapper.add(actionButton);
            wrapper.add(Box.createHorizontalStrut(8));
            wrapper.add(statusLabel);
        })) {
            return false;
        }
        scrollPane.putClientProperty(CLIENT_PROP_INJECTED, Boolean.TRUE);
        parent.revalidate();
        parent.repaint();
        return true;
    }

    /**
     * Fallback layout when no header label is found: wraps {@code scrollPane} in a
     * {@code BorderLayout} container with {@code bar} at {@code NORTH}.
     */
    static boolean injectBarAboveScrollPane(JScrollPane scrollPane, JPanel bar) {
        if (scrollPane == null || bar == null || scrollPane.getClientProperty(CLIENT_PROP_INJECTED) != null) {
            return false;
        }
        Container parent = scrollPane.getParent();
        if (parent == null) {
            return false;
        }
        JPanel wrapper = new JPanel(new BorderLayout(0, 4));
        wrapper.setName(WRAPPER_NAME);
        wrapper.setOpaque(false);
        wrapper.setAlignmentX(scrollPane.getAlignmentX());
        wrapper.setAlignmentY(scrollPane.getAlignmentY());

        if (!replaceInParent(parent, scrollPane, wrapper, () -> {
            wrapper.add(bar, BorderLayout.NORTH);
            wrapper.add(scrollPane, BorderLayout.CENTER);
        })) {
            return false;
        }
        scrollPane.putClientProperty(CLIENT_PROP_INJECTED, Boolean.TRUE);
        parent.revalidate();
        parent.repaint();
        return true;
    }

    private static boolean replaceInParent(
            Container parent, Component existing, JPanel wrapper, Runnable populateWrapper) {
        LayoutManager layout = parent.getLayout();
        if (layout instanceof GroupLayout groupLayout) {
            // Replace before reparenting existing: adding existing to wrapper first would
            // remove it from parent and drop its GroupLayout ComponentInfo entry.
            groupLayout.replace(existing, wrapper);
            populateWrapper.run();
            return true;
        }
        if (layout instanceof BorderLayout borderLayout) {
            Object constraints = borderLayout.getConstraints(existing);
            parent.remove(existing);
            populateWrapper.run();
            parent.add(wrapper, constraints != null ? constraints : BorderLayout.CENTER);
            return true;
        }
        if (layout instanceof GridBagLayout gridBagLayout) {
            GridBagConstraints gbc = gridBagLayout.getConstraints(existing);
            parent.remove(existing);
            populateWrapper.run();
            parent.add(wrapper, gbc);
            return true;
        }
        int index = indexOfComponent(parent, existing);
        if (index < 0) {
            return false;
        }
        parent.remove(index);
        populateWrapper.run();
        parent.add(wrapper, index);
        return true;
    }

    static JLabel findMessageLabel(Container commitPanel, JTextArea messageTextArea) {
        JLabel byLabelFor = findLabelFor(commitPanel, messageTextArea);
        if (byLabelFor != null) {
            return byLabelFor;
        }
        Object direct = readField(commitPanel, "messageLabel");
        if (direct instanceof JLabel label) {
            return label;
        }
        Object hgDirect = readField(commitPanel, "jLabel1");
        if (hgDirect instanceof JLabel label) {
            return label;
        }
        return findFieldLabelInChildren(commitPanel, "messageLabel");
    }

    private static JLabel findLabelFor(Container container, Component target) {
        if (container == null || target == null) {
            return null;
        }
        for (Component child : container.getComponents()) {
            if (child instanceof JLabel label && label.getLabelFor() == target) {
                return label;
            }
            if (child instanceof Container nested) {
                JLabel found = findLabelFor(nested, target);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JLabel findFieldLabelInChildren(Container container, String fieldName) {
        for (Component child : container.getComponents()) {
            if (child instanceof JPanel panel) {
                Object field = readField(panel, fieldName);
                if (field instanceof JLabel label) {
                    return label;
                }
            }
            if (child instanceof Container nested) {
                JLabel found = findFieldLabelInChildren(nested, fieldName);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static int indexOfComponent(Container parent, Component target) {
        int count = parent.getComponentCount();
        for (int i = 0; i < count; i++) {
            if (parent.getComponent(i) == target) {
                return i;
            }
        }
        return -1;
    }

    static JTextArea findMessageTextArea(Container commitPanel) {
        Object direct = readField(commitPanel, "messageTextArea");
        if (direct instanceof JTextArea area) {
            return area;
        }
        JTextArea fromChildField = findMessageTextAreaFieldInChildren(commitPanel);
        if (fromChildField != null) {
            return fromChildField;
        }
        return findFirstEditableTextAreaInScrollPane(commitPanel);
    }

    private static JTextArea findMessageTextAreaFieldInChildren(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JPanel panel) {
                Object field = readField(panel, "messageTextArea");
                if (field instanceof JTextArea area) {
                    return area;
                }
            }
            if (child instanceof Container nested) {
                JTextArea found = findMessageTextAreaFieldInChildren(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JTextArea findFirstEditableTextAreaInScrollPane(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JTextArea area && area.isEditable()
                    && SwingUtilities.getAncestorOfClass(JScrollPane.class, area) != null) {
                return area;
            }
            if (child instanceof Container nested) {
                JTextArea found = findFirstEditableTextAreaInScrollPane(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Reads included files, filter mode, and repository root from a Git or Mercurial commit panel
     * via reflection. Degrades cleanly when internals differ so {@link CommitMessageSupport} can
     * fall back to repository-wide diffs.
     */
    static CommitDialogSnapshot extractSnapshot(Object commitPanel, VcsUtils.VcsType vcsType) {
        File repoRoot = extractRepositoryRoot(commitPanel);
        DiffScope scope = vcsType == VcsUtils.VcsType.GIT
                ? extractGitDiffScope(commitPanel) : DiffScope.AUTO;
        TableFiles tableFiles = extractCommitTableFiles(commitPanel);
        return new CommitDialogSnapshot(vcsType, repoRoot,
                tableFiles.includedFiles(), tableFiles.sampleFile(), scope);
    }

    static CommitDiffContext collectFromSnapshot(CommitDialogSnapshot snapshot) {
        VcsUtils.VcsInfo vcsInfo = resolveVcsInfo(snapshot);
        if (vcsInfo == null) {
            return CommitDiffContext.error("Repository root could not be resolved");
        }
        return CommitMessageSupport.collectDiff(vcsInfo, snapshot.includedFiles(), snapshot.scope());
    }

    private static VcsUtils.VcsInfo resolveVcsInfo(CommitDialogSnapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        if (snapshot.repositoryRoot() != null && snapshot.repositoryRoot().isDirectory()) {
            return new VcsUtils.VcsInfo(snapshot.repositoryRoot(), snapshot.vcsType());
        }
        if (snapshot.sampleFile() != null) {
            VcsUtils.VcsInfo found = findVcsInfoForFile(snapshot.sampleFile(), snapshot.vcsType());
            if (found != null) {
                return found;
            }
        }
        SessionControl session = PlatformBridge.sessionControl();
        String sessionDir = session != null ? session.getCurrentSessionDirectory() : null;
        if (sessionDir != null && !sessionDir.isBlank()) {
            VcsUtils.VcsInfo found = findVcsInfoForFile(new File(sessionDir), snapshot.vcsType());
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static VcsUtils.VcsInfo findVcsInfoForFile(File start, VcsUtils.VcsType preferredType) {
        File dir = start.isDirectory() ? start : start.getParentFile();
        if (dir == null) {
            return null;
        }
        String marker = preferredType == VcsUtils.VcsType.HG ? ".hg" : ".git";
        String root = VcsUtils.findRoot(dir.getAbsolutePath(), marker);
        if (root != null) {
            return new VcsUtils.VcsInfo(new File(root), preferredType);
        }
        return VcsUtils.findVcsInfo(dir.getAbsolutePath());
    }

    private static File extractRepositoryRoot(Object commitPanel) {
        Object repo = readField(commitPanel, "repository");
        if (repo instanceof File file) {
            return file;
        }
        Object fromGetter = invokeZeroArg(commitPanel, "getRepository");
        if (fromGetter instanceof File file) {
            return file;
        }
        Object root = readField(commitPanel, "root");
        return root instanceof File file ? file : null;
    }

    private static DiffScope extractGitDiffScope(Object commitPanel) {
        Object filter = invokeZeroArg(commitPanel, "getSelectedFilter");
        if (filter == null) {
            return DiffScope.AUTO;
        }
        Object idObj = invokeZeroArg(filter, "getID");
        if (!(idObj instanceof String id) || id.isBlank()) {
            return DiffScope.AUTO;
        }
        String upper = id.toUpperCase(Locale.ROOT);
        if (upper.contains("INDEX")) {
            return DiffScope.STAGED_ONLY;
        }
        if (upper.contains("WORKING")) {
            return DiffScope.WORKING_TREE;
        }
        return DiffScope.AUTO;
    }

    private record TableFiles(List<File> includedFiles, File sampleFile) {}

    private static TableFiles extractCommitTableFiles(Object commitPanel) {
        Object table = invokeZeroArg(commitPanel, "getCommitTable");
        if (table == null) {
            table = readField(commitPanel, "commitTable");
        }
        if (table == null) {
            return new TableFiles(null, null);
        }
        Object rawFiles = invokeZeroArg(table, "getCommitFiles");
        if (rawFiles == null) {
            return new TableFiles(null, null);
        }
        if (rawFiles instanceof Map<?, ?> map) {
            List<File> included = new ArrayList<>();
            File sample = null;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                File file = extractFile(entry.getKey());
                if (file != null && sample == null) {
                    sample = file;
                }
                if (file != null && !isExcludedOption(entry.getValue())) {
                    included.add(file);
                }
            }
            return new TableFiles(List.copyOf(included), sample);
        }
        if (rawFiles instanceof Collection<?> col) {
            List<File> included = new ArrayList<>();
            File sample = null;
            for (Object item : col) {
                File file = extractFile(item);
                if (file != null && sample == null) {
                    sample = file;
                }
                if (file != null && !isExcludedNode(item)) {
                    included.add(file);
                }
            }
            return new TableFiles(List.copyOf(included), sample);
        }
        if (rawFiles.getClass().isArray()) {
            int len = Array.getLength(rawFiles);
            List<File> included = new ArrayList<>(len);
            File sample = null;
            for (int i = 0; i < len; i++) {
                Object item = Array.get(rawFiles, i);
                File file = extractFile(item);
                if (file != null && sample == null) {
                    sample = file;
                }
                if (file != null && !isExcludedNode(item)) {
                    included.add(file);
                }
            }
            return new TableFiles(List.copyOf(included), sample);
        }
        return new TableFiles(null, null);
    }

    private static boolean isExcludedNode(Object item) {
        if (item == null || item instanceof File) {
            return false;
        }
        Object option = invokeZeroArg(item, "getCommitOptions");
        return option != null && isExcludedOption(option);
    }

    private static File extractFile(Object node) {
        if (node == null) {
            return null;
        }
        if (node instanceof File file) {
            return file;
        }
        Object value = invokeZeroArg(node, "getFile");
        return value instanceof File file ? file : null;
    }

    private static boolean isExcludedOption(Object option) {
        if (option == null) {
            return true;
        }
        if (option instanceof Enum<?> e && "EXCLUDE".equals(e.name())) {
            return true;
        }
        for (Class<?> k = option.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField("EXCLUDE");
                if (Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    if (f.get(null) == option) {
                        return true;
                    }
                }
            } catch (NoSuchFieldException ignored) {
                // Keep walking superclass hierarchy.
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                LOG.log(Level.FINE, "Could not inspect EXCLUDE constant: {0}", ex.getMessage());
                break;
            }
        }
        return "EXCLUDE".equalsIgnoreCase(String.valueOf(option).strip());
    }

    private static Object readField(Object target, String fieldName) {
        if (target == null) {
            return null;
        }
        for (Class<?> k = target.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field field = k.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // Keep walking superclass hierarchy.
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                LOG.log(Level.FINE, "Could not read field {0} on {1}: {2}",
                        new Object[] {fieldName, target.getClass().getName(), ex.getMessage()});
                return null;
            }
        }
        return null;
    }

    private static Object invokeZeroArg(Object target, String methodName) {
        if (target == null) {
            return null;
        }
        for (Class<?> k = target.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Method method = k.getDeclaredMethod(methodName);
                method.setAccessible(true);
                return method.invoke(target);
            } catch (NoSuchMethodException ignored) {
                // Keep walking superclass hierarchy.
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                LOG.log(Level.FINE, "Could not invoke {0}() on {1}: {2}",
                        new Object[] {methodName, target.getClass().getName(), ex.getMessage()});
                return null;
            }
        }
        return null;
    }
}
