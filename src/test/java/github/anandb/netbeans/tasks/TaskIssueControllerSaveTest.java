package github.anandb.netbeans.tasks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.Component;
import java.beans.PropertyChangeEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JComboBox;
import javax.swing.JComponent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.netbeans.modules.bugtracking.spi.IssueController;

import github.anandb.netbeans.contract.TaskRepositoryControl;
import github.anandb.netbeans.model.TaskRecord;
import github.anandb.netbeans.model.TaskStatus;
import github.anandb.netbeans.ui.EdtTestMethodExtension;

/**
 * Verifies the {@link TaskIssueController} dirty-state and save lifecycle in the
 * exact call order NetBeans' {@code IssueTopComponent.setIssue} uses:
 * {@code getComponent()} first, then {@code addPropertyChangeListener(...)}.
 */
@ExtendWith(EdtTestMethodExtension.class)
class TaskIssueControllerSaveTest {

    private static TaskRecord record(String id, String status, String summary) {
        String completedAt = TaskRecord.isFinishedStatus(status) ? "2026-08-01T00:00:00Z" : "";
        return new TaskRecord(id, status, "N", summary, List.of("bug"),
                List.of("beanbot"), "", 0, 0, "2026-08-01", completedAt, "2026-08-01T00:00:00Z");
    }

    @Test
    void changingStatusFromOpenToClosedFiresPropChangedAndSaves() {
        TaskRecord initial = record("t-100", "open", "Close me");
        TaskRepositoryControl store = mock(TaskRepositoryControl.class);
        when(store.get("r1", "t-100")).thenReturn(initial);

        TaskIssue issue = new TaskIssue("r1", initial);
        AtomicBoolean issueUpdatedBeforeStoreEvent = new AtomicBoolean(false);
        doAnswer(inv -> {
            issueUpdatedBeforeStoreEvent.set(issue.getRecord().isFinished());
            return true;
        }).when(store).update(eq("r1"), any(TaskRecord.class));

        TaskIssueController ctrl = new TaskIssueController(store, null, issue);

        // IssueTopComponent.setIssue calls getComponent() BEFORE registerListeners().
        JComponent comp = ctrl.getComponent();
        assertFalse(ctrl.isChanged(), "initial populate must not mark controller changed");

        List<PropertyChangeEvent> events = new ArrayList<>();
        ctrl.addPropertyChangeListener(events::add);

        JComboBox<TaskStatus> statusBox = findStatusBox(comp);
        assertNotNull(statusBox);
        assertSame(TaskStatus.OPEN, statusBox.getSelectedItem());

        statusBox.setSelectedItem(TaskStatus.CLOSED);

        assertTrue(ctrl.isChanged(), "changing status must mark controller changed");
        assertEquals(1, events.size(), "PROP_CHANGED must fire so IssueTopComponent adds IssueSavable");
        assertEquals(IssueController.PROP_CHANGED, events.get(0).getPropertyName());
        assertEquals(Boolean.TRUE, events.get(0).getNewValue());

        assertTrue(ctrl.saveChanges());
        assertFalse(ctrl.isChanged());
        assertTrue(issue.getRecord().isFinished(), "saved issue record must be finished");
        assertTrue(issueUpdatedBeforeStoreEvent.get(),
                "issue record should be updated before store listeners fire");
        assertEquals(2, events.size());
        assertEquals(Boolean.FALSE, events.get(1).getNewValue());
        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(store).update(eq("r1"), captor.capture());
        TaskRecord saved = captor.getValue();
        assertEquals("t-100", saved.id());
        assertEquals("Close me", saved.summary(), "the persisted record must carry the edited summary");
        assertTrue(saved.isFinished(), "the persisted record must carry the closed status, not the stale open one");
        assertFalse(saved.completedAt().isBlank(), "closing must stamp a completion time");
    }

    @Test
    void discardUnsavedChangesRestoresFieldsWithoutLeavingDirtyState() {
        TaskRecord initial = record("t-101", "open", "Keep open");
        TaskIssue issue = new TaskIssue("r1", initial);
        TaskIssueController ctrl = new TaskIssueController(null, null, issue);

        JComponent comp = ctrl.getComponent();
        JComboBox<TaskStatus> statusBox = findStatusBox(comp);
        assertNotNull(statusBox);

        statusBox.setSelectedItem(TaskStatus.CLOSED);
        assertTrue(ctrl.isChanged());

        assertTrue(ctrl.discardUnsavedChanges());
        assertFalse(ctrl.isChanged());
        assertSame(TaskStatus.OPEN, statusBox.getSelectedItem());
    }

    @Test
    void openedRefreshesCleanFormWithoutMarkingChanged() {
        TaskRecord initial = record("t-102", "open", "Original");
        TaskIssue issue = new TaskIssue("r1", initial);
        TaskIssueController ctrl = new TaskIssueController(null, null, issue);

        JComponent comp = ctrl.getComponent();
        JComboBox<TaskStatus> statusBox = findStatusBox(comp);
        assertNotNull(statusBox);
        assertSame(TaskStatus.OPEN, statusBox.getSelectedItem());

        issue.setRecord(record("t-102", "closed", "Closed externally"));
        ctrl.opened();

        assertSame(TaskStatus.CLOSED, statusBox.getSelectedItem());
        assertFalse(ctrl.isChanged());
    }

    @SuppressWarnings("unchecked")
    private static JComboBox<TaskStatus> findStatusBox(JComponent root) {
        if (root instanceof JComboBox<?> cb && cb.getModel().getSize() > 0
                && cb.getModel().getElementAt(0) instanceof TaskStatus) {
            return (JComboBox<TaskStatus>) cb;
        }
        for (Component child : root.getComponents()) {
            if (child instanceof JComponent jc) {
                JComboBox<TaskStatus> found = findStatusBox(jc);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
