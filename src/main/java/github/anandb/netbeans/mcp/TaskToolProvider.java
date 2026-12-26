package github.anandb.netbeans.mcp;

import github.anandb.netbeans.mcp.input.AddTaskInput;
import github.anandb.netbeans.mcp.input.CloseTaskInput;
import github.anandb.netbeans.mcp.input.SearchTaskInput;
import github.anandb.netbeans.mcp.input.UpdateTaskInput;

import github.anandb.netbeans.json.Json;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import org.openide.util.Lookup;
import org.netbeans.api.project.Project;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.model.TaskInput;
import github.anandb.netbeans.contract.TaskRepositoryControl;
import github.anandb.netbeans.model.TaskRecord;
import github.anandb.netbeans.model.TaskStatus;
import github.anandb.netbeans.pattern.PriorityPattern;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.FileAccessGuard;
import github.anandb.netbeans.support.ProjectPaths;
import github.anandb.netbeans.stereotype.McpToolProvider;

/**
 * Registers the {@code add_task} MCP tool so the chat plugin (or any ACP
 * client) can create tasks directly in a Beanbot Tasks repository.
 */
@McpToolProvider
public class TaskToolProvider {

    private static final Logger LOG = Logger.from(TaskToolProvider.class);

    public void registerTools(McpTools mcpTools) {
        registerAddTask(mcpTools);
        registerCloseTask(mcpTools);
        registerUpdateTask(mcpTools);
        registerSearchTask(mcpTools);
    }

    private void registerAddTask(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("repoId", "Id of the repository to add the task to. "
                        + "Optional if only one repository exists.")
                .str("summary", "Short task summary/title.")
                .str("status", "Free-text status, e.g. 'open', 'closed'. 'closed' marks completion.")
                .str("priority", "Single uppercase letter A-Z (priority ranking).")
                .str("projects", "Comma-separated project names (stored as +project in todo.txt).")
                .str("tags", "Comma-separated tags (stored as @tag in todo.txt).")
                .str("dueDate", "ISO-8601 due date, optional.")
                .integer("estimate", "Estimated effort in arbitrary user-inferred units.")
                .integer("consumed", "Consumed effort in arbitrary user-inferred units.")
                .require("summary")
                .build();

        mcpTools.registerTool(
            "add_task",
            ToolDescriptions.get("add_task"),
            schema,
            new ToolExecutor<AddTaskInput, Map<String, Object>>(AddTaskInput.class) {
                @Override
                public Map<String, Object> execute(AddTaskInput args) throws Exception {
                    TaskRepositoryControl control = Lookup.getDefault().lookup(TaskRepositoryControl.class);
                    if (control == null) {
                        return ToolResults.unavailable("TaskRepositoryControl");
                    }
                    if (args.summary() == null || args.summary().isBlank()) {
                        return ToolResults.required("summary");
                    }
                    boolean createdRepository = false;
                    List<String> repositoryIds = control.repositoryIds();
                    if (repositoryIds.isEmpty()) {
                        String projectRoot = currentProjectRoot();
                        if (projectRoot == null) {
                            return ToolResults.error("No Beanbot Tasks repository is configured, and the current "
                                    + "session project could not be determined.");
                        }
                        try {
                            TaskRepositoryControl.DefaultRepository ensured =
                                    control.ensureDefaultRepository(projectRoot);
                            String createdId = ensured.repositoryId();
                            createdRepository = ensured.created();
                            repositoryIds = control.repositoryIds();
                            if (!repositoryIds.contains(createdId)) {
                                return ToolResults.error(
                                        "The default Beanbot Tasks repository could not be registered.");
                            }
                        } catch (IOException | RuntimeException ex) {
                            LOG.warn("Failed to create default task repository: {0}", ex.getMessage());
                            return ToolResults.error("Could not create the default Beanbot Tasks repository: "
                                    + ex.getMessage());
                        }
                    }
                    if ((args.repoId() == null || args.repoId().isBlank()) && repositoryIds.size() > 1) {
                        List<String> choices = new ArrayList<>();
                        for (String id : repositoryIds) {
                            choices.add(id + " (" + control.displayNameOf(id) + ")");
                        }
                        return ToolResults.error("Which Beanbot Tasks repository should I use? Choose one: "
                                + String.join(", ", choices));
                    }
                    String repoId = resolveRepository(control, args.repoId());
                    if (repoId == null) {
                        return resolveError(control, args.repoId());
                    }
                    // Validate the repository is accessible
                    String tasksPath = control.tasksPathOf(repoId);
                    if (tasksPath == null || tasksPath.isBlank()) {
                        return ToolResults.error("Repository '" + repoId + "' has no file path configured.");
                    }
                    File tasksFile = new File(tasksPath);
                    if (!tasksFile.exists()) {
                        return ToolResults.error("Repository file not found: " + tasksPath + ". Repository may not be open or configured correctly.");
                    }
                    if (!tasksFile.canRead()) {
                        return ToolResults.error("Repository file is not readable: " + tasksPath + ". Check file permissions.");
                    }
                    String priority = emptyIfNull(args.priority());
                    if (!priority.isEmpty() && !PriorityPattern.matches(priority)) {
                        return ToolResults.error("Invalid priority '" + args.priority() + "'. Priority must be a single uppercase letter A-Z.");
                    }
                    String status = emptyIfNull(args.status());
                    if (!status.isEmpty() && !isValidStatus(status)) {
                        return ToolResults.error("Invalid status '" + args.status() + "'. Status must be 'open' or 'closed'.");
                    }
                    TaskInput input = new TaskInput(
                        status, priority,
                        args.summary().trim(), emptyIfNull(args.tags()),
                        emptyIfNull(args.projects()), emptyIfNull(args.dueDate()),
                        toInt(args.estimate()), toInt(args.consumed()));
                    TaskRecord created = control.add(repoId, input);
                    LOG.info("add_task tool called: repo={0} id={1} summary={2}", repoId, created.id(), args.summary());
                    String message = "Task added to '" + control.displayNameOf(repoId) + "'.";
                    if (createdRepository) {
                        message += " Created this Beanbot Tasks repository in the open project.";
                    }
                    return Map.of("status", "ok", "id", created.id(), "message", message);
                }
            });
    }

    private void registerCloseTask(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("repoId", "Id of the repository holding the task. "
                        + "Optional if only one repository exists.")
                .str("taskId", "Id of the task to close (as returned by add_task).")
                .require("taskId")
                .build();

        mcpTools.registerTool(
            "close_task",
            ToolDescriptions.get("close_task"),
            schema,
            new ToolExecutor<CloseTaskInput, Map<String, Object>>(CloseTaskInput.class) {
                @Override
                public Map<String, Object> execute(CloseTaskInput args) {
                    return withLoadedTask(args.repoId(), args.taskId(), loaded -> {
                    TaskRepositoryControl control = loaded.control();
                    String repoId = loaded.repoId();
                    TaskRecord task = loaded.task();
                    if (task.isFinished()) {
                        return Map.of("status", "ok", "id", task.id(),
                            "message", "Task '" + task.summary() + "' is already closed.");
                    }
                    TaskRecord closed = task.withDetails("closed", task.priority(), task.summary(),
                        task.tags(), task.projects(), task.dueDate(), task.estimate(), task.consumed());
                    boolean updated = control.update(repoId, closed);
                    if (!updated) {
                        return ToolResults.fatal("Failed to close task '" + args.taskId() + "'.");
                    }
                    LOG.info("close_task tool called: repo={0} id={1}", repoId, task.id());
                    return Map.of("status", "ok", "id", task.id(),
                        "message", "Task '" + task.summary() + "' closed in '" + control.displayNameOf(repoId) + "'.");
                    });
                }
            });
    }

    private void registerUpdateTask(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("repoId", "Id of the repository holding the task. "
                        + "Optional if only one repository exists.")
                .str("taskId", "Id of the task to update (as returned by add_task).")
                .str("summary", "New summary/title. Omitted fields are left unchanged.")
                .str("status", "'open' or 'closed'. Setting 'closed' records completion; 'open' reopens.")
                .str("priority", "Single uppercase letter A-Z.")
                .str("projects", "Comma-separated project names. Empty string clears; omitted keeps current.")
                .str("tags", "Comma-separated tags. Empty string clears; omitted keeps current.")
                .str("dueDate", "ISO-8601 due date. Empty string clears; omitted keeps current.")
                .integer("estimate", "Estimated effort units.")
                .integer("consumed", "Consumed effort units.")
                .require("taskId")
                .build();

        mcpTools.registerTool(
            "update_task",
            ToolDescriptions.get("update_task"),
            schema,
            new ToolExecutor<UpdateTaskInput, Map<String, Object>>(UpdateTaskInput.class) {
                @Override
                public Map<String, Object> execute(UpdateTaskInput args) {
                    return withLoadedTask(args.repoId(), args.taskId(), loaded -> {
                    TaskRepositoryControl control = loaded.control();
                    String repoId = loaded.repoId();
                    TaskRecord task = loaded.task();
                    if (args.summary() != null && args.summary().isBlank()) {
                        return ToolResults.error("summary cannot be blank");
                    }
                    if (args.priority() != null && !args.priority().matches("[A-Z]")) {
                        return ToolResults.error("Invalid priority '" + args.priority() + "'. Priority must be a single uppercase letter A-Z.");
                    }
                    if (args.status() != null && !isValidStatus(args.status())) {
                        return ToolResults.error("Invalid status '" + args.status() + "'. Status must be 'open' or 'closed'.");
                    }
                    String summary = args.summary() != null ? args.summary().trim() : task.summary();
                    String status = args.status() != null ? args.status().trim() : task.status();
                    String priority = args.priority() != null ? args.priority() : task.priority();
                    List<String> tags = args.tags() != null ? TaskInput.splitCsv(args.tags()) : task.tags();
                    List<String> projects = args.projects() != null
                            ? TaskInput.splitCsv(args.projects()) : task.projects();
                    String dueDate = args.dueDate() != null ? args.dueDate().trim() : task.dueDate();
                    int estimate = args.estimate() != null ? args.estimate() : task.estimate();
                    int consumed = args.consumed() != null ? args.consumed() : task.consumed();
                    TaskRecord updated = task.withDetails(status, priority, summary,
                        tags, projects, dueDate, estimate, consumed);
                    boolean ok = control.update(repoId, updated);
                    if (!ok) {
                        return ToolResults.fatal("Failed to update task '" + args.taskId() + "'.");
                    }
                    LOG.info("update_task tool called: repo={0} id={1}", repoId, task.id());
                    return Map.of("status", "ok", "id", task.id(),
                        "message", "Task '" + task.id() + "' updated in '" + control.displayNameOf(repoId) + "'.");
                    });
                }
            });
    }

    private void registerSearchTask(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("repoId", "Id of the repository to search. "
                        + "Optional; searches all repositories when omitted.")
                .str("query", "Case-insensitive substring to match against open task summaries.")
                .require("query")
                .build();

        mcpTools.registerTool(
            "search_task",
            ToolDescriptions.get("search_task"),
            schema,
            new ToolExecutor<SearchTaskInput, Map<String, Object>>(SearchTaskInput.class) {
                @Override
                public Map<String, Object> execute(SearchTaskInput args) throws Exception {
                    TaskRepositoryControl control = Lookup.getDefault().lookup(TaskRepositoryControl.class);
                    if (control == null) {
                        return ToolResults.unavailable("TaskRepositoryControl");
                    }
                    if (args.query() == null || args.query().isBlank()) {
                        return ToolResults.required("query");
                    }
                    String needle = args.query().trim().toLowerCase(Locale.ROOT);

                    List<String> ids = control.repositoryIds();
                    if (ids.isEmpty()) {
                        return ToolResults.error("No Beanbot Tasks repository configured. Add one in Tasks options first.");
                    }
                    List<String> scope = ids;
                    if (args.repoId() != null && !args.repoId().isBlank()) {
                        if (!ids.contains(args.repoId())) {
                            return ToolResults.error("Unknown repository '" + args.repoId() + "'. Available: " + String.join(", ", ids));
                        }
                        scope = List.of(args.repoId());
                    }

                    List<Map<String, Object>> matches = new ArrayList<>();
                    for (String repo : scope) {
                        for (TaskRecord task : control.list(repo)) {
                            if (task.isFinished()) {
                                continue;
                            }
                            if (task.summary() != null
                                    && task.summary().toLowerCase(Locale.ROOT).contains(needle)) {
                                matches.add(Map.of(
                                    "repoId", repo,
                                    "taskId", task.id(),
                                    "summary", task.summary(),
                                    "displayName", control.displayNameOf(repo)));
                                if (matches.size() >= SEARCH_MAX_RESULTS) {
                                    LOG.info("search_task tool called: query={0} matched={1}", args.query(), matches.size());
                                    return Map.of("status", "ok", "matches", matches);
                                }
                            }
                        }
                    }
                    LOG.info("search_task tool called: query={0} matched={1}", args.query(), matches.size());
                    return Map.of("status", "ok", "matches", matches);
                }
            });
    }

    /** Maximum number of matching tasks returned by {@code search_task}. */
    private static final int SEARCH_MAX_RESULTS = 10;

    private record LoadedTask(TaskRepositoryControl control, String repoId, TaskRecord task,
            Map<String, Object> error) {
        boolean ok() {
            return error == null;
        }
    }

    /** Runs {@code body} with the loaded task, or returns the load error. */
    private static Map<String, Object> withLoadedTask(String repoId, String taskId,
            Function<LoadedTask, Map<String, Object>> body) {
        LoadedTask loaded = loadTask(repoId, taskId);
        if (!loaded.ok()) {
            return loaded.error();
        }
        return body.apply(loaded);
    }

    private static LoadedTask loadTask(String repoIdArg, String taskIdArg) {
        TaskRepositoryControl control = Lookup.getDefault().lookup(TaskRepositoryControl.class);
        if (control == null) {
            return new LoadedTask(null, null, null,
                    ToolResults.unavailable("TaskRepositoryControl"));
        }
        if (taskIdArg == null || taskIdArg.isBlank()) {
            return new LoadedTask(null, null, null,
                    ToolResults.required("taskId"));
        }
        String repoId = resolveRepository(control, repoIdArg);
        if (repoId == null) {
            return new LoadedTask(control, null, null, resolveError(control, repoIdArg));
        }
        TaskRecord task = control.get(repoId, taskIdArg.trim());
        if (task == null) {
            return new LoadedTask(control, repoId, null, ToolResults.error(
                    "Task '" + taskIdArg + "' not found in '" + control.displayNameOf(repoId) + "'."));
        }
        return new LoadedTask(control, repoId, task, null);
    }

    /**
     * Resolves the repository id to operate on: the given id if valid, the
     * single existing repository, or null when it cannot be resolved.
     */
    private static String resolveRepository(TaskRepositoryControl control, String repoId) {
        List<String> ids = control.repositoryIds();
        if (ids.isEmpty()) {
            return null;
        }
        if (repoId == null || repoId.isBlank()) {
            return ids.size() == 1 ? ids.get(0) : null;
        }
        return ids.contains(repoId) ? repoId : null;
    }

    /** Builds the error map for an unresolvable repository id. */
    private static Map<String, Object> resolveError(TaskRepositoryControl control, String repoId) {
        List<String> ids = control.repositoryIds();
        if (ids.isEmpty()) {
            return ToolResults.error("No Beanbot Tasks repository configured. Add one in Tasks options first.");
        }
        if (repoId == null || repoId.isBlank()) {
            return ToolResults.error("Multiple repositories exist; provide repoId. Available: " + String.join(", ", ids));
        }
        return ToolResults.error("Unknown repository '" + repoId + "'. Available: " + String.join(", ", ids));
    }

    /**
     * True if the status maps to an explicit {@link TaskStatus}; null/blank and
     * unknown values like "in-progress" or "cancelled" are rejected so a typo
     * never silently becomes "open".
     */
    private static boolean isValidStatus(String status) {
        return TaskStatus.fromValue(status).value().equalsIgnoreCase(status.trim());
    }

    private static String emptyIfNull(String s) {
        return s == null ? "" : s;
    }

    private static int toInt(Integer v) {
        return v == null ? 0 : v;
    }

    private static String currentProjectRoot() {
        SessionQuery sessions = Lookup.getDefault().lookup(SessionQuery.class);
        String sessionDirectory = sessions == null ? null : sessions.getCurrentSessionDirectory();
        if (sessionDirectory == null || sessionDirectory.isBlank()) {
            return null;
        }
        ProjectQuery projects = Lookup.getDefault().lookup(ProjectQuery.class);
        Project[] openProjects = projects == null ? new Project[0] : projects.getAllOpenProjects();
        String currentRoot = null;
        for (Project project : openProjects) {
            String root = ProjectPaths.nativePath(project);
            if (root != null && FileAccessGuard.isInsideProject(root, sessionDirectory)
                    && (currentRoot == null || root.length() > currentRoot.length())) {
                currentRoot = root;
            }
        }
        return currentRoot;
    }
}
