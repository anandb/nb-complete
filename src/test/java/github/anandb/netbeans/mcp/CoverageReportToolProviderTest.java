package github.anandb.netbeans.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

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
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.mcp.CoverageReportToolProvider.OpenOutcome;
import github.anandb.netbeans.mcp.input.ShowCoverageReportInput;

/** Tests for the {@code show_coverage_report} MCP tool. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CoverageReportToolProviderTest {

    @TempDir
    Path tempDir;

    @Mock
    private McpTools mcpTools;

    @Mock
    private ProjectQuery projectQuery;

    @Mock
    private SessionQuery sessionQuery;

    @Mock
    private Project projectOne;

    @Mock
    private Project projectTwo;

    private MockedStatic<Lookup> lookupMock;
    private Path dirOne;
    private Path dirTwo;

    @BeforeEach
    void setUp() throws IOException {
        dirOne = Files.createDirectories(tempDir.resolve("alpha"));
        dirTwo = Files.createDirectories(tempDir.resolve("beta"));
        FileObject foOne = FileUtil.toFileObject(FileUtil.normalizeFile(dirOne.toFile()));
        FileObject foTwo = FileUtil.toFileObject(FileUtil.normalizeFile(dirTwo.toFile()));

        when(projectOne.getProjectDirectory()).thenReturn(foOne);
        when(projectTwo.getProjectDirectory()).thenReturn(foTwo);
        when(projectOne.getLookup()).thenReturn(Lookup.EMPTY);
        when(projectTwo.getLookup()).thenReturn(Lookup.EMPTY);

        Lookup defaultLookup = mock(Lookup.class);
        when(defaultLookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
        when(defaultLookup.lookup(SessionQuery.class)).thenReturn(sessionQuery);

        lookupMock = mockStatic(Lookup.class);
        lookupMock.when(Lookup::getDefault).thenReturn(defaultLookup);
    }

    @AfterEach
    void tearDown() {
        if (lookupMock != null) {
            lookupMock.close();
        }
    }

    @SuppressWarnings("unchecked")
    private ToolExecutor<ShowCoverageReportInput, Map<String, Object>> registerWith(
            CoverageReportToolProvider.CoverageReportOpener opener) {
        CoverageReportToolProvider provider = new CoverageReportToolProvider(opener);
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> captor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools).registerTool(eq("show_coverage_report"), any(), any(), captor.capture());
        return captor.getValue();
    }

    @Test
    void descriptionInstructsModelToAskUserAfterCoverageBuild() {
        String description = ToolDescriptions.get("show_coverage_report");
        String lower = description.toLowerCase(Locale.ROOT);
        assertTrue(lower.contains("ask the user"));
        assertTrue(lower.contains("do not call this tool automatically"));
        assertTrue(lower.contains("code coverage"));
        assertTrue(description.contains("Show Report"));
    }

    @Test
    void opensSingleOpenProjectWhenPathOmitted() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {projectOne});
        AtomicReference<Project> opened = new AtomicReference<>();
        ToolExecutor<ShowCoverageReportInput, Map<String, Object>> exec = registerWith(p -> {
            opened.set(p);
            return OpenOutcome.success();
        });

        Map<String, Object> response = exec.execute(new ShowCoverageReportInput(null));

        assertEquals("ok", response.get("status"));
        assertSame(projectOne, opened.get());
        assertEquals("alpha", response.get("project"));
    }

    @Test
    void resolvesActiveSessionProjectWhenMultipleProjectsOpen() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {projectOne, projectTwo});
        when(sessionQuery.getCurrentSessionDirectory()).thenReturn(dirTwo.toString());
        AtomicReference<Project> opened = new AtomicReference<>();
        ToolExecutor<ShowCoverageReportInput, Map<String, Object>> exec = registerWith(p -> {
            opened.set(p);
            return OpenOutcome.success();
        });

        Map<String, Object> response = exec.execute(new ShowCoverageReportInput(""));

        assertEquals("ok", response.get("status"));
        assertSame(projectTwo, opened.get());
    }

    @Test
    void resolvesExplicitPathInsideOpenProjectAndRejectsOutsidePath() throws Exception {
        Path nestedFile = Files.writeString(dirTwo.resolve("Foo.java"), "class Foo {}");
        Path outside = Files.createDirectories(tempDir.resolve("outside"));
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {projectOne, projectTwo});
        AtomicReference<Project> opened = new AtomicReference<>();
        ToolExecutor<ShowCoverageReportInput, Map<String, Object>> exec = registerWith(p -> {
            opened.set(p);
            return OpenOutcome.success();
        });

        Map<String, Object> ok = exec.execute(new ShowCoverageReportInput(nestedFile.toString()));
        assertEquals("ok", ok.get("status"));
        assertSame(projectTwo, opened.get());

        Map<String, Object> err = exec.execute(new ShowCoverageReportInput(outside.toString()));
        assertEquals("error", err.get("status"));
        assertTrue(err.get("message").toString().contains("outside"));
    }

    @Test
    void returnsErrorsForNoProjectsAmbiguousProjectsAndProviderFailures() throws Exception {
        ToolExecutor<ShowCoverageReportInput, Map<String, Object>> exec = registerWith(
                p -> OpenOutcome.error("No coverage provider"));

        // No open projects
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[0]);
        Map<String, Object> none = exec.execute(new ShowCoverageReportInput(null));
        assertEquals("error", none.get("status"));

        // Multiple projects without session directory
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {projectOne, projectTwo});
        when(sessionQuery.getCurrentSessionDirectory()).thenReturn(null);
        Map<String, Object> ambiguous = exec.execute(new ShowCoverageReportInput(null));
        assertEquals("error", ambiguous.get("status"));
        assertTrue(ambiguous.get("message").toString().contains("Several projects"));

        // Missing provider reported as non-fatal error
        Map<String, Object> noProvider = exec.execute(new ShowCoverageReportInput(dirOne.toString()));
        assertEquals("error", noProvider.get("status"));
        assertEquals("No coverage provider", noProvider.get("message"));
    }

    @Test
    void fatalOpenerFailureSetsFatalFlag() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {projectOne});
        ToolExecutor<ShowCoverageReportInput, Map<String, Object>> exec = registerWith(
                p -> OpenOutcome.fatal("boom"));

        Map<String, Object> response = exec.execute(new ShowCoverageReportInput(null));
        assertEquals("error", response.get("status"));
        assertEquals(Boolean.TRUE, response.get("fatal"));
    }

    @Test
    void defaultOpenerReportsCleanErrorWhenCoverageModuleNotInstalled() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {projectOne});
        CoverageReportToolProvider provider = new CoverageReportToolProvider();
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> captor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools).registerTool(eq("show_coverage_report"), any(), any(), captor.capture());

        @SuppressWarnings("unchecked")
        ToolExecutor<ShowCoverageReportInput, Map<String, Object>> exec = captor.getValue();
        Map<String, Object> response = exec.execute(new ShowCoverageReportInput(null));

        assertEquals("error", response.get("status"));
        assertTrue(response.get("message").toString().contains("not installed"));
    }
}
