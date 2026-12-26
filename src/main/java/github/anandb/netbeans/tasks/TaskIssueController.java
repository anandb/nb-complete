package github.anandb.netbeans.tasks;

import static org.openide.util.NbBundle.getMessage;

import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.swing.JComponent;

import org.netbeans.api.project.Project;
import org.netbeans.modules.bugtracking.spi.IssueController;
import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.HelpCtx;
import org.openide.util.Lookup;

import github.anandb.netbeans.contract.TaskRepositoryControl;
import github.anandb.netbeans.model.TaskRecord;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Edit panel for a single task, used both for editing existing tasks and for
 * the "New Task" (create) flow. Saves optimistically through the store (which
 * persists off the EDT) and reports the change so the Dashboard refreshes.
 *
 * <p>Due dates are intentionally <em>not</em> edited here: they are managed via
 * the Dashboard's native Schedule submenu, which registers the task into the
 * framework's scheduling manager and populates the Schedule categories. This
 * form preserves any existing due date rather than exposing one.</p>
 */
public final class TaskIssueController implements IssueController {

    private final TaskRepositoryControl store;
    private final TaskIssueProvider provider;
    private final TaskIssue issue;
    private final PropertyChangeSupport pcs = new PropertyChangeSupport(this);
    private final TaskIssueForm form = new TaskIssueForm(
            this::markChanged, TaskIssueController::collectOpenProjectNames);

    private JComponent component;
    private boolean changed;

    public TaskIssueController(TaskRepositoryControl store, TaskIssueProvider provider, TaskIssue issue) {
        this.store = store;
        this.provider = provider;
        this.issue = issue;
    }

    @Override
    public JComponent getComponent() {
        if (component == null) {
            component = form.component();
            form.populate(issue.getRecord());
        }
        return component;
    }

    @Override
    public HelpCtx getHelpCtx() {
        return HelpCtx.DEFAULT_HELP;
    }

    @Override
    public void opened() {
        if (component != null && !changed) {
            form.populate(issue.getRecord());
        }
    }

    @Override
    public void closed() {
    }

    /** A record carrying the form's current field values with the given timestamps. */
    private TaskRecord buildRecord(String id, String statusVal, String createdAt, String completedAt, String now) {
        return new TaskRecord(
            id, statusVal, form.priority(), form.summary(),
            List.copyOf(form.tags()), List.copyOf(form.projects()), dueDate(),
            form.estimate(), form.consumed(), createdAt, completedAt, now);
    }

    @Override
    public boolean saveChanges() {
        TaskRecord cur = issue.getRecord();
        if (cur == null) {
            return false;
        }
        if (form.summary().isEmpty()) {
            // Summary is the only mandatory field; refuse to save a titleless task.
            DialogDisplayer.getDefault().notifyLater(new NotifyDescriptor.Message(
                getMessage(TaskIssueController.class, "MSG_SummaryRequired"),
                NotifyDescriptor.WARNING_MESSAGE));
            return false;
        }
        String now = Instant.now().truncatedTo(ChronoUnit.MINUTES).toString();
        String statusVal = form.status();
        if (provider != null && provider.isNew(issue)) {
            String completedAt = TaskRecord.nextCompletedAt(false, "", statusVal, now);
            TaskRecord saved = buildRecord(cur.id(), statusVal, now, completedAt, now);
            if (store != null) {
                saved = store.addRecord(issue.getRepositoryId(), saved);
            }
            issue.setRecord(saved);
        } else {
            String completedAt = TaskRecord.nextCompletedAt(
                    cur.isFinished(), cur.completedAt(), statusVal, now);
            TaskRecord updated = buildRecord(cur.id(), statusVal, cur.createdAt(), completedAt, now);
            issue.setRecord(updated);
            if (store != null) {
                store.update(issue.getRepositoryId(), updated);
            }
        }
        changed = false;
        pcs.firePropertyChange(PROP_CHANGED, true, false);
        if (provider != null) {
            provider.notifyDataChanged(issue.getRecord().id(), false);
        }
        return true;
    }

    @Override
    public boolean discardUnsavedChanges() {
        form.populate(issue.getRecord());
        changed = false;
        pcs.firePropertyChange(PROP_CHANGED, true, false);
        return true;
    }

    @Override
    public boolean isChanged() {
        return changed;
    }

    @Override
    public void addPropertyChangeListener(PropertyChangeListener l) {
        pcs.addPropertyChangeListener(l);
    }

    @Override
    public void removePropertyChangeListener(PropertyChangeListener l) {
        pcs.removePropertyChangeListener(l);
    }

    private String dueDate() {
        // Due dates are managed via the Dashboard's native Schedule submenu
        // (which registers the task into the framework's scheduling manager).
        // This editor intentionally does not edit them, so preserve the record's
        // current value rather than clearing it on save.
        TaskRecord r = issue.getRecord();
        return r == null ? "" : (r.dueDate() == null ? "" : r.dueDate());
    }

    private void markChanged() {
        if (!changed) {
            changed = true;
            pcs.firePropertyChange(PROP_CHANGED, false, true);
        }
    }

    /** Collects open project names from the cached project list, spaces→hyphens. */
    private static Set<String> collectOpenProjectNames() {
        Set<String> names = new LinkedHashSet<>();
        PlatformBridge bridge = Lookup.getDefault().lookup(PlatformBridge.class);
        if (bridge == null) {
            return names;
        }
        Project[] projects = bridge.projectContext().getAllOpenProjects();
        if (projects == null) {
            return names;
        }
        for (Project p : projects) {
            String name = TasksProject.displayName(p);
            if (name != null && !name.isEmpty()) {
                names.add(name.replace(" ", "-"));
            }
        }
        return names;
    }
}
