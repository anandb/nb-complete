package github.anandb.netbeans.ui.components.gotofile;


import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.util.LinkedHashSet;
import java.util.Set;

import javax.swing.DefaultListModel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.openide.filesystems.FileObject;

/** Headless checks for the jump-to-file metrics text and picker toggle-selection list. */
class GoToFileDialogTest {

    private static final class InMemoryBridge implements GoToFileDialog.FileSelectionBridge {
        final Set<FileObject> picked = new LinkedHashSet<>();
        final int cap;

        InMemoryBridge(int cap) {
            this.cap = cap;
        }

        @Override
        public boolean isSelected(FileObject file) {
            return picked.contains(file);
        }

        @Override
        public boolean select(FileObject file) {
            if (picked.contains(file)) {
                return true;
            }
            if (picked.size() >= cap) {
                return false;
            }
            return picked.add(file);
        }

        @Override
        public boolean deselect(FileObject file) {
            return picked.remove(file);
        }

        @Override
        public int selectedCount() {
            return picked.size();
        }
    }

    @Test
    void formatSearchMetricsShowsDisplayedHitsAndElapsedMillis() {
        assertEquals("12 hits in 3.4 ms",
                GoToFileDialog.formatSearchMetrics(12, 3_400_000L));
    }

    @Test
    void formatSearchMetricsUsesSingularForOneHit() {
        assertEquals("1 hit in 0.8 ms",
                GoToFileDialog.formatSearchMetrics(1, 800_000L));
    }

    @Test
    void formatSearchMetricsShowsZeroHitsWithSubMillisecondTime() {
        assertEquals("0 hits in 0.2 ms",
                GoToFileDialog.formatSearchMetrics(0, 200_000L));
    }

    @Test
    void toggleSelectListPersistsSelectionsAcrossDifferentSearchesAndDeselectsOnSecondClick() throws Exception {
        FileObject pom = mockFile("pom.xml");
        FileObject chat = mockFile("ChatThreadPanel.java");
        FileObject panel = mockFile("ChatPanel.java");
        InMemoryBridge bridge = new InMemoryBridge(20);

        SwingUtilities.invokeAndWait(() -> {
            DefaultListModel<FileObject> model = new DefaultListModel<>();
            GoToFileDialog.ToggleSelectList<FileObject>[] holder = new GoToFileDialog.ToggleSelectList[1];
            GoToFileDialog.ToggleSelectList<FileObject> list = new GoToFileDialog.ToggleSelectList<>(
                    model, (idx, shift) -> GoToFileDialog.toggleRowWithBridge(
                            holder[0], bridge, fo -> fo, idx, shift));
            holder[0] = list;
            sizeList(list);

            // Search 1: "pom" -> click pom.xml
            replaceModel(model, pom);
            GoToFileDialog.syncSelectionFromBridge(list, bridge, fo -> fo);
            clickRow(list, 0, 1, 0);
            assertArrayEquals(new int[] {0}, list.getSelectedIndices());
            assertEquals(Set.of(pom), bridge.picked);

            // Search 2: "chat" -> pom stays attached while clicking ChatThreadPanel and ChatPanel
            replaceModel(model, chat, panel);
            GoToFileDialog.syncSelectionFromBridge(list, bridge, fo -> fo);
            assertArrayEquals(new int[0], list.getSelectedIndices());

            clickRow(list, 0, 1, 0);
            clickRow(list, 1, 1, 0);
            assertArrayEquals(new int[] {0, 1}, list.getSelectedIndices());
            assertEquals(Set.of(pom, chat, panel), bridge.picked);

            // Clicking an already-selected row again (even rapidly as clickCount=2) deselects it
            clickRow(list, 1, 2, 0);
            assertArrayEquals(new int[] {0}, list.getSelectedIndices());
            assertEquals(Set.of(pom, chat), bridge.picked);

            // Search 3: matches both earlier picks -> both restore as highlighted
            replaceModel(model, pom, chat, panel);
            GoToFileDialog.syncSelectionFromBridge(list, bridge, fo -> fo);
            assertArrayEquals(new int[] {0, 1}, list.getSelectedIndices());

            // Clicking pom again removes it from the bridge too
            clickRow(list, 0, 1, 0);
            assertArrayEquals(new int[] {1}, list.getSelectedIndices());
            assertEquals(Set.of(chat), bridge.picked);
        });
    }

    @Test
    void toggleSelectListRespectsCapShiftRangeDragAndLeadMovement() throws Exception {
        FileObject a = mockFile("A.java");
        FileObject b = mockFile("B.java");
        FileObject c = mockFile("C.java");
        FileObject d = mockFile("D.java");
        InMemoryBridge bridge = new InMemoryBridge(2);

        SwingUtilities.invokeAndWait(() -> {
            DefaultListModel<FileObject> model = new DefaultListModel<>();
            replaceModel(model, a, b, c, d);
            boolean[] lastAccepted = {true};
            GoToFileDialog.ToggleSelectList<FileObject>[] holder = new GoToFileDialog.ToggleSelectList[1];
            GoToFileDialog.ToggleSelectList<FileObject> list = new GoToFileDialog.ToggleSelectList<>(
                    model, (idx, shift) -> lastAccepted[0] = GoToFileDialog.toggleRowWithBridge(
                            holder[0], bridge, fo -> fo, idx, shift));
            holder[0] = list;
            sizeList(list);

            // Shift-range stops at bridge cap (2) without highlighting rejected rows
            clickRow(list, 0, 1, 0);
            assertTrue(lastAccepted[0]);
            clickRow(list, 3, 1, InputEvent.SHIFT_DOWN_MASK);
            assertFalse(lastAccepted[0]);
            assertArrayEquals(new int[] {0, 1}, list.getSelectedIndices());
            assertEquals(Set.of(a, b), bridge.picked);

            // Moving keyboard lead does not clear existing selections
            GoToFileDialog.moveLeadPreservingSelection(list, 3);
            assertEquals(3, list.getLeadSelectionIndex());
            assertArrayEquals(new int[] {0, 1}, list.getSelectedIndices());

            // Dragging and clicking empty space below the last row leave selections untouched
            Rectangle row1 = list.getCellBounds(1, 1);
            list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_DRAGGED, System.currentTimeMillis(),
                    InputEvent.BUTTON1_DOWN_MASK, row1.x + 4, row1.y + 4, 1, false, MouseEvent.BUTTON1));
            Rectangle last = list.getCellBounds(3, 3);
            list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                    InputEvent.BUTTON1_DOWN_MASK, 10, last.y + last.height + 20, 1, false, MouseEvent.BUTTON1));
            assertArrayEquals(new int[] {0, 1}, list.getSelectedIndices());
        });
    }

    private static FileObject mockFile(String nameExt) {
        FileObject fo = mock(FileObject.class);
        when(fo.getNameExt()).thenReturn(nameExt);
        return fo;
    }

    private static void replaceModel(DefaultListModel<FileObject> model, FileObject... items) {
        model.clear();
        for (FileObject item : items) {
            model.addElement(item);
        }
    }

    private static void sizeList(GoToFileDialog.ToggleSelectList<?> list) {
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setFixedCellHeight(20);
        list.setFixedCellWidth(200);
        list.setSize(200, 160);
    }

    private static void clickRow(
            GoToFileDialog.ToggleSelectList<?> list, int row, int clickCount, int extraModifiers) {
        Rectangle bounds = list.getCellBounds(row, row);
        int x = bounds.x + 5;
        int y = bounds.y + bounds.height / 2;
        long now = System.currentTimeMillis();
        list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_PRESSED, now,
                InputEvent.BUTTON1_DOWN_MASK | extraModifiers, x, y, clickCount, false, MouseEvent.BUTTON1));
        list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_RELEASED, now + 1,
                extraModifiers, x, y, clickCount, false, MouseEvent.BUTTON1));
        list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_CLICKED, now + 2,
                extraModifiers, x, y, clickCount, false, MouseEvent.BUTTON1));
    }
}
