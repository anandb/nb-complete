package github.anandb.netbeans.ui.components.gotofile;

import github.anandb.netbeans.ui.common.UIUtils;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.logging.Level;
import github.anandb.netbeans.support.Logger;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.DefaultListSelectionModel;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListModel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import org.openide.cookies.OpenCookie;
import org.openide.filesystems.FileObject;
import org.openide.loaders.DataObject;

import github.anandb.netbeans.contract.FileCacheQuery;
import github.anandb.netbeans.pattern.FileNameMatcher;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Modeless "Go To File" dialog. Case-insensitive search across the cached index of every open
 * project: a plain query matches a file-name prefix or any substring of the project-relative path,
 * and a query containing glob characters is matched with NIO's glob syntax — see
 * {@link FileNameMatcher}. Respects VCS ignore rules via the cache.
 *
 * <p>UI: JTextField + JList + status label. Double-click or Enter opens every selected
 * file — the selection allows Ctrl/Shift multi-select, so several files open at once.
 * In picker mode (constructor with a {@link FileSelectionBridge}) left-clicking a row
 * immediately adds or removes that file while keeping earlier selections intact across
 * different search queries; clicking an already-selected row again deselects it.</p>
 */
public class GoToFileDialog extends JDialog {

    private static final Logger LOG = Logger.from(GoToFileDialog.class);
    private static final int MAX_RESULTS = 200;

    private static String lastSearchQuery = "";
    private static long lastCacheVersion = -1;

    private final JTextField searchField;
    private final JList<FileItem> resultList;
    private final DefaultListModel<FileItem> listModel;
    private final JLabel statusLabel;
    private final JLabel metricsLabel;
    private final JScrollPane scrollPane;
    private FileItem selectedItem;

    /**
     * Live selection bridge for picker mode: each selection immediately adds or removes a
     * project file reference so chosen files persist across different search patterns.
     */
    public interface FileSelectionBridge {

        /** Returns {@code true} if {@code file} is currently attached/selected. */
        boolean isSelected(FileObject file);

        /**
         * Adds {@code file} to the selection.
         *
         * @return {@code true} when {@code file} is selected (newly added or already present),
         *         {@code false} if rejected (for example, reference cap reached)
         */
        boolean select(FileObject file);

        /** Removes {@code file} from the selection. Returns {@code true} if it was present. */
        boolean deselect(FileObject file);

        /** Returns the total count of currently attached project references. */
        int selectedCount();
    }

    /** Non-null = attach/pick mode: live multi-select persisted across searches.
     *  Null = legacy jump-to-file mode. */
    private final FileSelectionBridge selectionBridge;

    /** Timer for debounced search — 150ms idle before filtering. */
    private final Timer debounceTimer;

    /** Runs the index scan off the EDT; publishes each surviving result here. */
    private final FileIndexScanner scanner;

    /** All cached files (snapshot taken at dialog open, refreshed when indexing completes). */
    private volatile List<FileCacheQuery.CachedFile> allFiles;
    private volatile boolean indexingComplete;

    public GoToFileDialog(Window owner) {
        this(owner, null);
    }

    /** Picker mode: selections are synced live through {@code selectionBridge} across searches. */
    public GoToFileDialog(Window owner, FileSelectionBridge selectionBridge) {
        super(owner, UIUtils.msg("LBL_GoToFile"), ModalityType.MODELESS);
        this.selectionBridge = selectionBridge;
        if (selectionBridge != null) {
            setTitle(UIUtils.msg("LBL_SelectProjectFiles"));
        }
        setTitle(getTitle() + " " + UIUtils.msg("LBL_EscCloseHint"));
        FileCacheQuery cache = PlatformBridge.serviceSafe(FileCacheQuery.class);
        this.allFiles = new ArrayList<>(cache.getAllFiles());
        this.indexingComplete = cache.isReady();

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(true);

        ColorTheme theme = ThemeManager.getCurrentTheme();

        // --- Search field ---
        searchField = new JTextField();
        searchField.setFont(ThemeManager.getMonospaceFont());
        searchField.putClientProperty("JTextField.placeholderText", UIUtils.msg("LBL_SearchHint"));
        searchField.addKeyListener(new ArrowKeyHandler());
        searchField.getDocument().addDocumentListener(new SearchUpdater());

        // --- Result list ---
        listModel = new DefaultListModel<>();
        resultList = selectionBridge != null
                ? new ToggleSelectList<>(listModel, this::togglePickerRow)
                : new JList<>(listModel);
        resultList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        resultList.setCellRenderer(new FileItemRenderer(selectionBridge != null));
        if (selectionBridge == null) {
            resultList.addMouseListener(new DoubleClickOpener());
        }
        resultList.addKeyListener(new EnterKeyOpener());

        JScrollPane scrollPane = new JScrollPane(resultList);
        scrollPane.setBorder(BorderFactory.createLineBorder(theme.sunkenBackground()));
        scrollPane.setPreferredSize(new Dimension(560, 380));
        this.scrollPane = scrollPane;

        // --- Status label ---
        statusLabel = new JLabel();
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.PLAIN, 11f));
        statusLabel.setForeground(theme.mutedForeground());
        statusLabel.setBorder(new EmptyBorder(4, 2, 0, 2));
        metricsLabel = new JLabel();
        metricsLabel.setFont(statusLabel.getFont());
        metricsLabel.setForeground(theme.mutedForeground());
        metricsLabel.setHorizontalAlignment(JLabel.RIGHT);
        metricsLabel.setBorder(new EmptyBorder(4, 2, 0, 2));
        updateStatusLabel(null);

        // --- Layout ---
        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(new EmptyBorder(10, 10, 10, 10));
        content.setBackground(theme.background());
        content.add(searchField, BorderLayout.NORTH);
        content.add(scrollPane, BorderLayout.CENTER);
        JPanel statusPanel = new JPanel(new BorderLayout(8, 0));
        statusPanel.setBackground(theme.background());
        statusPanel.add(statusLabel, BorderLayout.WEST);
        statusPanel.add(metricsLabel, BorderLayout.EAST);
        content.add(statusPanel, BorderLayout.SOUTH);

        setContentPane(content);

        // --- Debounce timer ---
        debounceTimer = new Timer(150, e -> performSearch());
        debounceTimer.setRepeats(false);

        scanner = FileIndexScanner.withDefaultExecutor(this::publishResults);

        long currentVersion = cache.getCacheVersion();
        if (currentVersion == lastCacheVersion) {
            searchField.setText(lastSearchQuery);
            if (!lastSearchQuery.isEmpty()) {
                performSearch();
            }
        } else {
            lastSearchQuery = "";
            lastCacheVersion = currentVersion;
        }

        // --- Listen for indexing completion to refresh results ---
        if (!indexingComplete) {
            PlatformBridge.serviceSafe(FileCacheQuery.class).onReady(() -> {
                if (!isDisplayable()) return;
                indexingComplete = true;
                allFiles = new ArrayList<>(cache.getAllFiles());
                SwingUtilities.invokeLater(() -> {
                    updateStatusLabel(searchField.getText());
                    debounceTimer.restart();
                });
            });
        }

        // --- Compute dialog width from the full file cache ---
        resizeToContentWidth();

        // --- Focus ---
        addWindowListener(new WindowAdapter() {
            @Override public void windowOpened(WindowEvent e) {
                searchField.requestFocusInWindow();
                // Select the restored prior query so typing replaces it;
                // arrow keys still let the user edit it in place.
                searchField.selectAll();
            }
        });

        // Escape to close
        searchField.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
        searchField.getActionMap().put("close", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { dispose(); }
        });

        pack();
        // Center horizontally, position 30% from the top of the screen
        Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
        int x = (screenSize.width - getWidth()) / 2;
        int y = (int) (screenSize.height * 0.30);
        setLocation(x, y);
    }

    /** Returns the first file the user selected, or {@code null} if cancelled. */
    public FileObject getSelectedFile() {
        return selectedItem != null ? selectedItem.fileObject() : null;
    }

    @Override
    public void removeNotify() {
        if (debounceTimer != null) {
            debounceTimer.stop();
        }
        super.removeNotify();
    }

    // --- Search logic ---

    /** Formats the bottom-right search metrics text. Package-private for headless tests. */
    static String formatSearchMetrics(int hits, long elapsedNanos) {
        String millis = String.format(Locale.ROOT, "%.1f", elapsedNanos / 1_000_000.0);
        if (hits == 1) {
            return UIUtils.msg("LBL_SearchMetricsOne", millis);
        }
        return UIUtils.msg("LBL_SearchMetrics", hits, millis);
    }

    private void updateStatusLabel(String query) {
        List<FileCacheQuery.CachedFile> files = allFiles;
        metricsLabel.setText("");
        if (!indexingComplete) {
            statusLabel.setText(UIUtils.msg("LBL_Indexing", files.size()));
        } else if (query == null || query.trim().isEmpty()) {
            statusLabel.setText(formatFilesCount(files.size()));
        }
    }

    private String formatFilesCount(int fileCount) {
        if (selectionBridge != null) {
            int attached = selectionBridge.selectedCount();
            if (attached > 0) {
                return UIUtils.msg("LBL_PickerFilesCount", fileCount, attached);
            }
        }
        return UIUtils.msg("LBL_FilesFound", fileCount);
    }

    private void performSearch() {
        String text = searchField.getText().trim();
        if (text.isEmpty()) {
            listModel.clear();
            updateStatusLabel(null);
            return;
        }
        // The scan itself runs off the EDT; a newer query supersedes this one.
        scanner.search(text, allFiles, MAX_RESULTS);
    }

    /**
     * Publishes one finished scan on the EDT. Only the newest scan reaches here
     * (the scanner drops superseded generations), so the list model is cleared
     * and refilled in one step instead of mid-scan.
     */
    private void publishResults(FileIndexScanner.ScanResult result) {
        listModel.clear();

        // A plain query shorter than the minimum matches too much to be a search, and a
        // glob short enough to get here was malformed. Say so: showing the index size here
        // read as a result count and made it look as if the list had been searched.
        if (!result.usable()) {
            statusLabel.setText(UIUtils.msg("LBL_SearchTooShort",
                    FileNameMatcher.MIN_PLAIN_LENGTH));
            metricsLabel.setText("");
            LOG.fine("Jump-to-file search skipped for ''{0}'': plain query shorter than {1} "
                    + "characters and not a usable glob", result.query(),
                    FileNameMatcher.MIN_PLAIN_LENGTH);
            return;
        }

        int count = 0;
        for (FileCacheQuery.CachedFile cf : result.hits()) {
            listModel.addElement(new FileItem(cf.fileObject(), cf.projectName(), cf.relativePath()));
            count++;
        }
        if (selectionBridge != null) {
            syncSelectionFromBridge(resultList, selectionBridge, FileItem::fileObject);
        }

        metricsLabel.setText(indexingComplete
                ? formatSearchMetrics(count, result.elapsedNanos()) : "");
        if (count == 0) {
            statusLabel.setText(UIUtils.msg("LBL_NoMatch"));
        } else if (!indexingComplete) {
            statusLabel.setText(UIUtils.msg("LBL_Indexing", result.indexedCount()));
        } else {
            statusLabel.setText(formatFilesCount(count));
        }
        LOG.fine("Jump-to-file search for ''{0}'': {1} result(s) from {2} indexed file(s) in {3} ms",
                result.query(), count, result.indexedCount(),
                String.format(Locale.ROOT, "%.2f", result.elapsedNanos() / 1_000_000.0));
    }

    /**
     * Resize the dialog width to fit the longest path in the cache, capped at 30% of screen width.
     * Minimum width is 420px. Called once at dialog open.
     */
    private void resizeToContentWidth() {
        Font nameFont = resultList.getFont().deriveFont(Font.BOLD);
        Font pathFont = resultList.getFont().deriveFont(Font.PLAIN, 11f);
        FontMetrics nameFm = resultList.getFontMetrics(nameFont);
        FontMetrics pathFm = resultList.getFontMetrics(pathFont);

        int maxTextWidth = maxTextWidth(allFiles, nameFm, pathFm);

        // Add padding: border(2) + emptyBorder(6*2) + scrollpane border(2) + content border(10*2) + scrollbar(~20)
        int preferred = maxTextWidth + 2 + 12 + 2 + 20 + 20 + 24;
        int minWidth = 420;
        int maxWidth = (int) (Toolkit.getDefaultToolkit().getScreenSize().width * 0.30);
        int newWidth = Math.max(minWidth, Math.min(preferred, maxWidth));

        Dimension current = scrollPane.getPreferredSize();
        scrollPane.setPreferredSize(new Dimension(newWidth, current.height));
        pack();
    }

    /**
     * Widest text the result list must fit. Picks the longest name and the longest
     * project/path by character count first and measures only those two, so opening the
     * dialog is an O(N) length scan instead of an O(N) text-layout pass on the EDT. The
     * caller clamps the result, so the character-count heuristic is exact enough.
     */
    static int maxTextWidth(List<FileCacheQuery.CachedFile> files, FontMetrics nameFm, FontMetrics pathFm) {
        String longestName = "";
        String longestPath = "";
        for (FileCacheQuery.CachedFile cf : files) {
            String name = cf.fileObject().getNameExt();
            if (name.length() > longestName.length()) {
                longestName = name;
            }
            int pathLen = cf.projectName().length() + 1 + cf.relativePath().length();
            if (pathLen > longestPath.length()) {
                longestPath = cf.projectName() + "/" + cf.relativePath();
            }
        }
        return Math.max(nameFm.stringWidth(longestName), pathFm.stringWidth(longestPath));
    }

    // --- Inner types ---

    /** Toggles one picker row (or Shift-range) and refreshes the status line. */
    private void togglePickerRow(int index, boolean shiftDown) {
        if (selectionBridge == null) {
            return;
        }
        boolean accepted = toggleRowWithBridge(
                resultList, selectionBridge, FileItem::fileObject, index, shiftDown);
        updatePickerStatus(accepted);
    }

    private void updatePickerStatus(boolean accepted) {
        int attached = selectionBridge != null ? selectionBridge.selectedCount() : 0;
        if (!accepted) {
            statusLabel.setText(UIUtils.msg("STATUS_MaxReferences", attached));
            return;
        }
        if (listModel.size() > 0) {
            statusLabel.setText(formatFilesCount(listModel.size()));
        } else if (attached > 0) {
            statusLabel.setText(UIUtils.msg("LBL_PickerAttached", attached));
        } else {
            updateStatusLabel(searchField.getText());
        }
    }

    /**
     * Picker Enter handling: if an unselected row is focused (keyboard navigation),
     * attaches it and keeps the dialog open for more picks; otherwise closes the dialog
     * while preserving all already-attached references.
     */
    private void handlePickerEnter(boolean fromSearchField) {
        if (selectionBridge == null) {
            return;
        }
        if (fromSearchField) {
            if (listModel.size() == 1 && !resultList.isSelectedIndex(0)) {
                togglePickerRow(0, false);
                return;
            }
            if (selectionBridge.selectedCount() > 0) {
                dispose();
            }
            return;
        }
        int lead = resultList.getLeadSelectionIndex();
        if (lead >= 0 && lead < listModel.size() && !resultList.isSelectedIndex(lead)) {
            togglePickerRow(lead, false);
            return;
        }
        dispose();
    }

    private record FileItem(FileObject fileObject, String projectName, String relativePath) {}

    private void openSelected() {
        if (selectionBridge != null) {
            handlePickerEnter(false);
            return;
        }
        // Ctrl/Shift-click builds a multi-selection, so Enter and double-click open
        // every selected file rather than only the lead row.
        List<FileItem> items = resultList.getSelectedValuesList();
        if (items.isEmpty()) return;
        selectedItem = items.get(0);
        dispose();
        for (FileItem item : items) {
            try {
                DataObject.find(item.fileObject()).getLookup()
                    .lookup(OpenCookie.class)
                    .open();
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Failed to open file: {0}", item.fileObject());
            }
        }
    }

    // --- Event handlers ---

    private class SearchUpdater implements DocumentListener {
        @Override public void insertUpdate(DocumentEvent e)  { scheduleSearch(); }

        @Override public void removeUpdate(DocumentEvent e)   { scheduleSearch(); }

        @Override public void changedUpdate(DocumentEvent e)  { scheduleSearch(); }

        private void scheduleSearch() {
            lastSearchQuery = searchField.getText();
            debounceTimer.restart();
        }
    }

    /**
     * Returns the list row whose cell bounds contain {@code point}, or {@code -1} when
     * the list is empty or {@code point} falls outside every row. Package-private for tests.
     */
    static int rowAtPoint(JList<?> list, Point point) {
        if (list == null || point == null || list.getModel().getSize() == 0) {
            return -1;
        }
        int index = list.locationToIndex(point);
        if (index < 0) {
            return -1;
        }
        Rectangle bounds = list.getCellBounds(index, index);
        return (bounds != null && bounds.contains(point)) ? index : -1;
    }

    /**
     * Restores list selection state from {@code bridge} after a search refreshes the
     * list model, so files picked during earlier searches remain highlighted whenever
     * they match again. Package-private for headless tests.
     */
    static <E> void syncSelectionFromBridge(
            JList<E> list, FileSelectionBridge bridge, Function<E, FileObject> fileExtractor) {
        if (list == null || bridge == null) {
            return;
        }
        ListModel<E> model = list.getModel();
        ListSelectionModel selection = list.getSelectionModel();
        selection.setValueIsAdjusting(true);
        try {
            selection.clearSelection();
            for (int i = 0; i < model.getSize(); i++) {
                FileObject fo = fileExtractor.apply(model.getElementAt(i));
                if (fo != null && bridge.isSelected(fo)) {
                    selection.addSelectionInterval(i, i);
                }
            }
        } finally {
            selection.setValueIsAdjusting(false);
        }
    }

    /**
     * Applies one toggle (or Shift-range add) against {@code bridge} and updates
     * {@code list}'s selection model to match.
     *
     * @return {@code true} if every requested add succeeded, {@code false} if an add
     *         was rejected by the bridge (such as hitting the reference cap)
     */
    static <E> boolean toggleRowWithBridge(
            JList<E> list,
            FileSelectionBridge bridge,
            Function<E, FileObject> fileExtractor,
            int index,
            boolean shiftDown) {
        if (list == null || bridge == null || index < 0 || index >= list.getModel().getSize()) {
            return true;
        }
        ListModel<E> items = list.getModel();
        ListSelectionModel selection = list.getSelectionModel();
        if (shiftDown) {
            int anchor = selection.getAnchorSelectionIndex();
            if (anchor < 0 || anchor >= items.getSize()) {
                anchor = index;
            }
            int from = Math.min(anchor, index);
            int to = Math.max(anchor, index);
            boolean allAccepted = true;
            for (int i = from; i <= to; i++) {
                if (!selection.isSelectedIndex(i)) {
                    FileObject fo = fileExtractor.apply(items.getElementAt(i));
                    if (fo != null && bridge.select(fo)) {
                        selection.addSelectionInterval(i, i);
                    } else {
                        allAccepted = false;
                        break;
                    }
                }
            }
            moveLeadPreservingSelection(list, index);
            return allAccepted;
        }
        FileObject fo = fileExtractor.apply(items.getElementAt(index));
        if (fo == null) {
            return false;
        }
        if (selection.isSelectedIndex(index)) {
            bridge.deselect(fo);
            selection.removeSelectionInterval(index, index);
            return true;
        }
        if (bridge.select(fo)) {
            selection.addSelectionInterval(index, index);
            return true;
        }
        return false;
    }

    /** Moves the keyboard focus lead row without modifying which rows are selected. */
    static void moveLeadPreservingSelection(JList<?> list, int index) {
        if (list == null || index < 0 || index >= list.getModel().getSize()) {
            return;
        }
        ListSelectionModel selection = list.getSelectionModel();
        if (selection instanceof DefaultListSelectionModel defaultModel) {
            defaultModel.moveLeadSelectionIndex(index);
        }
        list.ensureIndexIsVisible(index);
        list.repaint();
    }

    @FunctionalInterface
    interface RowToggleHandler {
        void toggle(int index, boolean shiftDown);
    }

    /**
     * JList whose left-clicks toggle row selection without clearing previously selected
     * rows (multi-select by default; clicking a selected row again deselects it).
     */
    static final class ToggleSelectList<E> extends JList<E> {

        private static final long serialVersionUID = 1L;
        private final transient RowToggleHandler toggleHandler;

        ToggleSelectList(ListModel<E> model, RowToggleHandler toggleHandler) {
            super(model);
            this.toggleHandler = toggleHandler;
        }

        @Override
        protected void processMouseEvent(MouseEvent e) {
            if (SwingUtilities.isLeftMouseButton(e)) {
                if (e.getID() == MouseEvent.MOUSE_PRESSED) {
                    if (!isEnabled()) {
                        return;
                    }
                    requestFocusInWindow();
                    int index = rowAtPoint(this, e.getPoint());
                    if (index >= 0) {
                        toggleHandler.toggle(index, e.isShiftDown());
                    }
                    return;
                }
                if (e.getID() == MouseEvent.MOUSE_RELEASED || e.getID() == MouseEvent.MOUSE_CLICKED) {
                    // Swallow left release/click so BasicListUI does not clear or
                    // overwrite the toggled multi-selection.
                    return;
                }
            }
            super.processMouseEvent(e);
        }

        @Override
        protected void processMouseMotionEvent(MouseEvent e) {
            if (e.getID() == MouseEvent.MOUSE_DRAGGED && SwingUtilities.isLeftMouseButton(e)) {
                // Ignore left-drag overrides so slight pointer movement during a
                // click does not wipe the toggled multi-selection.
                return;
            }
            super.processMouseMotionEvent(e);
        }
    }

    private class DoubleClickOpener extends MouseAdapter {
        @Override public void mouseClicked(MouseEvent e) {
            if (e.getClickCount() == 2) {
                openSelected();
            }
        }
    }

    private class EnterKeyOpener extends KeyAdapter {
        @Override public void keyPressed(KeyEvent e) {
            int code = e.getKeyCode();
            if (code == KeyEvent.VK_ENTER
                    && !e.isAltDown() && !e.isControlDown() && !e.isShiftDown()) {
                openSelected();
                e.consume();
            } else if (selectionBridge != null && code == KeyEvent.VK_SPACE) {
                int lead = resultList.getLeadSelectionIndex();
                if (lead >= 0 && lead < listModel.size()) {
                    togglePickerRow(lead, false);
                }
                e.consume();
            } else if (selectionBridge != null && code == KeyEvent.VK_DOWN) {
                int size = listModel.getSize();
                if (size > 0) {
                    int lead = resultList.getLeadSelectionIndex();
                    int next = (lead < 0 || lead >= size - 1) ? 0 : lead + 1;
                    moveLeadPreservingSelection(resultList, next);
                }
                e.consume();
            } else if (selectionBridge != null && code == KeyEvent.VK_UP) {
                int lead = resultList.getLeadSelectionIndex();
                if (lead <= 0) {
                    searchField.requestFocusInWindow();
                } else {
                    moveLeadPreservingSelection(resultList, lead - 1);
                }
                e.consume();
            } else if (code == KeyEvent.VK_UP && resultList.getLeadSelectionIndex() == 0) {
                searchField.requestFocusInWindow();
                e.consume();
            }
        }
    }

    private class ArrowKeyHandler extends KeyAdapter {
        @Override public void keyPressed(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.VK_DOWN) {
                int size = listModel.getSize();
                if (size > 0) {
                    if (selectionBridge != null) {
                        int lead = resultList.getLeadSelectionIndex();
                        int next = (lead < 0 || lead >= size - 1) ? 0 : lead + 1;
                        moveLeadPreservingSelection(resultList, next);
                    } else {
                        int idx = resultList.getSelectedIndex();
                        int next = (idx < 0 || idx >= size - 1) ? 0 : idx + 1;
                        resultList.setSelectedIndex(next);
                        resultList.ensureIndexIsVisible(next);
                    }
                    resultList.requestFocusInWindow();
                }
                e.consume();
            } else if (e.getKeyCode() == KeyEvent.VK_UP) {
                if (selectionBridge != null) {
                    int lead = resultList.getLeadSelectionIndex();
                    if (lead <= 0) {
                        searchField.requestFocusInWindow();
                    } else {
                        moveLeadPreservingSelection(resultList, lead - 1);
                    }
                } else {
                    int idx = resultList.getSelectedIndex();
                    if (idx <= 0) {
                        searchField.requestFocusInWindow();
                    } else {
                        resultList.setSelectedIndex(idx - 1);
                        resultList.ensureIndexIsVisible(idx - 1);
                    }
                }
                e.consume();
            } else if (e.getKeyCode() == KeyEvent.VK_ENTER
                    && !e.isAltDown() && !e.isControlDown() && !e.isShiftDown()) {
                if (selectionBridge != null) {
                    handlePickerEnter(true);
                } else {
                    openSelected();
                }
                e.consume();
            }
        }
    }

    // --- Cell renderer: fileName bold, gray path below ---

    private static class FileItemRenderer extends JPanel implements ListCellRenderer<Object> {
        private static final Color PATH_GRAY = new Color(128, 128, 128);
        private final boolean showFocusOutline;
        private final JLabel nameLabel;
        private final JLabel pathLabel;

        FileItemRenderer(boolean showFocusOutline) {
            super(new BorderLayout(0, 1));
            this.showFocusOutline = showFocusOutline;
            setBorder(new EmptyBorder(3, 6, 3, 6));

            nameLabel = new JLabel();
            nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD));
            nameLabel.setOpaque(false);

            pathLabel = new JLabel();
            pathLabel.setFont(pathLabel.getFont().deriveFont(Font.PLAIN, 11f));
            pathLabel.setOpaque(false);

            add(nameLabel, BorderLayout.NORTH);
            add(pathLabel, BorderLayout.SOUTH);
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean isSelected, boolean cellHasFocus) {
            if (!(value instanceof FileItem item)) {
                return new DefaultListCellRenderer().getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            }

            ColorTheme theme = ThemeManager.getCurrentTheme();
            Color bg = isSelected ? theme.selection() : theme.background();
            setBackground(bg);
            if (showFocusOutline && cellHasFocus && !isSelected) {
                setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.selection(), 1),
                        new EmptyBorder(2, 5, 2, 5)));
            } else {
                setBorder(new EmptyBorder(3, 6, 3, 6));
            }

            // File name
            nameLabel.setText(item.fileObject().getNameExt());
            nameLabel.setForeground(isSelected ? Color.WHITE : theme.foreground());

            // Project + relative path
            pathLabel.setText(item.projectName() + "/" + item.relativePath());
            pathLabel.setForeground(isSelected ? new Color(200, 200, 200) : PATH_GRAY);

            return this;
        }
    }
}