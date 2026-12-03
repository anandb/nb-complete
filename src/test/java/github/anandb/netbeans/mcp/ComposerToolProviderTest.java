package github.anandb.netbeans.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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

import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.mcp.input.ComposerInfoInput;

/**
 * composer_info answers the PHP dependency questions from the manifest and the lock file, so the
 * model does not read two large JSON files by hand.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ComposerToolProviderTest {

    @TempDir
    Path tempDir;

    @Mock
    private McpTools mcpTools;

    @Mock
    private ProjectQuery projectQuery;

    @Mock
    private Project project;

    @Mock
    private Project secondProject;

    @Mock
    private FileObject projectDir;

    @Mock
    private FileObject secondDir;

    private MockedStatic<Lookup> lookupMock;
    private MockedStatic<FileUtil> fileUtilMock;
    private ToolExecutor<ComposerInfoInput, Map<String, Object>> executor;
    private Path root;

    @BeforeEach
    void setUp() throws IOException {
        root = tempDir.resolve("shop");
        Files.createDirectories(root.resolve("vendor/bin"));
        Files.writeString(root.resolve("composer.json"), """
                {
                  "name": "acme/shop",
                  "require": {"php": "^8.2", "laravel/framework": "^10.0"},
                  "require-dev": {"phpunit/phpunit": "^10.5"},
                  "autoload": {"psr-4": {"App\\\\": "app/"}}
                }
                """);
        Files.writeString(root.resolve("composer.lock"), """
                {
                  "packages": [{"name": "laravel/framework", "version": "v10.48.2"}],
                  "packages-dev": [{"name": "phpunit/phpunit", "version": "10.5.20"}]
                }
                """);
        Files.writeString(root.resolve("vendor/bin/phpunit"), "#!/bin/sh\n");

        lookupMock = mockStatic(Lookup.class);
        Lookup lookup = mock(Lookup.class);
        lookupMock.when(Lookup::getDefault).thenReturn(lookup);
        when(lookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {project});
        when(project.getProjectDirectory()).thenReturn(projectDir);

        fileUtilMock = mockStatic(FileUtil.class);
        fileUtilMock.when(() -> FileUtil.toFile(projectDir)).thenReturn(root.toFile());
        fileUtilMock.when(() -> FileUtil.toFile(secondDir)).thenReturn(tempDir.resolve("other").toFile());

        ComposerToolProvider provider = new ComposerToolProvider();
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> captor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools, times(1)).registerTool(eq("composer_info"), any(), any(), captor.capture());
        executor = captor.getValue();
    }

    @AfterEach
    void tearDown() {
        fileUtilMock.close();
        lookupMock.close();
    }

    @Test
    void registersComposerInfoWithItsInputRecord() {
        assertEquals(ComposerInfoInput.class, executor.getArgClass());
    }

    @Test
    void returnsWhatTheManifestDeclaresAndWhatTheLockInstalled() throws Exception {
        Map<String, Object> result = execute(root.toString());

        assertEquals("ok", result.get("status"));
        assertEquals(root.toFile().getAbsolutePath(), result.get("project"));
        assertEquals("acme/shop", result.get("name"));
        assertEquals("^8.2", result.get("php"));
        assertEquals(true, result.get("lock"));
        assertEquals(Map.of("App\\", List.of("app/")), result.get("psr4"));
        assertEquals(List.of("phpunit"), result.get("vendorBin"));

        List<Map<String, Object>> packages = packages(result);
        assertEquals(List.of("laravel/framework", "phpunit/phpunit"),
                packages.stream().map(entry -> entry.get("name")).toList());
        assertEquals("v10.48.2", packages.get(0).get("installed"));
        assertEquals(false, packages.get(0).get("dev"));
        assertEquals("^10.5", packages.get(1).get("constraint"));
        assertEquals(true, packages.get(1).get("dev"));
    }

    @Test
    void omitsEmptyOptionalSections() throws Exception {
        Files.writeString(root.resolve("composer.json"), "{}");
        Files.delete(root.resolve("composer.lock"));

        Map<String, Object> result = execute(root.toString());

        assertEquals("ok", result.get("status"));
        assertFalse(result.containsKey("name"));
        assertFalse(result.containsKey("php"));
        assertFalse(result.containsKey("psr4"));
        assertEquals(false, result.get("lock"));
        assertTrue(packages(result).isEmpty());
    }

    @Test
    void rejectsAPathThatIsNotADirectory() throws Exception {
        Map<String, Object> result = execute(tempDir.resolve("missing").toString());

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Not a directory"));
    }

    @Test
    void rejectsADirectoryWithoutAComposerManifest() throws Exception {
        Path plain = root.resolve("plain");
        Files.createDirectories(plain);

        Map<String, Object> result = execute(plain.toString());

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("No readable composer.json"));
    }

    @Test
    void rejectsAPathOutsideTheOpenProjects() throws Exception {
        Path outside = tempDir.resolve("outside");
        Files.createDirectories(outside);
        Files.writeString(outside.resolve("composer.json"), "{}");

        Map<String, Object> result = execute(outside.toString());

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Path is outside the open projects"));
    }

    @Test
    void fallsBackToTheOnlyOpenProject() throws Exception {
        Map<String, Object> result = execute(null);

        assertEquals("ok", result.get("status"));
        assertEquals(root.toFile().getAbsolutePath(), result.get("project"));
    }

    @Test
    void asksForPathWhenSeveralProjectsAreOpen() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {project, secondProject});
        when(secondProject.getProjectDirectory()).thenReturn(secondDir);

        Map<String, Object> result = execute(null);

        assertEquals("error", result.get("status"));
        String message = (String) result.get("message");
        assertTrue(message.startsWith("Several projects are open"));
        assertTrue(message.contains(root.toFile().getAbsolutePath()));
    }

    @Test
    void asksForPathWhenNothingIsOpen() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[0]);

        Map<String, Object> result = execute(null);

        assertEquals("error", result.get("status"));
        assertEquals("No project is open; pass path", result.get("message"));
        assertEquals("error", execute("  ").get("status"));
    }

    private Map<String, Object> execute(String path) throws Exception {
        return executor.execute(new ComposerInfoInput(path));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> packages(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("packages");
    }
}
