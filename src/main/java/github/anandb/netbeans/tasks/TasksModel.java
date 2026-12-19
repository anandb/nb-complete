package github.anandb.netbeans.tasks;

import java.util.Set;
import org.openide.util.NbBundle;

/**
 * Implementation-specific container types used by the generic bugtracking SPI
 * ({@code RepositoryProvider<R,Q,I>}): the repository ({@code R}) and the query
 * ({@code Q}). The issue type ({@code I}) is {@code TaskRecord}.
 *
 * <p>{@link TaskRepository} carries the metadata that backs a Beanbot Tasks
 * repository: display name and the external tasks-file path (both user-editable in
 * the repository dialog). Its id is {@code null} until the repository is first
 * saved, at which point {@code TaskRepositoryController.applyChanges()}
 * assigns one.</p>
 */
public final class TasksModel {

    /** Globally-unique connector id (keys the framework's persisted repositories). */
    public static final String CONNECTOR_ID = "beanbot.tasks";

    /** The fixed queries every repository exposes. These are display names only: the
     *  query kind, not the name, identifies a query. */
    public static String defaultQueryName() {
        return NbBundle.getMessage(TasksModel.class, "LBL_QueryAll");
    }

    public static String openQueryName() {
        return NbBundle.getMessage(TasksModel.class, "LBL_QueryOpen");
    }

    public static String closedQueryName() {
        return NbBundle.getMessage(TasksModel.class, "LBL_QueryClosed");
    }

    /** RepositoryInfo value key holding the external tasks-file (todo.txt) path. */
    public static final String VALUE_TASKS_PATH = "tasksPath";

    private TasksModel() {
    }

    /** The implementation-specific repository ({@code R}). */
    public static final class TaskRepository {

        private volatile String repositoryId;
        private volatile String displayName;
        private volatile String tasksPath;

        public String getRepositoryId() {
            return repositoryId;
        }

        public void setRepositoryId(String repositoryId) {
            this.repositoryId = repositoryId;
        }

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public String getTasksPath() {
            return tasksPath;
        }

        public void setTasksPath(String tasksPath) {
            this.tasksPath = tasksPath;
        }

        @Override
        public String toString() {
            return "TaskRepository{" + repositoryId + ", " + displayName + "}";
        }
    }

    /** The implementation-specific query ({@code Q}); currently a fixed view. */
    public static final class TaskQuery {

        /** The status scope this query shows; {@link #ALL} shows every task. */
        public enum Kind {
            ALL,
            OPEN,
            CLOSED
        }

        private final String name;
        private final TaskRepository repository;
        private final Kind kind;

        // Transient, session-only search criteria (not persisted): when non-empty
        // the Find Issues dialog filters the repository's tasks to those carrying
        // at least one of the selected tags.
        private volatile Set<String> tagFilter = Set.of();

        public TaskQuery(String name, TaskRepository repository) {
            this(name, repository, Kind.ALL);
        }

        public TaskQuery(String name, TaskRepository repository, Kind kind) {
            this.name = name;
            this.repository = repository;
            this.kind = kind == null ? Kind.ALL : kind;
        }

        public String getName() {
            return name;
        }

        public TaskRepository getRepository() {
            return repository;
        }

        public Kind getKind() {
            return kind;
        }

        public Set<String> getTagFilter() {
            return tagFilter;
        }

        public void setTagFilter(Set<String> tagFilter) {
            this.tagFilter = tagFilter == null ? Set.of() : tagFilter;
        }
    }
}