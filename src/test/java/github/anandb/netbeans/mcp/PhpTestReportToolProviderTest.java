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
import java.io.OutputStream;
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
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.mcp.input.PhpTestReportInput;
import github.anandb.netbeans.support.JUnitXmlReport;

/**
 * php_test_report reads the JUnit XML PHPUnit writes, so the agent gets counts and the failing
 * assertions instead of hundreds of console lines.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PhpTestReportToolProviderTest {

    @TempDir
    Path tempDir;

    @Mock
    private McpTools mcpTools;

    @Mock
    private ProjectQuery projectQuery;

    @Mock
    private Project project;

    @Mock
    private FileObject projectDir;

    @Mock
    private SessionQuery sessionQuery;

    private MockedStatic<Lookup> lookupMock;
    private MockedStatic<FileUtil> fileUtilMock;
    private ToolExecutor<PhpTestReportInput, Map<String, Object>> executor;
    private Path root;

    @BeforeEach
    void setUp() throws IOException {
        root = tempDir.resolve("shop");
        Files.createDirectories(root.resolve("build"));

        lookupMock = mockStatic(Lookup.class);
        Lookup lookup = mock(Lookup.class);
        lookupMock.when(Lookup::getDefault).thenReturn(lookup);
        when(lookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
        when(lookup.lookup(SessionQuery.class)).thenReturn(sessionQuery);
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {project});
        when(project.getProjectDirectory()).thenReturn(projectDir);

        fileUtilMock = mockStatic(FileUtil.class);
        fileUtilMock.when(() -> FileUtil.toFile(projectDir)).thenReturn(root.toFile());

        PhpTestReportToolProvider provider = new PhpTestReportToolProvider();
        provider.registerTools(mcpTools);
        ArgumentCaptor<ToolExecutor> captor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools, times(1)).registerTool(eq("php_test_report"), any(), any(), captor.capture());
        executor = captor.getValue();
    }

    @AfterEach
    void tearDown() {
        fileUtilMock.close();
        lookupMock.close();
    }

    @Test
    void registersPhpTestReportWithItsInputRecord() {
        assertEquals(PhpTestReportInput.class, executor.getArgClass());
    }

    @Test
    void returnsCountsAndFailuresForAnAbsolutePath() throws Exception {
        Path report = writeReport();

        Map<String, Object> result = execute(report.toString(), null);

        assertEquals("ok", result.get("status"));
        assertEquals(report.toFile().getAbsolutePath(), result.get("file"));
        assertEquals(3, result.get("tests"));
        assertEquals(1, result.get("failures"));
        assertEquals(0, result.get("errors"));
        assertEquals(1, result.get("skipped"));
        assertEquals(1, result.get("failingCount"));
        assertFalse(result.containsKey("truncated"));

        Map<String, Object> failure = failing(result).get(0);
        assertEquals("Tests\\Feature\\HomeTest::testIndex", failure.get("test"));
        assertEquals("Failed asserting that 302 is identical to 200.", failure.get("message"));
        assertEquals("/proj/tests/Feature/HomeTest.php", failure.get("file"));
        assertEquals(23, failure.get("line"));
    }

    @Test
    void resolvesARelativePathAgainstTheSessionDirectory() throws Exception {
        when(sessionQuery.getCurrentSessionDirectory()).thenReturn(root.toFile().getAbsolutePath());
        writeReport();

        Map<String, Object> result = execute("build/junit.xml", null);

        assertEquals("ok", result.get("status"));
        assertEquals(root.resolve("build/junit.xml").toFile().getAbsolutePath(), result.get("file"));
    }

    @Test
    void fallsBackToTheProjectRootWhenTheSessionHasNoDirectory() throws Exception {
        writeReport();

        Map<String, Object> result = execute("build/junit.xml", null);

        assertEquals("ok", result.get("status"));
        assertEquals(root.resolve("build/junit.xml").toFile().getAbsolutePath(), result.get("file"));
    }

    @Test
    void requiresPath() throws Exception {
        Map<String, Object> result = execute("  ", null);

        assertEquals("error", result.get("status"));
        assertEquals("path is required", result.get("message"));
    }

    @Test
    void rejectsAPathOutsideTheOpenProjects() throws Exception {
        Path outside = tempDir.resolve("elsewhere.xml");
        Files.writeString(outside, "<testsuite/>");

        Map<String, Object> result = execute(outside.toString(), null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Path is outside the open projects"));
    }

    @Test
    void rejectsAMissingFileAndExplainsHowToWriteIt() throws Exception {
        Map<String, Object> result = execute("build/junit.xml", null);

        assertEquals("error", result.get("status"));
        String message = (String) result.get("message");
        assertTrue(message.startsWith("Not a file"));
        assertTrue(message.contains("--log-junit"));
    }

    @Test
    void rejectsAReportThatIsNotJUnitXml() throws Exception {
        Path console = root.resolve("build/console.txt");
        Files.writeString(console, "PHPUnit 10.5.20 by Sebastian Bergmann.\n\nOK (3 tests)");

        Map<String, Object> result = execute("build/console.txt", null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Not a readable JUnit XML report"));
    }

    @Test
    void refusesARelativePathWhenSeveralProjectsAreOpen() throws Exception {
        Project second = mock(Project.class);
        FileObject secondDir = mock(FileObject.class);
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] {project, second});
        when(second.getProjectDirectory()).thenReturn(secondDir);

        Map<String, Object> result = execute("build/junit.xml", null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Several projects are open"));
    }

    @Test
    void refusesAReportAboveTheSizeCapWithoutParsingIt() throws Exception {
        Path big = root.resolve("build/huge.xml");
        try (OutputStream out = Files.newOutputStream(big)) {
            byte[] megabyte = new byte[1024 * 1024];
            for (int i = 0; i < JUnitXmlReport.MAX_REPORT_BYTES / (1024 * 1024) + 1; i++) {
                out.write(megabyte);
            }
        }

        Map<String, Object> result = execute("build/huge.xml", null);

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Report is too large"));
    }

    @Test
    void tellsAnIncompleteReportApartFromAForeignFile() throws Exception {
        Path truncated = root.resolve("build/truncated.xml");
        Files.writeString(truncated, "<?xml version=\"1.0\"?>\n<testsuite>\n  <testcase name=\"t\"");

        Map<String, Object> stillWriting = execute("build/truncated.xml", null);
        assertEquals("error", stillWriting.get("status"));
        assertTrue(((String) stillWriting.get("message")).startsWith("Report is not valid XML yet"),
                "an XML prefix that does not parse is an incomplete report, not a foreign file");

        Path console = root.resolve("build/console.txt");
        Files.writeString(console, "PHPUnit 10.5.20 by Sebastian Bergmann.");
        Map<String, Object> foreign = execute("build/console.txt", null);
        assertTrue(((String) foreign.get("message")).startsWith("Not a readable JUnit XML report"));
    }

    @Test
    void limitTruncatesTheFailingList() throws Exception {
        Path report = root.resolve("build/many.xml");
        StringBuilder xml = new StringBuilder("<testsuite>");
        for (int i = 0; i < 5; i++) {
            xml.append("<testcase name=\"t").append(i).append("\" class=\"C\"><failure message=\"m\"/></testcase>");
        }
        xml.append("</testsuite>");
        Files.writeString(report, xml.toString());

        Map<String, Object> result = execute("build/many.xml", 3);

        assertEquals(5, result.get("failingCount"));
        assertEquals(3, failing(result).size());
        assertEquals(true, result.get("truncated"));
    }

    @Test
    void clampsTheLimitIntoRange() throws Exception {
        Path report = writeReport();

        assertEquals(1, failing(execute(report.toString(), 0)).size());
        assertEquals(1, failing(execute(report.toString(), 500)).size());
    }

    private Path writeReport() throws IOException {
        Path report = root.resolve("build/junit.xml");
        Files.writeString(report, """
                <testsuite name="Feature">
                  <testcase name="testIndex" class="Tests\\Feature\\HomeTest"
                            file="/proj/tests/Feature/HomeTest.php" line="23" time="0.2">
                    <failure type="ExpectationFailedException"
                             message="Failed asserting that 302 is identical to 200.">trace</failure>
                  </testcase>
                  <testcase name="testStore" class="Tests\\Feature\\HomeTest" time="0.3"/>
                  <testcase name="testLater" class="Tests\\Feature\\HomeTest">
                    <skipped/>
                  </testcase>
                </testsuite>
                """);
        return report;
    }

    private Map<String, Object> execute(String path, Integer limit) throws Exception {
        return executor.execute(new PhpTestReportInput(path, limit));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> failing(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("failing");
    }
}
