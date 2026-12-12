package github.anandb.netbeans.mcp;

import github.anandb.netbeans.mcp.input.DeleteLinesInput;
import github.anandb.netbeans.mcp.input.InsertInFileInput;
import github.anandb.netbeans.mcp.input.ListDirectoryInput;
import github.anandb.netbeans.mcp.input.ReadFileInput;
import github.anandb.netbeans.mcp.input.ReplaceLinesInput;
import github.anandb.netbeans.mcp.input.RunCommandInput;
import github.anandb.netbeans.mcp.input.SearchProjectInput;
import github.anandb.netbeans.mcp.input.WriteToFileInput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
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

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.PluginSettings;

/**
 * Tests the {@code FileSystemToolProvider} tool executors: happy paths for
 * read/write/replace/insert/delete/search/list/run, and — most
 * importantly — the ProjectPathGuard containment contract that every
 * path-taking tool must enforce (a rogue MCP client must not reach files
 * outside the open projects).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FileSystemToolProviderTest {

    @TempDir
    Path tempDir;

    @Mock
    private McpTools mcpTools;

    @Mock
    private ProjectQuery projectQuery;

    @Mock
    private SessionQuery sessionQuery;

    @Mock
    private Project project;

    @Mock
    private FileObject projectDir;

    private Lookup mockLookup;
    private MockedStatic<Lookup> lookupMock;
    private MockedStatic<FileUtil> fileUtilMock;
    private FileSystemToolProvider provider;
    private Map<String, ToolExecutor> executors;

    @BeforeEach
    void setUp() throws Exception {
        lookupMock = mockStatic(Lookup.class);
        mockLookup = mock(Lookup.class);
        lookupMock.when(Lookup::getDefault).thenReturn(mockLookup);
        when(mockLookup.lookup(ProjectQuery.class)).thenReturn(projectQuery);
        when(mockLookup.lookup(SessionQuery.class)).thenReturn(sessionQuery);

        fileUtilMock = mockStatic(FileUtil.class);

        provider = new FileSystemToolProvider();
        executors = registerAll();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (lookupMock != null) {
            lookupMock.close();
        }
        if (fileUtilMock != null) {
            fileUtilMock.close();
        }
    }

    private Map<String, ToolExecutor> registerAll() {
        provider.registerTools(mcpTools);
        ArgumentCaptor<String> names = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<ToolExecutor> captor = ArgumentCaptor.forClass(ToolExecutor.class);
        verify(mcpTools, times(8)).registerTool(names.capture(), any(), any(), captor.capture());
        Map<String, ToolExecutor> map = new HashMap<>();
        List<String> nameList = names.getAllValues();
        List<ToolExecutor> execList = captor.getAllValues();
        for (int i = 0; i < nameList.size(); i++) {
            map.put(nameList.get(i), execList.get(i));
        }
        return map;
    }

    private void openProjectAt(File root) {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[] { project });
        when(project.getProjectDirectory()).thenReturn(projectDir);
        fileUtilMock.when(() -> FileUtil.toFile(projectDir)).thenReturn(root);
    }

    private File writeFile(String name, String content) throws Exception {
        File f = tempDir.resolve(name).toFile();
        File parent = f.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);
        return f;
    }

    // ---- read_file ----------------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<ReadFileInput, Map<String, Object>> readFile() {
        return executors.get("read_file");
    }

    @Test
    void readFileReturnsWholeFile() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("a.txt", "one\ntwo\nthree\n");

        Map<String, Object> result = readFile().execute(new ReadFileInput(f.getAbsolutePath(), null, null));

        assertEquals("ok", result.get("status"));
        assertEquals("one\ntwo\nthree", result.get("content"));
        assertEquals(3, result.get("totalLines"));
        assertEquals(3, result.get("linesReturned"));
    }

    @Test
    void readFileHonorsLineWindow() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("a.txt", "1\n2\n3\n4\n5\n");

        Map<String, Object> result = readFile().execute(new ReadFileInput(f.getAbsolutePath(), 2, 4));

        assertEquals("ok", result.get("status"));
        assertEquals("2\n3\n4", result.get("content"));
        assertEquals(5, result.get("totalLines"));
        assertEquals(3, result.get("linesReturned"));
    }

    @Test
    void readFileRejectsBlankPath() throws Exception {
        Map<String, Object> result = readFile().execute(new ReadFileInput("  ", null, null));

        assertEquals("error", result.get("status"));
        assertEquals("filePath is required", result.get("message"));
    }

    @Test
    void readFileRejectsMissingFile() throws Exception {
        openProjectAt(tempDir.toFile());
        String missing = tempDir.resolve("nope.txt").toString();

        Map<String, Object> result = readFile().execute(new ReadFileInput(missing, null, null));

        assertEquals("error", result.get("status"));
        assertEquals("File not found: " + missing, result.get("message"));
    }

    @Test
    void readFileRejectsDirectory() throws Exception {
        openProjectAt(tempDir.toFile());
        String dir = tempDir.toString();

        Map<String, Object> result = readFile().execute(new ReadFileInput(dir, null, null));

        assertEquals("error", result.get("status"));
        assertEquals("Not a file: " + dir, result.get("message"));
    }

    @Test
    void readFileRefusesSecretFiles() throws Exception {
        openProjectAt(tempDir.toFile());
        File env = writeFile(".env", "TOKEN=super-secret\n");

        Map<String, Object> result = readFile().execute(
                new ReadFileInput(env.getAbsolutePath(), null, null));

        assertEquals("error", result.get("status"));
        assertTrue(result.get("message").toString().contains("secrets file"), result.get("message").toString());
    }

    // ---- write_to_file ------------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<WriteToFileInput, Map<String, Object>> writeFileTool() {
        return executors.get("write_to_file");
    }

    @Test
    void writeToFileCreatesFileAndParents() throws Exception {
        openProjectAt(tempDir.toFile());
        String target = tempDir.resolve("sub/dir/b.txt").toString();

        Map<String, Object> result = writeFileTool().execute(new WriteToFileInput(target, "hello\n"));

        assertEquals("ok", result.get("status"));
        assertEquals(6, result.get("bytesWritten"));
        assertEquals("hello\n", Files.readString(Path.of(target), StandardCharsets.UTF_8));
    }

    @Test
    void writeToFileRefusesVcsAndMavenDirectories() throws Exception {
        openProjectAt(tempDir.toFile());
        for (String protectedPath : new String[]{
                tempDir.resolve(".git/hooks/pre-commit").toString(),
                tempDir.resolve(".hg/hgrc").toString(),
                tempDir.resolve(".mvn/jvm.config").toString()}) {
            Map<String, Object> result = writeFileTool().execute(
                    new WriteToFileInput(protectedPath, "#!/bin/sh\n"));

            assertEquals("error", result.get("status"), protectedPath);
            assertTrue(result.get("message").toString().contains("protected"), protectedPath);
            assertFalse(new File(protectedPath).exists(), protectedPath);
        }
    }

    @Test
    void writeToFileRefusesSecretFiles() throws Exception {
        openProjectAt(tempDir.toFile());
        for (String secret : new String[]{".env", "server.pem"}) {
            String target = tempDir.resolve(secret).toString();
            Map<String, Object> result = writeFileTool().execute(new WriteToFileInput(target, "x"));

            assertEquals("error", result.get("status"), secret);
            assertTrue(result.get("message").toString().contains("secrets file"), secret);
            assertFalse(new File(target).exists(), secret);
        }
    }

    @Test
    void writeToFileRejectsBlankPath() throws Exception {
        Map<String, Object> result = writeFileTool().execute(new WriteToFileInput(null, "x"));

        assertEquals("error", result.get("status"));
        assertEquals("filePath is required", result.get("message"));
    }

    @Test
    void writeToFileRejectsNullContent() throws Exception {
        Map<String, Object> result = writeFileTool().execute(new WriteToFileInput("/tmp/x", null));

        assertEquals("error", result.get("status"));
        assertEquals("content is required", result.get("message"));
    }

    // ---- containment matrix: every path tool rejects outside paths ----------

    /** A path outside both the open project and the temp directory, under the build output. */
    private static Path outsidePath(String name) {
        Path path = Path.of("target", "mcp-provider-outside", name).toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return path;
    }

    @Test
    void everyPathToolRejectsPathsOutsideOpenProjects() throws Exception {
        openProjectAt(tempDir.toFile());
        String outside = outsidePath("outside-secret.txt").toString();
        String rejected = "Path is outside the open projects: " + outside;

        assertEquals(rejected,
                readFile().execute(new ReadFileInput(outside, null, null)).get("message"));
        assertEquals(rejected,
                writeFileTool().execute(new WriteToFileInput(outside, "x")).get("message"));
        assertEquals(rejected,
                replaceLines().execute(new ReplaceLinesInput(outside, 1, 1, "x")).get("message"));
        assertEquals(rejected,
                insertInFile().execute(new InsertInFileInput(outside, 1, "x")).get("message"));
        assertEquals(rejected,
                deleteLines().execute(new DeleteLinesInput(outside, 1, 1)).get("message"));
        assertEquals(rejected,
                listDirectory().execute(new ListDirectoryInput(outside, false)).get("message"));
        assertEquals(rejected,
                runCommand().execute(new RunCommandInput("echo hi", outside, 5)).get("message"));

        // The rejected write must not have created the file.
        assertFalse(new File(outside).exists(), "outside write must not create a file");
    }

    @Test
    void readOnlyPolicyDeniesWritesButAllowsProjectReads() throws Exception {
        PluginSettings.setAcpFsPolicy(AcpFsPolicy.READ_ONLY);
        try {
            openProjectAt(tempDir.toFile());
            File existing = writeFile("a.txt", "one\n");
            String target = tempDir.resolve("b.txt").toString();

            assertEquals("ok", readFile()
                    .execute(new ReadFileInput(existing.getAbsolutePath(), null, null)).get("status"));
            Map<String, Object> write = writeFileTool().execute(new WriteToFileInput(target, "x"));
            assertEquals("error", write.get("status"));
            assertTrue(write.get("message").toString().contains("read-only"), write.get("message").toString());
            assertFalse(new File(target).exists(), "a read-only policy must not create the file");
        } finally {
            PluginSettings.setAcpFsPolicy(AcpFsPolicy.DEFAULT);
        }
    }

    @Test
    void readAnyPolicyAllowsExternalReadsButStillConfinesWrites() throws Exception {
        PluginSettings.setAcpFsPolicy(AcpFsPolicy.READ_ANY_WRITE_PROJECT);
        try {
            openProjectAt(tempDir.toFile());
            String outside = outsidePath("outside-read.txt").toString();
            Files.writeString(Path.of(outside), "external\n", StandardCharsets.UTF_8);

            Map<String, Object> read = readFile().execute(new ReadFileInput(outside, null, null));
            assertEquals("ok", read.get("status"));
            assertEquals("external", read.get("content"));

            String target = outsidePath("outside-write.txt").toString();
            Map<String, Object> write = writeFileTool().execute(new WriteToFileInput(target, "x"));
            assertEquals("Path is outside the open projects: " + target, write.get("message"));
            assertFalse(new File(target).exists(), "writes stay confined under every policy");
        } finally {
            PluginSettings.setAcpFsPolicy(AcpFsPolicy.DEFAULT);
        }
    }

    // ---- replace_lines ------------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<ReplaceLinesInput, Map<String, Object>> replaceLines() {
        return executors.get("replace_lines");
    }

    @Test
    void replaceLinesSwapsRange() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("r.txt", "a\nb\nc\n");

        Map<String, Object> result = replaceLines()
                .execute(new ReplaceLinesInput(f.getAbsolutePath(), 2, 2, "B1\nB2"));

        assertEquals("ok", result.get("status"));
        assertEquals(1, result.get("linesReplaced"));
        assertEquals("a\nB1\nB2\nc", Files.readString(f.toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void replaceLinesRejectsInvertedRange() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("r.txt", "a\nb\nc\n");

        Map<String, Object> result = replaceLines()
                .execute(new ReplaceLinesInput(f.getAbsolutePath(), 3, 1, "x"));

        assertEquals("error", result.get("status"));
        assertEquals("startLine > endLine", result.get("message"));
    }

    // ---- insert_in_file -----------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<InsertInFileInput, Map<String, Object>> insertInFile() {
        return executors.get("insert_in_file");
    }

    @Test
    void insertInFileInsertsBeforeLine() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("i.txt", "a\nb\nc\n");

        Map<String, Object> result = insertInFile()
                .execute(new InsertInFileInput(f.getAbsolutePath(), 2, "X\nY"));

        assertEquals("ok", result.get("status"));
        assertEquals(2, result.get("linesInserted"));
        assertEquals("a\nX\nY\nb\nc", Files.readString(f.toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void insertInFileClampsLinePastEofToEnd() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("i.txt", "a\nb\n");

        Map<String, Object> result = insertInFile()
                .execute(new InsertInFileInput(f.getAbsolutePath(), 99, "end"));

        assertEquals("ok", result.get("status"));
        assertEquals("a\nb\nend", Files.readString(f.toPath(), StandardCharsets.UTF_8));
    }

    // ---- delete_lines -------------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<DeleteLinesInput, Map<String, Object>> deleteLines() {
        return executors.get("delete_lines");
    }

    @Test
    void deleteLinesRemovesRange() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("d.txt", "a\nb\nc\nd\n");

        Map<String, Object> result = deleteLines()
                .execute(new DeleteLinesInput(f.getAbsolutePath(), 2, 3));

        assertEquals("ok", result.get("status"));
        assertEquals(2, result.get("linesDeleted"));
        assertEquals("a\nd\n", Files.readString(f.toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void deleteLinesPreservesCrlfSeparators() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("d.txt", "a\r\nb\r\nc\r\n");

        Map<String, Object> result = deleteLines()
                .execute(new DeleteLinesInput(f.getAbsolutePath(), 2, 2));

        assertEquals("ok", result.get("status"));
        assertEquals("a\r\nc\r\n", Files.readString(f.toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void deleteLinesRejectsInvertedRange() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("d.txt", "a\nb\nc\n");

        Map<String, Object> result = deleteLines()
                .execute(new DeleteLinesInput(f.getAbsolutePath(), 3, 1));

        assertEquals("error", result.get("status"));
        assertEquals("startLine (3) > endLine (1)", result.get("message"));
    }

    @Test
    void deleteLinesRejectsMissingFile() throws Exception {
        openProjectAt(tempDir.toFile());
        String missing = tempDir.resolve("nope.txt").toString();

        Map<String, Object> result = deleteLines().execute(new DeleteLinesInput(missing, 1, 1));

        assertEquals("error", result.get("status"));
        assertEquals("File not found: " + missing, result.get("message"));
    }

    // ---- search_project -----------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<SearchProjectInput, Map<String, Object>> searchProject() {
        return executors.get("search_project");
    }

    @Test
    void searchProjectFindsMatchesCaseInsensitive() throws Exception {
        openProjectAt(tempDir.toFile());
        writeFile("src/A.java", "public class A { /* needle here */ }\n");
        writeFile("README.md", "NEEDLE in markdown\n");

        Map<String, Object> result = searchProject().execute(new SearchProjectInput("needle", null, null));

        assertEquals("ok", result.get("status"));
        assertEquals(2, result.get("totalMatches"));
    }

    @Test
    void searchProjectHonorsGlobFilter() throws Exception {
        openProjectAt(tempDir.toFile());
        writeFile("src/A.java", "needle in java\n");
        writeFile("README.md", "needle in markdown\n");

        Map<String, Object> result = searchProject().execute(new SearchProjectInput("needle", "*.java", null));

        assertEquals("ok", result.get("status"));
        assertEquals(1, result.get("totalMatches"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> matches = (List<Map<String, Object>>) result.get("matches");
        assertTrue(matches.get(0).get("file").toString().endsWith("A.java"),
                "glob filter should only match .java files: " + matches);
    }

    @Test
    void searchProjectSkipsSecretFiles() throws Exception {
        openProjectAt(tempDir.toFile());
        writeFile(".env", "needle in secrets\n");
        writeFile("src/A.java", "needle in source\n");

        Map<String, Object> result = searchProject().execute(new SearchProjectInput("needle", null, null));

        assertEquals("ok", result.get("status"));
        assertEquals(1, result.get("totalMatches"), "the .env must not be searched");
    }

    @Test
    void searchProjectRejectsEscapingDirectory() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = searchProject().execute(new SearchProjectInput("x", null, "../../.."));

        assertEquals("error", result.get("status"));
        assertEquals("directory escapes the project root: ../../..", result.get("message"));
    }

    @Test
    void searchProjectRejectsBlankQuery() throws Exception {
        Map<String, Object> result = searchProject().execute(new SearchProjectInput("  ", null, null));

        assertEquals("error", result.get("status"));
        assertEquals("query is required", result.get("message"));
    }

    @Test
    void searchProjectRejectsInvalidRegex() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = searchProject().execute(new SearchProjectInput("[unclosed", null, null));

        assertEquals("error", result.get("status"));
        assertTrue(((String) result.get("message")).startsWith("Invalid regex:"),
                "should report the regex parse error: " + result.get("message"));
    }

    @Test
    void searchProjectReportsNoOpenProjects() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[0]);

        Map<String, Object> result = searchProject().execute(new SearchProjectInput("x", null, null));

        assertEquals("error", result.get("status"));
        assertEquals("No open projects", result.get("message"));
    }

    // ---- list_directory -----------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<ListDirectoryInput, Map<String, Object>> listDirectory() {
        return executors.get("list_directory");
    }

    @Test
    void listDirectoryListsTopLevelEntries() throws Exception {
        openProjectAt(tempDir.toFile());
        writeFile("a.txt", "x");
        assertTrue(tempDir.resolve("sub").toFile().mkdirs());

        Map<String, Object> result = listDirectory()
                .execute(new ListDirectoryInput(tempDir.toString(), false));

        assertEquals("ok", result.get("status"));
        assertEquals(2, result.get("totalEntries"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) result.get("entries");
        Map<String, String> types = new HashMap<>();
        for (Map<String, Object> e : entries) {
            types.put(new File((String) e.get("path")).getName(), (String) e.get("type"));
        }
        assertEquals("file", types.get("a.txt"));
        assertEquals("directory", types.get("sub"));
    }

    @Test
    void listDirectoryRecursesIntoSubdirectories() throws Exception {
        openProjectAt(tempDir.toFile());
        assertTrue(tempDir.resolve("sub/deep").toFile().mkdirs());
        writeFile("sub/deep/n.txt", "x");

        Map<String, Object> result = listDirectory()
                .execute(new ListDirectoryInput(tempDir.toString(), true));

        assertEquals("ok", result.get("status"));
        assertTrue((Integer) result.get("totalEntries") >= 3,
                "recursive listing should include sub and deep: " + result.get("totalEntries"));
    }

    @Test
    void listDirectoryRejectsMissingDirectory() throws Exception {
        openProjectAt(tempDir.toFile());
        String missing = tempDir.resolve("nope").toString();

        Map<String, Object> result = listDirectory().execute(new ListDirectoryInput(missing, false));

        assertEquals("error", result.get("status"));
        assertEquals("Directory not found: " + missing, result.get("message"));
    }

    @Test
    void listDirectoryRejectsFilePath() throws Exception {
        openProjectAt(tempDir.toFile());
        File f = writeFile("f.txt", "x");

        Map<String, Object> result = listDirectory()
                .execute(new ListDirectoryInput(f.getAbsolutePath(), false));

        assertEquals("error", result.get("status"));
        assertEquals("Not a directory: " + f.getAbsolutePath(), result.get("message"));
    }

    @Test
    void listDirectoryRejectsBlankPath() throws Exception {
        Map<String, Object> result = listDirectory().execute(new ListDirectoryInput(null, false));

        assertEquals("error", result.get("status"));
        assertEquals("dirPath is required", result.get("message"));
    }

    // ---- run_command --------------------------------------------------------

    @SuppressWarnings("unchecked")
    private ToolExecutor<RunCommandInput, Map<String, Object>> runCommand() {
        return executors.get("run_command");
    }

    @Test
    void runCommandRunsInExplicitWorkingDirectory() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("echo hi", tempDir.toString(), 30));

        assertEquals("ok", result.get("status"));
        assertEquals(0, result.get("exitCode"));
        assertEquals("hi", result.get("output"));
    }

    @Test
    void runCommandDefaultsToSessionDirectory() throws Exception {
        openProjectAt(tempDir.toFile());
        when(sessionQuery.getCurrentSessionDirectory()).thenReturn(tempDir.toString());

        Map<String, Object> result = runCommand().execute(new RunCommandInput("pwd", null, 30));

        assertEquals("ok", result.get("status"));
        assertEquals(tempDir.toFile().getCanonicalPath(),
                ((String) result.get("output")).trim());
    }

    @Test
    void runCommandHonoursTheAllowAndDenyLists() throws Exception {
        openProjectAt(tempDir.toFile());
        PluginSettings.setRunCommandAllowlist("echo");
        try {
            Map<String, Object> allowed = runCommand()
                    .execute(new RunCommandInput("echo hi", tempDir.toString(), 30));
            assertEquals("ok", allowed.get("status"));
            assertTrue(allowed.get("stdout").toString().contains("hi"));

            Map<String, Object> blocked = runCommand()
                    .execute(new RunCommandInput("rm -rf build", tempDir.toString(), 30));
            assertEquals("error", blocked.get("status"));
            assertTrue(blocked.get("message").toString().contains("not allowlisted"));

            Map<String, Object> chained = runCommand()
                    .execute(new RunCommandInput("echo hi && rm -rf build", tempDir.toString(), 30));
            assertEquals("error", chained.get("status"));
            assertTrue(chained.get("message").toString().contains("Shell operators"));
        } finally {
            PluginSettings.setRunCommandAllowlist("");
        }
    }

    @Test
    void runCommandHonoursTheDenyList() throws Exception {
        openProjectAt(tempDir.toFile());
        PluginSettings.setRunCommandDenylist("rm");
        try {
            Map<String, Object> blocked = runCommand()
                    .execute(new RunCommandInput("rm -rf build", tempDir.toString(), 30));
            assertEquals("error", blocked.get("status"));
            assertTrue(blocked.get("message").toString().contains("denied"));
        } finally {
            PluginSettings.setRunCommandDenylist("");
        }
    }

    @Test
    void runCommandRejectsOutsideWorkingDirectory() throws Exception {
        openProjectAt(tempDir.toFile());
        String outside = tempDir.resolveSibling("elsewhere").toString();

        Map<String, Object> result = runCommand().execute(new RunCommandInput("echo hi", outside, 30));

        assertEquals("error", result.get("status"));
        assertEquals("Path is outside the open projects: " + outside, result.get("message"));
    }

    @Test
    void runCommandRejectsBlankCommand() throws Exception {
        Map<String, Object> result = runCommand().execute(new RunCommandInput("  ", null, 30));

        assertEquals("error", result.get("status"));
        assertEquals("command is required", result.get("message"));
    }

    @Test
    void runCommandReportsMissingWorkingDirectory() throws Exception {
        openProjectAt(tempDir.toFile());
        when(sessionQuery.getCurrentSessionDirectory()).thenReturn(null);

        Map<String, Object> result = runCommand().execute(new RunCommandInput("echo hi", null, 30));

        assertEquals("error", result.get("status"));
        assertEquals("No working directory specified and no active session", result.get("message"));
    }

    @Test
    void runCommandTimesOut() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("sleep 5", tempDir.toString(), 1));

        assertEquals("error", result.get("status"));
        assertEquals("Command timed out after 1s", result.get("message"));
    }

    @Test
    void runCommandTimeoutKeepsPartialOutput() throws Exception {
        // A hanging command still has diagnostics worth reporting.
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("echo started; echo warning >&2; sleep 30",
                        tempDir.toString(), 1));

        assertEquals("error", result.get("status"));
        assertEquals("started", result.get("stdout"),
                "stdout produced before the timeout must be reported");
        assertEquals("warning", result.get("stderr"),
                "stderr produced before the timeout must be reported");
    }

    @Test
    void runCommandCapsCapturedOutput() throws Exception {
        // ~2 MB of output; the capture cap must hold without blocking the drain.
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("seq 1 300000", tempDir.toString(), 60));

        assertEquals("ok", result.get("status"));
        String stdout = (String) result.get("stdout");
        assertTrue(stdout.length() <= 1_048_576, "stdout must stop at the capture cap");
        assertFalse(stdout.isEmpty(), "the prefix of the output is kept");
        assertEquals(Boolean.TRUE, result.get("truncated"));
        assertNotNull(result.get("note"));
        assertEquals(0, result.get("exitCode"));
    }

    @Test
    void runCommandReturnsStdoutAndStderrSeparately() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("echo out; echo err >&2", tempDir.toString(), 30));

        assertEquals("ok", result.get("status"));
        assertEquals("out", result.get("stdout"));
        assertEquals("err", result.get("stderr"));
        assertEquals("out\nerr", result.get("output"), "output keeps the merged view");
    }

    @Test
    void runCommandCapturesStderrOnly() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("echo oops >&2", tempDir.toString(), 30));

        assertEquals("ok", result.get("status"));
        assertEquals("", result.get("stdout"));
        assertEquals("oops", result.get("stderr"));
        assertEquals("oops", result.get("output"));
    }

    @Test
    void runCommandReportsNonZeroExitCodeWithStderr() throws Exception {
        openProjectAt(tempDir.toFile());

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput("echo bad >&2; exit 3", tempDir.toString(), 30));

        assertEquals("ok", result.get("status"));
        assertEquals(3, result.get("exitCode"));
        assertEquals("bad", result.get("stderr"));
    }

    @Test
    void runCommandDrainsBothPipesConcurrently() throws Exception {
        // >64KB on each stream: a sequential drain would deadlock once the
        // child fills the pipe buffer of the stream not currently being read.
        openProjectAt(tempDir.toFile());
        String command = "head -c 100000 /dev/zero | tr '\\0' 'o'; "
                + "head -c 100000 /dev/zero | tr '\\0' 'e' >&2";

        Map<String, Object> result = runCommand()
                .execute(new RunCommandInput(command, tempDir.toString(), 60));

        assertEquals("ok", result.get("status"));
        assertEquals(100000, ((String) result.get("stdout")).length());
        assertEquals(100000, ((String) result.get("stderr")).length());
    }

    // ---- guard: no open projects --------------------------------------------

    @Test
    void tempFilesAreReadableWithoutAnOpenProject() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[0]);
        Path temp = Files.createTempFile("beanbot-mcp-", ".txt");
        try {
            Files.writeString(temp, "scratch");
            Map<String, Object> read = readFile()
                    .execute(new ReadFileInput(temp.toString(), null, null));
            assertEquals("ok", read.get("status"));
            assertEquals("scratch", read.get("content"));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Test
    void fileToolsRejectWhenNoProjectsAreOpen() throws Exception {
        when(projectQuery.getAllOpenProjects()).thenReturn(new Project[0]);
        String outside = outsidePath("no-project.txt").toString();
        String rejected = "Path is outside the open projects: " + outside;

        // With zero open projects every containment check fails, so even a
        // path that happens to exist on disk must be refused.
        assertEquals(rejected,
                readFile().execute(new ReadFileInput(outside, null, null)).get("message"));
        verify(sessionQuery, never()).getCurrentSessionDirectory();
    }

    // ---- file-access escalation via ProcessControl --------------------------

    @Test
    void allowRegularEscalatesExternalReadAndListViaProcessControl() throws Exception {
        openProjectAt(tempDir.toFile());
        ProcessControl processControl = mock(ProcessControl.class);
        SessionControl sessionControl = mock(SessionControl.class);
        when(mockLookup.lookup(ProcessControl.class)).thenReturn(processControl);
        when(mockLookup.lookup(SessionControl.class)).thenReturn(sessionControl);
        when(sessionControl.getCurrentSessionId()).thenReturn("sess-mcp");
        provider.setFsPolicySupplier(() -> AcpFsPolicy.ALLOW);
        provider.setBreakModeSupplier(() -> false);

        Path outsideFile = outsidePath("mcp-fa1.txt");
        Files.writeString(outsideFile, "from-outside\n", StandardCharsets.UTF_8);
        String path = outsideFile.toString();

        // First call: no approval yet -> records pending and asks for confirmation.
        when(processControl.consumeFileAccessApproval("sess-mcp", path, false)).thenReturn(false);
        Map<String, Object> denied = readFile().execute(new ReadFileInput(path, null, null));
        assertEquals("error", denied.get("status"));
        assertTrue(denied.get("message").toString().contains("session/request_permission"),
                denied.get("message").toString());
        verify(processControl).recordFileAccessPending("sess-mcp", path, false);

        // Retry after approval -> succeeds.
        when(processControl.consumeFileAccessApproval("sess-mcp", path, false)).thenReturn(true);
        Map<String, Object> ok = readFile().execute(new ReadFileInput(path, null, null));
        assertEquals("ok", ok.get("status"));
        assertEquals("from-outside", ok.get("content"));

        // list_directory on outside directory uses the same read escalation path.
        String outsideDir = outsideFile.getParent().toString();
        when(processControl.consumeFileAccessApproval("sess-mcp", outsideDir, false)).thenReturn(false);
        Map<String, Object> listDenied = listDirectory().execute(new ListDirectoryInput(outsideDir, false));
        assertTrue(listDenied.get("message").toString().contains("session/request_permission"));
        verify(processControl).recordFileAccessPending("sess-mcp", outsideDir, false);
        when(processControl.consumeFileAccessApproval("sess-mcp", outsideDir, false)).thenReturn(true);
        Map<String, Object> listOk = listDirectory().execute(new ListDirectoryInput(outsideDir, false));
        assertEquals("ok", listOk.get("status"));

        // External write under ALLOW is never escalatable.
        String writeTarget = outsidePath("mcp-fa2-write.txt").toString();
        Map<String, Object> writeDenied = writeFileTool().execute(new WriteToFileInput(writeTarget, "x"));
        assertEquals("Path is outside the open projects: " + writeTarget, writeDenied.get("message"));
        verify(processControl, never()).consumeFileAccessApproval("sess-mcp", writeTarget, true);
        verify(processControl, never()).recordFileAccessPending("sess-mcp", writeTarget, true);
    }

    @Test
    void readOnlyRegularEscalatesExternalReadAndBlocksWrites() throws Exception {
        openProjectAt(tempDir.toFile());
        ProcessControl processControl = mock(ProcessControl.class);
        provider.setProcessControlSupplier(() -> processControl);
        provider.setSessionIdSupplier(() -> "sess-ro");
        provider.setFsPolicySupplier(() -> AcpFsPolicy.READ_ONLY);
        provider.setBreakModeSupplier(() -> false);

        Path outsideFile = outsidePath("mcp-fa3.txt");
        Files.writeString(outsideFile, "ro-content\n", StandardCharsets.UTF_8);
        String path = outsideFile.toString();

        Map<String, Object> write = writeFileTool().execute(new WriteToFileInput(path, "x"));
        assertTrue(write.get("message").toString().contains("read-only"));
        verify(processControl, never()).recordFileAccessPending("sess-ro", path, true);

        when(processControl.consumeFileAccessApproval("sess-ro", path, false)).thenReturn(false);
        Map<String, Object> readFirst = readFile().execute(new ReadFileInput(path, null, null));
        assertTrue(readFirst.get("message").toString().contains("session/request_permission"));
        verify(processControl).recordFileAccessPending("sess-ro", path, false);

        when(processControl.consumeFileAccessApproval("sess-ro", path, false)).thenReturn(true);
        Map<String, Object> readRetry = readFile().execute(new ReadFileInput(path, null, null));
        assertEquals("ok", readRetry.get("status"));
        assertEquals("ro-content", readRetry.get("content"));
    }

    @Test
    void readAnyWriteProjectRegularEscalatesExternalWrite() throws Exception {
        openProjectAt(tempDir.toFile());
        ProcessControl processControl = mock(ProcessControl.class);
        when(sessionQuery.getCurrentSessionId()).thenReturn("sess-query");
        when(mockLookup.lookup(ProcessControl.class)).thenReturn(processControl);
        provider.setFsPolicySupplier(() -> AcpFsPolicy.READ_ANY_WRITE_PROJECT);
        provider.setBreakModeSupplier(() -> false);

        Path outsideTarget = outsidePath("mcp-fa4-write.txt");
        Files.deleteIfExists(outsideTarget);
        String path = outsideTarget.toString();
        try {
            when(processControl.consumeFileAccessApproval("sess-query", path, true)).thenReturn(false);
            Map<String, Object> denied = writeFileTool().execute(new WriteToFileInput(path, "ok"));
            assertTrue(denied.get("message").toString().contains("session/request_permission"));
            verify(processControl).recordFileAccessPending("sess-query", path, true);
            assertFalse(Files.exists(outsideTarget));

            when(processControl.consumeFileAccessApproval("sess-query", path, true)).thenReturn(true);
            Map<String, Object> ok = writeFileTool().execute(new WriteToFileInput(path, "ok"));
            assertEquals("ok", ok.get("status"));
            assertEquals("ok", Files.readString(outsideTarget, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(outsideTarget);
        }
    }

    @Test
    void breakModeAndHardDenialsNeverEscalateInMcp() throws Exception {
        openProjectAt(tempDir.toFile());
        ProcessControl processControl = mock(ProcessControl.class);
        provider.setProcessControlSupplier(() -> processControl);
        provider.setSessionIdSupplier(() -> "sess-break");
        provider.setBreakModeSupplier(() -> true);

        Path outsideFile = outsidePath("mcp-fa6.txt");
        Files.writeString(outsideFile, "hi\n", StandardCharsets.UTF_8);

        // Break mode: zero escalation under ALLOW and READ_ANY_WRITE_PROJECT.
        provider.setFsPolicySupplier(() -> AcpFsPolicy.ALLOW);
        Map<String, Object> breakRead = readFile().execute(new ReadFileInput(outsideFile.toString(), null, null));
        assertEquals("Path is outside the open projects: " + outsideFile, breakRead.get("message"));

        provider.setFsPolicySupplier(() -> AcpFsPolicy.READ_ANY_WRITE_PROJECT);
        String outsideWrite = outsidePath("mcp-fa6-write.txt").toString();
        Map<String, Object> breakWrite = writeFileTool().execute(new WriteToFileInput(outsideWrite, "x"));
        assertEquals("Path is outside the open projects: " + outsideWrite, breakWrite.get("message"));

        // Hard denials in Regular mode never escalate.
        provider.setBreakModeSupplier(() -> false);
        String secret = outsidePath(".env").toString();
        Map<String, Object> secretRes = readFile().execute(new ReadFileInput(secret, null, null));
        assertTrue(secretRes.get("message").toString().contains("secrets file"));

        String protectedPath = outsidePath(".git/hooks/pre-commit").toString();
        Map<String, Object> protRes = writeFileTool().execute(new WriteToFileInput(protectedPath, "x"));
        assertTrue(protRes.get("message").toString().contains("protected"));

        // Blank/missing active session fails closed without calling ProcessControl.
        provider.setFsPolicySupplier(() -> AcpFsPolicy.ALLOW);
        provider.setSessionIdSupplier(() -> null);
        Map<String, Object> noSess = readFile().execute(new ReadFileInput(outsideFile.toString(), null, null));
        assertEquals("Path is outside the open projects: " + outsideFile, noSess.get("message"));

        verify(processControl, never()).consumeFileAccessApproval(any(), any(), anyBoolean());
        verify(processControl, never()).recordFileAccessPending(any(), any(), anyBoolean());
    }
}
