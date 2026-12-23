package github.anandb.netbeans.ui.components.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.FlowLayout;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.GroupLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.CommitMessageSupport.DiffScope;
import github.anandb.netbeans.support.VcsUtils;
import github.anandb.netbeans.ui.components.editor.CommitDialogHook.CommitDialogSnapshot;

class CommitDialogHookTest {

    // Stand-ins mirroring NetBeans' GitCommitPanel and Mercurial CommitPanel reflection surface.

    private static final class FakeCommitOption {
        static final FakeCommitOption COMMIT = new FakeCommitOption("Commit");
        static final FakeCommitOption COMMIT_REMOVE = new FakeCommitOption("Remove");
        static final FakeCommitOption EXCLUDE = new FakeCommitOption("Exclude from Commit");
        private final String display;

        private FakeCommitOption(String display) {
            this.display = display;
        }

        @Override
        public String toString() {
            return display;
        }
    }

    private enum FakeHgCommitOption {
        COMMIT, ADD_AND_COMMIT, EXCLUDE
    }

    @SuppressWarnings("unused")
    private static final class FakeFileNode {
        private final File file;
        private final Object commitOptions;

        private FakeFileNode(File file) {
            this(file, null);
        }

        private FakeFileNode(File file, Object commitOptions) {
            this.file = file;
            this.commitOptions = commitOptions;
        }

        File getFile() {
            return file;
        }

        Object getCommitOptions() {
            return commitOptions;
        }
    }

    private static final class FakeGitFilter {
        private final String id;

        private FakeGitFilter(String id) {
            this.id = id;
        }

        String getID() {
            return id;
        }
    }

    private static final class FakeCommitTable {
        private final Object files;

        private FakeCommitTable(Object files) {
            this.files = files;
        }

        Object getCommitFiles() {
            return files;
        }
    }

    @SuppressWarnings("unused")
    private static final class FakeGitCommitPanel extends JPanel {
        private final File repository;
        private final FakeCommitTable commitTable;
        private final FakeGitFilter selectedFilter;
        private final JTextArea messageTextArea;

        private FakeGitCommitPanel(File repository, FakeCommitTable commitTable,
                FakeGitFilter selectedFilter, JTextArea messageTextArea) {
            this.repository = repository;
            this.commitTable = commitTable;
            this.selectedFilter = selectedFilter;
            this.messageTextArea = messageTextArea;
        }

        FakeCommitTable getCommitTable() {
            return commitTable;
        }

        FakeGitFilter getSelectedFilter() {
            return selectedFilter;
        }
    }

    @SuppressWarnings("unused")
    private static final class FakeHgCommitPanel extends JPanel {
        private final FakeCommitTable commitTable;
        private final JTextArea messageTextArea;

        private FakeHgCommitPanel(FakeCommitTable commitTable, JTextArea messageTextArea) {
            this.commitTable = commitTable;
            this.messageTextArea = messageTextArea;
        }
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
    void extractsGitIncludedFilesFilterAndRepository() {
        File repo = new File("/tmp/git-repo");
        File f1 = new File(repo, "src/A.java");
        File f2 = new File(repo, "src/B.java");
        Map<Object, Object> map = new LinkedHashMap<>();
        map.put(new FakeFileNode(f1), FakeCommitOption.COMMIT);
        map.put(new FakeFileNode(f2), FakeCommitOption.EXCLUDE);

        FakeGitCommitPanel stagedPanel = new FakeGitCommitPanel(
                repo, new FakeCommitTable(map), new FakeGitFilter("HEAD_VS_INDEX"), new JTextArea());
        CommitDialogSnapshot staged = CommitDialogHook.extractSnapshot(stagedPanel, VcsUtils.VcsType.GIT);

        assertEquals(repo, staged.repositoryRoot());
        assertEquals(DiffScope.STAGED_ONLY, staged.scope());
        assertEquals(List.of(f1), staged.includedFiles());

        FakeGitCommitPanel workingPanel = new FakeGitCommitPanel(
                repo, new FakeCommitTable(map), new FakeGitFilter("HEAD_VS_WORKING"), new JTextArea());
        CommitDialogSnapshot working = CommitDialogHook.extractSnapshot(workingPanel, VcsUtils.VcsType.GIT);
        assertEquals(DiffScope.WORKING_TREE, working.scope());
        assertEquals(List.of(f1), working.includedFiles());
    }

    @Test
    void extractsGitListAndArrayCommitFilesFilteringExcludedNodes() {
        File repo = new File("/tmp/git-repo");
        File f1 = new File(repo, "src/Included.java");
        File f2 = new File(repo, "src/Removed.java");
        File f3 = new File(repo, "src/Excluded.java");
        List<FakeFileNode> nodes = List.of(
                new FakeFileNode(f1, FakeCommitOption.COMMIT),
                new FakeFileNode(f2, FakeCommitOption.COMMIT_REMOVE),
                new FakeFileNode(f3, FakeCommitOption.EXCLUDE));

        FakeGitCommitPanel listPanel = new FakeGitCommitPanel(
                repo, new FakeCommitTable(nodes), new FakeGitFilter("HEAD_VS_INDEX"), new JTextArea());
        CommitDialogSnapshot listSnapshot = CommitDialogHook.extractSnapshot(listPanel, VcsUtils.VcsType.GIT);
        assertEquals(List.of(f1, f2), listSnapshot.includedFiles());

        FakeGitCommitPanel arrayPanel = new FakeGitCommitPanel(
                repo, new FakeCommitTable(nodes.toArray(FakeFileNode[]::new)),
                new FakeGitFilter("HEAD_VS_WORKING"), new JTextArea());
        CommitDialogSnapshot arraySnapshot = CommitDialogHook.extractSnapshot(arrayPanel, VcsUtils.VcsType.GIT);
        assertEquals(List.of(f1, f2), arraySnapshot.includedFiles());
    }

    @Test
    void applyStatusCollapsesWhitespaceCapsDisplayAndPreservesFullTooltip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel label = new JLabel();
            String raw = "Error:\n  line one   with\ttabs " + "a".repeat(120);
            CommitDialogHook.applyStatus(label, raw);

            assertFalse(label.getText().contains("\n"));
            assertTrue(label.getText().length() <= CommitDialogHook.MAX_STATUS_CHARS);
            assertTrue(label.getText().endsWith("\u2026"));
            assertNotNull(label.getToolTipText());
            assertFalse(label.getToolTipText().contains("\n"));
            assertTrue(label.getToolTipText().contains("line one with tabs"));
            assertTrue(label.getToolTipText().length() > CommitDialogHook.MAX_STATUS_CHARS);

            CommitDialogHook.applyStatus(label, "");
            assertEquals("", label.getText());
            assertNull(label.getToolTipText());
        });
    }

    @Test
    void extractsMercurialIncludedFilesAndExcludesExcludedRows() {
        File f1 = new File("/tmp/hg-repo/one.txt");
        File f2 = new File("/tmp/hg-repo/two.txt");
        File f3 = new File("/tmp/hg-repo/skip.txt");
        Map<Object, Object> map = new LinkedHashMap<>();
        map.put(new FakeFileNode(f1), FakeHgCommitOption.COMMIT);
        map.put(f2, FakeHgCommitOption.ADD_AND_COMMIT);
        map.put(new FakeFileNode(f3), FakeHgCommitOption.EXCLUDE);

        FakeHgCommitPanel hgPanel = new FakeHgCommitPanel(new FakeCommitTable(map), new JTextArea());
        CommitDialogSnapshot snapshot = CommitDialogHook.extractSnapshot(hgPanel, VcsUtils.VcsType.HG);

        assertNull(snapshot.repositoryRoot());
        assertEquals(DiffScope.AUTO, snapshot.scope());
        assertEquals(List.of(f1, f2), snapshot.includedFiles());
        assertEquals(f1, snapshot.sampleFile());
    }

    @Test
    void unreadableTableFallsBackToNullIncludedFiles() {
        CommitDialogSnapshot snapshot = CommitDialogHook.extractSnapshot(new JPanel(), VcsUtils.VcsType.GIT);
        assertNull(snapshot.includedFiles());
        assertEquals(DiffScope.AUTO, snapshot.scope());
    }

    @Test
    void injectsButtonNextToLabelInGroupLayoutIdempotently() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = new JTextArea();
            JScrollPane scroll = new JScrollPane(area);
            JLabel header = new JLabel("Commit Message:");
            header.setLabelFor(area);
            FakeGitCommitPanel panel = new FakeGitCommitPanel(
                    new File("/tmp/repo"), new FakeCommitTable(Map.of()),
                    new FakeGitFilter("HEAD_VS_INDEX"), area);

            GroupLayout layout = new GroupLayout(panel);
            panel.setLayout(layout);
            layout.setHorizontalGroup(layout.createParallelGroup()
                    .addComponent(header)
                    .addComponent(scroll));
            layout.setVerticalGroup(layout.createSequentialGroup()
                    .addComponent(header)
                    .addComponent(scroll));

            assertTrue(CommitDialogHook.attachToPanel(panel, null, VcsUtils.VcsType.GIT));
            // Second call must be a no-op (idempotent).
            assertFalse(CommitDialogHook.attachToPanel(panel, null, VcsUtils.VcsType.GIT));

            Component wrapper = findByName(panel, CommitDialogHook.WRAPPER_NAME);
            assertNotNull(wrapper);
            assertSame(panel, wrapper.getParent());
            assertSame(wrapper, header.getParent());
            assertSame(panel, scroll.getParent());
            assertTrue(((Container) wrapper).getLayout() instanceof FlowLayout);
            assertSame(wrapper, findByName(panel, CommitDialogHook.ACTION_BUTTON_NAME).getParent());
            assertSame(wrapper, findByName(panel, CommitDialogHook.STATUS_LABEL_NAME).getParent());
        });
    }

    @Test
    void injectsButtonNextToLabelInBoxLayoutHeaderRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = new JTextArea();
            JScrollPane scroll = new JScrollPane(area);
            JLabel header = new JLabel("Commit Message:");
            header.setLabelFor(area);
            header.setAlignmentY(Component.BOTTOM_ALIGNMENT);
            JLabel recent = new JLabel("Recent");

            JPanel headerRow = new JPanel();
            headerRow.setLayout(new BoxLayout(headerRow, BoxLayout.X_AXIS));
            headerRow.add(header);
            headerRow.add(Box.createHorizontalGlue());
            headerRow.add(recent);

            FakeHgCommitPanel panel = new FakeHgCommitPanel(new FakeCommitTable(Map.of()), area);
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.add(headerRow);
            panel.add(scroll);

            assertTrue(CommitDialogHook.attachToPanel(panel, null, VcsUtils.VcsType.HG));
            assertFalse(CommitDialogHook.attachToPanel(panel, null, VcsUtils.VcsType.HG));

            assertEquals(3, headerRow.getComponentCount());
            assertEquals(CommitDialogHook.WRAPPER_NAME, headerRow.getComponent(0).getName());
            assertSame(headerRow.getComponent(0), header.getParent());
            assertSame(panel, scroll.getParent());
            assertEquals(Component.BOTTOM_ALIGNMENT, headerRow.getComponent(0).getAlignmentY());
            assertSame(headerRow.getComponent(0), findByName(panel, CommitDialogHook.ACTION_BUTTON_NAME).getParent());
        });
    }

    @Test
    void fallsBackToScrollPaneBarWhenNoMessageLabelExists() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextArea area = new JTextArea();
            JScrollPane scroll = new JScrollPane(area);
            scroll.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel top = new JLabel("Top");
            JLabel bottom = new JLabel("Bottom");

            FakeHgCommitPanel panel = new FakeHgCommitPanel(new FakeCommitTable(Map.of()), area);
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.add(top);
            panel.add(scroll);
            panel.add(bottom);

            assertTrue(CommitDialogHook.attachToPanel(panel, null, VcsUtils.VcsType.HG));
            assertFalse(CommitDialogHook.attachToPanel(panel, null, VcsUtils.VcsType.HG));

            assertEquals(3, panel.getComponentCount());
            assertSame(top, panel.getComponent(0));
            assertEquals(CommitDialogHook.WRAPPER_NAME, panel.getComponent(1).getName());
            assertSame(bottom, panel.getComponent(2));
            assertEquals(Component.LEFT_ALIGNMENT, panel.getComponent(1).getAlignmentX());
            assertSame(panel.getComponent(1), scroll.getParent());
            assertTrue(((Container) panel.getComponent(1)).getLayout() instanceof BorderLayout);
        });
    }

    @Test
    void togglingListenerRegistersAndUnregistersCleanly() throws Exception {
        CommitDialogHook hook = new CommitDialogHook();
        try {
            SwingUtilities.invokeAndWait(() -> {
                hook.syncAwtListener(false);
                assertFalse(hook.isAwtListenerInstalled());

                hook.syncAwtListener(true);
                assertTrue(hook.isAwtListenerInstalled());

                hook.syncAwtListener(false);
                assertFalse(hook.isAwtListenerInstalled());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> hook.syncAwtListener(false));
        }
    }
}
