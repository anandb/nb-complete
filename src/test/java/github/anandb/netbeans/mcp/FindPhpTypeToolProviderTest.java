package github.anandb.netbeans.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

import org.netbeans.api.project.Project;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;

import github.anandb.netbeans.contract.FileCacheQuery;
import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.mcp.input.FindPhpTypeInput;

/**
 * find_php_type indexes the project's own PHP sources (vendor is already out of the file cache)
 * and answers declaration questions with a FQN, a path and a line.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FindPhpTypeToolProviderTest {

    @TempDir
    Path tempDir;

    @Mock
    private McpTools mcpTools;

    @Mock
    private ProjectQuery projectQuery;

    @Mock
    private FileCacheQuery cache;

    @Mock
    private Project project;

    @Mock
    private FileObject projectDir;

    @Mock
    private Project secondProject;

    @Mock
    private FileObject secondDir;

    @Mock
    private FileObject billingFile;

    @Mock
    private FileObject controllerFile;

    @Mock
    private FileObject helperFile;

    private MockedStatic<Lookup> lookupMock;
    private MockedStatic<FileUtil> fileUtilMock;
    private ToolExecutor<FindPhpTypeInput, Map<String, Object>> executor;
    private Path root;

    @BeforeEach
    void setUp() throws IOException {
        root = tempDir.resolve("shop");
        Path billing = write("app/Services/Billing.php", """
                <?php
                namespace App\\Services;

                class Billing {}
                """);
        Path controller = write("app/Http/HomeController.php", """
                <?php
                namespace App\\Http;

                class HomeController {}
                interface FrontPage {}
                """);
        Path helper = write("app/helpers.php", """
                <?php
                namespace App;

                function helper() {}
                """);

        lookupMock = mockStatic(Lookup.class);
        Lookup lookup = mock(Lookup.class);
        lookupMock.when(Lookup::getDefault).thenReturn(lookup);
        when(lookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
        when(lookup.lookup(FileCacheQuery.class)).thenReturn(cache);
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {project});
        when(project.getProjectDirectory()).thenReturn(projectDir);

        fileUtilMock = mockStatic(FileUtil.class);
        fileUtilMock.when(() -> FileUtil.toFile(projectDir)).thenReturn(root.toFile());
        fileUtilMock.when(() -> FileUtil.toFile(billingFile)).thenReturn(billing.toFile());
        fileUtilMock.when(() -> FileUtil.toFile(controllerFile)).thenReturn(controller.toFile());
        fileUtilMock.when(() -> FileUtil.toFile(helperFile)).thenReturn(helper.toFile());

        when(cache.isReady()).thenReturn(true);
        when(cache.getProjectName(root.toFile().getAbsolutePath())).thenReturn("shop");
        when(cache.getCacheVersion()).thenReturn(1L);
        when(cache.getFiles("shop")).thenReturn(List.of(
                new FileCacheQuery.CachedFile(billingFile, "shop", "app/Services/Billing.php"),
                new FileCacheQuery.CachedFile(controllerFile, "shop", "app/Http/HomeController.php"),
                new FileCacheQuery.CachedFile(helperFile, "shop", "app/helpers.php")));

        FindPhpTypeToolProvider provider = new FindPhpTypeToolProvider();
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> captor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools, times(1)).registerTool(eq("find_php_type"), any(), any(), captor.capture());
        executor = captor.getValue();
    }

    @AfterEach
    void tearDown() {
        fileUtilMock.close();
        lookupMock.close();
    }

    @Test
    void registersFindPhpTypeWithItsInputRecord() {
        assertEquals(FindPhpTypeInput.class, executor.getArgClass());
    }

    @Test
    void findsAClassBySimpleNamePrefix() throws Exception {
        Map<String, Object> result = execute("Bill", null, null, null, null);

        assertEquals("ok", result.get("status"));
        assertEquals(1, result.get("count"));
        Map<String, Object> match = matches(result).get(0);
        assertEquals("App\\Services\\Billing", match.get("name"));
        assertEquals("class", match.get("type"));
        assertEquals(root.resolve("app/Services/Billing.php").toFile().getAbsolutePath(), match.get("path"));
        assertEquals(4, match.get("line"));
        assertEquals(root.toFile().getAbsolutePath(), match.get("project"));
    }

    @Test
    void camelInitialsFindLongNames() throws Exception {
        assertEquals("App\\Http\\HomeController",
                matches(execute("HC", null, null, null, null)).get(0).get("name"));
        assertTrue(FindPhpTypeToolProvider.camelMatches("NPE", "NullPointerException"));
        assertFalse(FindPhpTypeToolProvider.camelMatches("XYZ", "NullPointerException"));
    }

    @Test
    void exactMatchesTheFullyQualifiedName() throws Exception {
        assertEquals(1, execute("App\\Services\\Billing", "exact", null, null, null).get("count"));
        assertEquals(0, execute("Billing", "exact", "interface", null, null).get("count"));
    }

    @Test
    void regexpSearchesTheFullyQualifiedName() throws Exception {
        Map<String, Object> result = execute("App\\\\Http\\\\.*", "regexp", null, null, null);

        assertEquals(2, result.get("count"));
        assertEquals("App\\Http\\FrontPage", matches(result).get(0).get("name"));
        assertEquals("App\\Http\\HomeController", matches(result).get(1).get("name"));
    }

    @Test
    void typeFilterSelectsFunctionsOrInterfaces() throws Exception {
        Map<String, Object> function = execute("helper", null, "function", null, null);
        assertEquals(1, function.get("count"));
        assertEquals("function", matches(function).get(0).get("type"));

        assertEquals(0, execute("helper", null, "class", null, null).get("count"));
        assertEquals("interface", matches(execute("FrontPage", null, "interface", null, null)).get(0).get("type"));
    }

    @Test
    void limitTruncatesTheMatches() throws Exception {
        Map<String, Object> result = execute("A", "prefix", null, null, 1);

        assertEquals(1, matches(result).size());
        assertEquals(true, result.get("truncated"));
    }

    @Test
    void rejectsBadInput() throws Exception {
        assertEquals("query is required", execute("  ", null, null, null, null).get("message"));
        assertTrue(((String) execute("x", "fuzzy", null, null, null).get("message")).startsWith("kind must be one of"));
        assertTrue(((String) execute("x", null, "method", null, null).get("message")).startsWith("type must be one of"));
        assertTrue(((String) execute("Foo[", "regexp", null, null, null).get("message"))
                .startsWith("query is not a valid regular expression"));
    }

    @Test
    void rejectsAProjectPathThatIsNotOpen() throws Exception {
        Map<String, Object> result = execute("Bill", null, null, tempDir.resolve("elsewhere").toString(), null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Not an open project"));
    }

    @Test
    void reusesTheIndexUntilTheFileCacheVersionMoves() throws Exception {
        execute("Bill", null, null, null, null);
        execute("Bill", null, null, null, null);

        verify(cache, times(1)).getFiles("shop");

        when(cache.getCacheVersion()).thenReturn(2L);
        execute("Bill", null, null, null, null);

        verify(cache, times(2)).getFiles("shop");
    }

    @Test
    void aProjectTheCacheDoesNotKnowIsReportedInsteadOfSilentlyEmpty() throws Exception {
        when(cache.getProjectName(anyString())).thenReturn(null);

        Map<String, Object> result = execute("Bill", null, null, null, null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("File index does not know"));
    }

    @Test
    void aPartiallyUnknownWorkspaceStillSearchesWhatItCan() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {project, secondProject});
        when(secondProject.getProjectDirectory()).thenReturn(secondDir);
        when(secondDir.getPath()).thenReturn("other");
        when(cache.getProjectName("other")).thenReturn(null);

        Map<String, Object> result = execute("Bill", null, null, null, null);

        assertEquals("ok", result.get("status"));
        assertEquals(1, result.get("count"));
        assertEquals(List.of("other"), result.get("unindexedProjects"));
    }

    @Test
    void anUnreadyIndexIsAnErrorInsteadOfAnEmptyAnswer() throws Exception {
        when(cache.isReady()).thenReturn(false);

        Map<String, Object> result = execute("Bill", null, null, null, null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("File index is still building"));
    }

    @Test
    void aLongRegexpQueryIsRejected() throws Exception {
        Map<String, Object> result = execute("a".repeat(201), "regexp", null, null, null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).contains("too long"));
    }

    private Path write(String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private Map<String, Object> execute(String query, String kind, String type, String projectPath,
            Integer limit) throws Exception {
        return executor.execute(new FindPhpTypeInput(query, kind, type, projectPath, limit));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> matches(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("matches");
    }
}
