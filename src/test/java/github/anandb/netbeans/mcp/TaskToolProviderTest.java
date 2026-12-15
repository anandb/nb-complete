package github.anandb.netbeans.mcp;

import github.anandb.netbeans.mcp.input.AddTaskInput;
import github.anandb.netbeans.mcp.input.CloseTaskInput;
import github.anandb.netbeans.mcp.input.SearchTaskInput;
import github.anandb.netbeans.mcp.input.UpdateTaskInput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.File;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.json.Json;
import github.anandb.netbeans.model.TaskInput;
import github.anandb.netbeans.contract.TaskRepositoryControl;
import github.anandb.netbeans.model.TaskRecord;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.support.ProjectPaths;
import org.netbeans.api.project.Project;
import org.openide.util.Lookup;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TaskToolProviderTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    @TempDir
    Path tempDir;

    @Mock
    private McpTools mcpTools;

    @Mock
    private TaskRepositoryControl taskRepositoryControl;

    private MockedStatic<Lookup> lookupMock;
    private Lookup mockLookup;
    private TaskToolProvider provider;

    @BeforeEach
    void setUp() {
        lookupMock = mockStatic(Lookup.class);
        mockLookup = mock(Lookup.class);
        lookupMock.when(Lookup::getDefault).thenReturn(mockLookup);
        when(mockLookup.lookup(TaskRepositoryControl.class)).thenReturn(taskRepositoryControl);

        provider = new TaskToolProvider();
    }

    @AfterEach
    void tearDown() {
        if (lookupMock != null) {
            lookupMock.close();
        }
    }

    @SuppressWarnings("unchecked")
    private ToolExecutor<AddTaskInput, Map<String, Object>> registerAndGetExecutor() {
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> executorCaptor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools).registerTool(eq("add_task"), any(), any(), executorCaptor.capture());
        return executorCaptor.getValue();
    }

    @SuppressWarnings("unchecked")
    private ToolExecutor<CloseTaskInput, Map<String, Object>> registerAndGetCloseExecutor() {
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> executorCaptor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools).registerTool(eq("close_task"), any(), any(), executorCaptor.capture());
        return executorCaptor.getValue();
    }

    @SuppressWarnings("unchecked")
    private ToolExecutor<SearchTaskInput, Map<String, Object>> registerAndGetSearchExecutor() {
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> executorCaptor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools).registerTool(eq("search_task"), any(), any(), executorCaptor.capture());
        return executorCaptor.getValue();
    }

    private File createTempCsvFile(String repoId) throws Exception {
        File csvFile = tempDir.resolve("tasks_" + repoId + ".txt").toFile();
        csvFile.createNewFile();
        when(taskRepositoryControl.tasksPathOf(repoId)).thenReturn(csvFile.getAbsolutePath());
        return csvFile;
    }

    private TaskRecord mockTaskRecord(String id, String summary) {
        return new TaskRecord(id, "open", "B", summary, List.of(), List.of(),
            "", 0, 0, "", "", "");
    }

    @Test
    void registersAddTaskTool() {
        provider.registerTools(mcpTools);

        ArgumentCaptor<String> descCaptor = ArgumentCaptor.forClass(String.class);

        verify(mcpTools).registerTool(eq("add_task"), descCaptor.capture(), any(), any());

        assertNotNull(descCaptor.getValue());
        assertTrue(descCaptor.getValue().contains("Creates a task"));
    }

    @Test
    void schemaHasAllProperties() {
        provider.registerTools(mcpTools);

        ArgumentCaptor<Json> schemaCaptor = ArgumentCaptor.forClass(Json.class);
        verify(mcpTools).registerTool(eq("add_task"), any(), schemaCaptor.capture(), any());

        JsonNode schema = MAPPER.valueToTree(schemaCaptor.getValue());
        assertEquals("object", schema.get("type").asText());

        JsonNode properties = schema.get("properties");
        assertNotNull(properties);
        assertTrue(properties.has("repoId"));
        assertTrue(properties.has("summary"));
        assertTrue(properties.has("status"));
        assertTrue(properties.has("priority"));
        assertTrue(properties.has("projects"));
        assertTrue(properties.has("tags"));
        assertTrue(properties.has("dueDate"));
        assertTrue(properties.has("estimate"));
        assertTrue(properties.has("consumed"));

        assertEquals(1, schema.get("required").size());
        assertEquals("summary", schema.get("required").get(0).asText());
    }

    @SuppressWarnings("unchecked")
    @Test
    void successfulTaskCreation() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        createTempCsvFile("repo1");
        when(taskRepositoryControl.add(eq("repo1"), any(TaskInput.class))).thenReturn(mockTaskRecord("t-1", "Fix bug"));

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput(null, "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("ok", result.get("status"));
        assertEquals("t-1", result.get("id"));
        assertEquals("Task added to 'My Tasks'.", result.get("message"));

        ArgumentCaptor<TaskInput> inputCaptor = ArgumentCaptor.forClass(TaskInput.class);
        verify(taskRepositoryControl).add(eq("repo1"), inputCaptor.capture());
        assertEquals("Fix bug", inputCaptor.getValue().summary());
    }

    @SuppressWarnings("unchecked")
    @Test
    void createsDefaultRepositoryForCurrentSessionProjectAmongOpenProjects() throws Exception {
        ProjectQuery projectQuery = mock(ProjectQuery.class);
        SessionQuery sessionQuery = mock(SessionQuery.class);
        Project project = mock(Project.class);
        Project otherProject = mock(Project.class);
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[]{project, otherProject});
        when(sessionQuery.getCurrentSessionDirectory()).thenReturn("/workspace/project/src");
        when(mockLookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
        when(mockLookup.lookup(SessionQuery.class)).thenReturn(sessionQuery);
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of(), List.of("default-repo"));
        when(taskRepositoryControl.ensureDefaultRepository("/workspace/project"))
                .thenReturn(new TaskRepositoryControl.DefaultRepository("default-repo", true));
        when(taskRepositoryControl.displayNameOf("default-repo")).thenReturn("BeanBot Tasks");
        createTempCsvFile("default-repo");
        when(taskRepositoryControl.add(eq("default-repo"), any(TaskInput.class)))
                .thenReturn(mockTaskRecord("t-1", "Fix bug"));

        try (MockedStatic<ProjectPaths> paths = mockStatic(ProjectPaths.class)) {
            paths.when(() -> ProjectPaths.nativePath(project)).thenReturn("/workspace/project");
            paths.when(() -> ProjectPaths.nativePath(otherProject)).thenReturn("/workspace/other");
            ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
            Map<String, Object> result = executor.execute(
                    new AddTaskInput(null, "Fix bug", null, null, null, null, null, null, null));

            assertEquals("ok", result.get("status"));
            assertTrue(result.get("message").toString().contains("Created this Beanbot Tasks repository"));
            verify(taskRepositoryControl).ensureDefaultRepository("/workspace/project");
            verify(taskRepositoryControl).add(eq("default-repo"), any(TaskInput.class));
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenSummaryIsBlank() throws Exception {
        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput(null, "  ", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertEquals("summary is required", result.get("message"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenNoRepositoriesConfigured() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of());

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput(null, "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("current session project"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenMultipleReposAndNoRepoId() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1", "repo2"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("Work");
        when(taskRepositoryControl.displayNameOf("repo2")).thenReturn("Personal");

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput(null, "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Which Beanbot Tasks repository"));
        assertTrue(result.get("message").toString().contains("repo1 (Work)"));
        assertTrue(result.get("message").toString().contains("repo2 (Personal)"));
        verify(taskRepositoryControl, never()).add(eq("repo1"), any(TaskInput.class));
        verify(taskRepositoryControl, never()).add(eq("repo2"), any(TaskInput.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenUnknownRepoId() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("unknown", "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Unknown repository 'unknown'"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void autoSelectsSingleRepository() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("only-repo"));
        when(taskRepositoryControl.displayNameOf("only-repo")).thenReturn("Only Repo");
        createTempCsvFile("only-repo");
        when(taskRepositoryControl.add(eq("only-repo"), any(TaskInput.class))).thenReturn(mockTaskRecord("t-1", "Fix bug"));

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput(null, "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("ok", result.get("status"));
        verify(taskRepositoryControl).add(eq("only-repo"), any(TaskInput.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void passesAllFieldsToTaskInput() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        createTempCsvFile("repo1");
        TaskRecord mockRecord = new TaskRecord("t-1", "open", "A", "Critical fix", List.of("urgent"), List.of("backend"),
            "2026-09-01", 5, 2, "", "", "");
        when(taskRepositoryControl.add(eq("repo1"), any(TaskInput.class))).thenReturn(mockRecord);

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("repo1", "Critical fix", "open", "A", "backend", "urgent",
            "2026-09-01", 5, 2);
        Map<String, Object> result = executor.execute(input);

        assertEquals("ok", result.get("status"));

        ArgumentCaptor<TaskInput> inputCaptor = ArgumentCaptor.forClass(TaskInput.class);
        verify(taskRepositoryControl).add(eq("repo1"), inputCaptor.capture());
        TaskInput captured = inputCaptor.getValue();
        assertEquals("Critical fix", captured.summary());
        assertEquals("open", captured.status());
        assertEquals("A", captured.priority());
        assertEquals("urgent", captured.tags());
        assertEquals("backend", captured.projects());
        assertEquals("2026-09-01", captured.dueDate());
        assertEquals(5, captured.estimate());
        assertEquals(2, captured.consumed());
    }

    @SuppressWarnings("unchecked")
    @Test
    void worksWithExplicitRepoId() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1", "repo2"));
        when(taskRepositoryControl.displayNameOf("repo2")).thenReturn("Second Repo");
        createTempCsvFile("repo2");
        when(taskRepositoryControl.add(eq("repo2"), any(TaskInput.class))).thenReturn(mockTaskRecord("t-1", "Task"));

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("repo2", "Task", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("ok", result.get("status"));
        verify(taskRepositoryControl).add(eq("repo2"), any(TaskInput.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void handlesNullOptionalFields() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        createTempCsvFile("repo1");
        when(taskRepositoryControl.add(eq("repo1"), any(TaskInput.class))).thenReturn(mockTaskRecord("t-1", "Minimal task"));

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput(null, "Minimal task", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("ok", result.get("status"));

        ArgumentCaptor<TaskInput> inputCaptor = ArgumentCaptor.forClass(TaskInput.class);
        verify(taskRepositoryControl).add(eq("repo1"), inputCaptor.capture());
        TaskInput captured = inputCaptor.getValue();
        assertEquals("Minimal task", captured.summary());
        assertEquals("", captured.status());
        assertEquals("", captured.priority());
        assertEquals("", captured.tags());
        assertEquals("", captured.projects());
        assertEquals("", captured.dueDate());
        assertEquals(0, captured.estimate());
        assertEquals(0, captured.consumed());
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenRepositoryFileNotFound() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.tasksPathOf("repo1")).thenReturn("/nonexistent/path/tasks.txt");

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("repo1", "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Repository file not found"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenRepositoryHasNoFilePath() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.tasksPathOf("repo1")).thenReturn("");

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("repo1", "Fix bug", null, null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("has no file path configured"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenPriorityIsInvalid() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        createTempCsvFile("repo1");

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("repo1", "Fix bug", null, "URGENT", null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Invalid priority"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorWhenStatusIsInvalid() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        createTempCsvFile("repo1");

        ToolExecutor<AddTaskInput, Map<String, Object>> executor = registerAndGetExecutor();
        AddTaskInput input = new AddTaskInput("repo1", "Fix bug", "in-progress", null, null, null, null, null, null);
        Map<String, Object> result = executor.execute(input);

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Invalid status"));
    }

    // --- close_task ---

    @Test
    void registersCloseTaskTool() {
        provider.registerTools(mcpTools);

        ArgumentCaptor<String> descCaptor = ArgumentCaptor.forClass(String.class);

        verify(mcpTools).registerTool(eq("close_task"), descCaptor.capture(), any(Json.class), any());

        assertTrue(descCaptor.getValue().contains("Closes (marks as done)"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskSucceeds() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(mockTaskRecord("t-1", "Fix bug"));
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "t-1"));

        assertEquals("ok", result.get("status"));
        assertEquals("t-1", result.get("id"));
        assertEquals("Task 'Fix bug' closed in 'My Tasks'.", result.get("message"));

        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl).update(eq("repo1"), captor.capture());
        assertEquals("closed", captor.getValue().status());
        assertEquals("Fix bug", captor.getValue().summary());
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskReturnsOkWhenAlreadyClosed() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord closedTask = new TaskRecord("t-1", "closed", "B", "Fix bug", List.of(), List.of(),
            "", 0, 0, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(closedTask);

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "t-1"));

        assertEquals("ok", result.get("status"));
        assertTrue(result.get("message").toString().contains("already closed"));
        verify(taskRepositoryControl, never()).update(any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskReturnsErrorWhenTaskNotFound() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.get("repo1", "missing")).thenReturn(null);

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "missing"));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("not found"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskReturnsErrorWhenTaskIdBlank() throws Exception {
        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "  "));

        assertEquals("error", result.get("status"));
        assertEquals("taskId is required", result.get("message"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskReturnsErrorWhenNoRepositories() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of());

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "t-1"));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("No Beanbot Tasks repository configured"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskReturnsErrorWhenMultipleReposNoId() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1", "repo2"));

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "t-1"));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Multiple repositories exist"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskPreservesTaskFields() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord open = new TaskRecord("t-1", "open", "A", "Critical fix", List.of("urgent"), List.of("backend"),
            "2026-09-01", 5, 2, "2026-08-01", "", "2026-08-02");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(open);
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput("repo1", "t-1"));

        assertEquals("ok", result.get("status"));

        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl).update(eq("repo1"), captor.capture());
        TaskRecord updated = captor.getValue();
        assertEquals("closed", updated.status());
        assertEquals("A", updated.priority());
        assertEquals("Critical fix", updated.summary());
        assertEquals(List.of("urgent"), updated.tags());
        assertEquals(List.of("backend"), updated.projects());
        assertEquals("2026-09-01", updated.dueDate());
        assertEquals(5, updated.estimate());
        assertEquals(2, updated.consumed());
    }

    @SuppressWarnings("unchecked")
    @Test
    void closeTaskReturnsErrorWhenUpdateFails() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(mockTaskRecord("t-1", "Fix bug"));
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(false);

        ToolExecutor<CloseTaskInput, Map<String, Object>> executor = registerAndGetCloseExecutor();
        Map<String, Object> result = executor.execute(new CloseTaskInput(null, "t-1"));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Failed to close task"));
    }

    // --- search_task ---

    @Test
    void registersSearchTaskTool() {
        provider.registerTools(mcpTools);

        ArgumentCaptor<String> descCaptor = ArgumentCaptor.forClass(String.class);

        verify(mcpTools).registerTool(eq("search_task"), descCaptor.capture(), any(Json.class), any());

        assertTrue(descCaptor.getValue().contains("Searches open tasks"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchMatchesOpenTasksAcrossRepos() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1", "repo2"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.displayNameOf("repo2")).thenReturn("Other Tasks");
        TaskRecord openLogin = new TaskRecord("t-1", "open", "B", "Fix the login bug", List.of(), List.of(),
            "", 0, 0, "", "", "");
        TaskRecord closedLogin = new TaskRecord("t-2", "closed", "B", "Login refactor", List.of(), List.of(),
            "", 0, 0, "", "", "");
        TaskRecord openDeploy = new TaskRecord("t-3", "open", "C", "Deploy new version", List.of(), List.of(),
            "", 0, 0, "", "", "");
        when(taskRepositoryControl.list("repo1")).thenReturn(List.of(openLogin, closedLogin));
        when(taskRepositoryControl.list("repo2")).thenReturn(List.of(openDeploy));

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput(null, "login"));

        assertEquals("ok", result.get("status"));
        List<Map<String, Object>> matches = (List<Map<String, Object>>) result.get("matches");
        assertEquals(1, matches.size());
        assertEquals("repo1", matches.get(0).get("repoId"));
        assertEquals("t-1", matches.get(0).get("taskId"));
        assertEquals("Fix the login bug", matches.get(0).get("summary"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchIsCaseInsensitive() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.list("repo1")).thenReturn(List.of(mockTaskRecord("t-1", "FIX THE LOGIN BUG")));

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput(null, "login"));

        assertEquals("ok", result.get("status"));
        List<Map<String, Object>> matches = (List<Map<String, Object>>) result.get("matches");
        assertEquals(1, matches.size());
        assertEquals("t-1", matches.get(0).get("taskId"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchExcludesClosedTasks() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        TaskRecord closed = new TaskRecord("t-1", "closed", "B", "Login bug fixed", List.of(), List.of(),
            "", 0, 0, "", "", "");
        when(taskRepositoryControl.list("repo1")).thenReturn(List.of(closed));

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput(null, "login"));

        assertEquals("ok", result.get("status"));
        List<Map<String, Object>> matches = (List<Map<String, Object>>) result.get("matches");
        assertEquals(0, matches.size());
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchLimitsResultsToTen() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        List<TaskRecord> many = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            many.add(mockTaskRecord("t-" + i, "Login item " + i));
        }
        when(taskRepositoryControl.list("repo1")).thenReturn(many);

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput(null, "Login"));

        assertEquals("ok", result.get("status"));
        List<Map<String, Object>> matches = (List<Map<String, Object>>) result.get("matches");
        assertEquals(10, matches.size());
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchScopesToExplicitRepoId() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1", "repo2"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.list("repo1")).thenReturn(List.of(mockTaskRecord("t-1", "Login issue")));
        when(taskRepositoryControl.list("repo2")).thenReturn(List.of(mockTaskRecord("t-2", "Deploy")));

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput("repo1", "Login"));

        assertEquals("ok", result.get("status"));
        List<Map<String, Object>> matches = (List<Map<String, Object>>) result.get("matches");
        assertEquals(1, matches.size());
        assertEquals("repo1", matches.get(0).get("repoId"));
        verify(taskRepositoryControl, never()).list("repo2");
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchReturnsErrorWhenQueryBlank() throws Exception {
        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput(null, "   "));

        assertEquals("error", result.get("status"));
        assertEquals("query is required", result.get("message"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchReturnsErrorWhenNoRepositories() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of());

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput(null, "login"));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("No Beanbot Tasks repository configured"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void searchReturnsErrorWhenUnknownRepoId() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));

        ToolExecutor<SearchTaskInput, Map<String, Object>> executor = registerAndGetSearchExecutor();
        Map<String, Object> result = executor.execute(new SearchTaskInput("unknown", "login"));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("Unknown repository 'unknown'"));
    }

    // --- update_task ---

    @SuppressWarnings("unchecked")
    private ToolExecutor<UpdateTaskInput, Map<String, Object>> updateTaskExecutor() {
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> executorCaptor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools).registerTool(eq("update_task"), any(), any(), executorCaptor.capture());
        return executorCaptor.getValue();
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskChangesOnlyProvidedFields() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord existing = new TaskRecord("t-1", "open", "B", "Old title",
            List.of("urgent"), List.of("backend"), "2026-09-01", 3, 1, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(existing);
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput("repo1", "t-1", "New title", null, null, null, null, null, null, null));

        assertEquals("ok", result.get("status"));
        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl).update(eq("repo1"), captor.capture());
        TaskRecord updated = captor.getValue();
        assertEquals("New title", updated.summary());
        assertEquals("open", updated.status());
        assertEquals("B", updated.priority());
        assertEquals(List.of("urgent"), updated.tags());
        assertEquals(List.of("backend"), updated.projects());
        assertEquals("2026-09-01", updated.dueDate());
        assertEquals(3, updated.estimate());
        assertEquals(1, updated.consumed());
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskClearsTagsWithEmptyString() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord existing = new TaskRecord("t-1", "open", "B", "Fix bug",
            List.of("urgent"), List.of("backend"), "2026-09-01", 0, 0, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(existing);
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput("repo1", "t-1", null, null, null, null, "", null, null, null));

        assertEquals("ok", result.get("status"));
        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl).update(eq("repo1"), captor.capture());
        assertTrue(captor.getValue().tags().isEmpty(), "empty tags string must clear tags");
        assertEquals("2026-09-01", captor.getValue().dueDate());
        assertEquals(List.of("backend"), captor.getValue().projects());
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskRejectsInvalidPriorityAndStatus() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord existing = new TaskRecord("t-1", "open", "B", "Fix bug",
            List.of(), List.of(), "", 0, 0, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(existing);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();

        Map<String, Object> priorityError = executor.execute(
                new UpdateTaskInput("repo1", "t-1", null, null, "bb", null, null, null, null, null));
        assertEquals("error", priorityError.get("status"));
        assertTrue(priorityError.get("message").toString().contains("Invalid priority"));

        Map<String, Object> statusError = executor.execute(
                new UpdateTaskInput("repo1", "t-1", null, "in-progress", null, null, null, null, null, null));
        assertEquals("error", statusError.get("status"));
        assertTrue(statusError.get("message").toString().contains("Invalid status"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskReturnsErrorWhenTaskNotFound() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        when(taskRepositoryControl.get("repo1", "missing")).thenReturn(null);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput("repo1", "missing", "New title", null, null, null, null, null, null, null));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("not found"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskRejectsBlankSummary() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord existing = new TaskRecord("t-1", "open", "B", "Fix bug",
            List.of(), List.of(), "", 0, 0, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(existing);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput("repo1", "t-1", "  ", null, null, null, null, null, null, null));

        assertEquals("error", result.get("status"));
        assertEquals("summary cannot be blank", result.get("message"));
    }

    @Test
    void registersUpdateTaskTool() {
        provider.registerTools(mcpTools);

        ArgumentCaptor<String> descCaptor = ArgumentCaptor.forClass(String.class);
        verify(mcpTools).registerTool(eq("update_task"), descCaptor.capture(), any(Json.class), any());

        assertTrue(descCaptor.getValue().contains("Updates an existing task"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskClosesAndReopensByStatus() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord openTask = new TaskRecord("t-1", "open", "B", "Fix bug",
            List.of(), List.of(), "", 0, 0, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(openTask);
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();

        executor.execute(new UpdateTaskInput("repo1", "t-1", null, "closed", null, null, null, null, null, null));
        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl).update(eq("repo1"), captor.capture());
        assertEquals("closed", captor.getValue().status());
        assertEquals("Fix bug", captor.getValue().summary());

        TaskRecord closedTask = new TaskRecord("t-1", "closed", "B", "Fix bug",
            List.of(), List.of(), "", 0, 0, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(closedTask);

        executor.execute(new UpdateTaskInput("repo1", "t-1", null, "open", null, null, null, null, null, null));
        ArgumentCaptor<TaskRecord> reopenCaptor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl, times(2))
                .update(eq("repo1"), reopenCaptor.capture());
        assertEquals("open", reopenCaptor.getValue().status());
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskUpdatesNumericAndDateFields() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("repo1"));
        when(taskRepositoryControl.displayNameOf("repo1")).thenReturn("My Tasks");
        TaskRecord existing = new TaskRecord("t-1", "open", "B", "Fix bug",
            List.of(), List.of(), "2026-09-01", 3, 1, "", "", "");
        when(taskRepositoryControl.get("repo1", "t-1")).thenReturn(existing);
        when(taskRepositoryControl.update(eq("repo1"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput("repo1", "t-1", null, null, null, null, null, "2026-10-01", 8, 4));

        assertEquals("ok", result.get("status"));
        ArgumentCaptor<TaskRecord> captor = ArgumentCaptor.forClass(TaskRecord.class);
        verify(taskRepositoryControl).update(eq("repo1"), captor.capture());
        assertEquals("2026-10-01", captor.getValue().dueDate());
        assertEquals(8, captor.getValue().estimate());
        assertEquals(4, captor.getValue().consumed());
        assertEquals("Fix bug", captor.getValue().summary());
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskAutoSelectsSingleRepository() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of("only-repo"));
        when(taskRepositoryControl.displayNameOf("only-repo")).thenReturn("Only Repo");
        TaskRecord existing = new TaskRecord("t-1", "open", "B", "Fix bug",
            List.of(), List.of(), "", 0, 0, "", "", "");
        when(taskRepositoryControl.get("only-repo", "t-1")).thenReturn(existing);
        when(taskRepositoryControl.update(eq("only-repo"), any(TaskRecord.class))).thenReturn(true);

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput(null, "t-1", "New title", null, null, null, null, null, null, null));

        assertEquals("ok", result.get("status"));
        assertTrue(result.get("message").toString().contains("Only Repo"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void updateTaskReturnsErrorWhenNoRepositories() throws Exception {
        when(taskRepositoryControl.repositoryIds()).thenReturn(List.of());

        ToolExecutor<UpdateTaskInput, Map<String, Object>> executor = updateTaskExecutor();
        Map<String, Object> result = executor.execute(
                new UpdateTaskInput(null, "t-1", null, null, null, null, null, null, null, null));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("No Beanbot Tasks repository configured"));
    }
}
