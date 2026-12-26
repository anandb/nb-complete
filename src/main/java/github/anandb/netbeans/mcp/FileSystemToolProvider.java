package github.anandb.netbeans.mcp;

import github.anandb.netbeans.mcp.input.DeleteLinesInput;
import github.anandb.netbeans.mcp.input.InsertInFileInput;
import github.anandb.netbeans.mcp.input.ListDirectoryInput;
import github.anandb.netbeans.mcp.input.ReadFileInput;
import github.anandb.netbeans.mcp.input.ReplaceLinesInput;
import github.anandb.netbeans.mcp.input.RunCommandInput;
import github.anandb.netbeans.mcp.input.SearchProjectInput;
import github.anandb.netbeans.mcp.input.WriteToFileInput;

import github.anandb.netbeans.json.Json;

import github.anandb.netbeans.contract.ProcessControl;
import github.anandb.netbeans.contract.ProjectQuery;
import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.Logger;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.pattern.GlobPattern;
import github.anandb.netbeans.support.FileAccessGuard;
import github.anandb.netbeans.support.PermissionAutoAllow;
import github.anandb.netbeans.support.SecretPaths;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.RunCommandPolicy;
import github.anandb.netbeans.stereotype.McpToolProvider;
import static github.anandb.netbeans.mcp.ProjectPathGuard.outsideProjectError;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.netbeans.api.project.Project;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Registers MCP tools for file system operations: read, write, replace,
 * insert, search, list directory and run command.
 */
@McpToolProvider
public class FileSystemToolProvider {

    private static final Logger LOG = Logger.from(FileSystemToolProvider.class);

    /**
     * Dedicated processor for draining command pipes. One task per stream, so it
     * must not share the shared default processor, which the NetBeans javadoc
     * reserves for sporadic work.
     */
    private static final RequestProcessor CMD_IO_RP =
            new RequestProcessor("run-command-io", 4, true);

    /** Per-stream capture cap; a chatty command must not be able to exhaust the heap. */
    private static final int MAX_CAPTURE_CHARS = 1 << 20;

    /** How long a drain may take to finish once the child is gone. */
    private static final int DRAIN_WAIT_MS = 2000;

    private volatile Supplier<AcpFsPolicy> fsPolicySupplier = PluginSettings::getAcpFsPolicy;
    private volatile BooleanSupplier breakModeSupplier = PermissionAutoAllow::isEnabled;
    private volatile Supplier<ProcessControl> processControlSupplier = FileSystemToolProvider::lookupProcessControl;
    private volatile Supplier<String> sessionIdSupplier = FileSystemToolProvider::lookupCurrentSessionId;

    void setFsPolicySupplier(Supplier<AcpFsPolicy> supplier) {
        this.fsPolicySupplier = supplier != null ? supplier : PluginSettings::getAcpFsPolicy;
    }

    void setBreakModeSupplier(BooleanSupplier supplier) {
        this.breakModeSupplier = supplier != null ? supplier : PermissionAutoAllow::isEnabled;
    }

    void setProcessControlSupplier(Supplier<ProcessControl> supplier) {
        this.processControlSupplier = supplier != null ? supplier : FileSystemToolProvider::lookupProcessControl;
    }

    void setSessionIdSupplier(Supplier<String> supplier) {
        this.sessionIdSupplier = supplier != null ? supplier : FileSystemToolProvider::lookupCurrentSessionId;
    }

    private static ProcessControl lookupProcessControl() {
        return Lookup.getDefault().lookup(ProcessControl.class);
    }

    private static String lookupCurrentSessionId() {
        SessionControl sc = Lookup.getDefault().lookup(SessionControl.class);
        if (sc != null) {
            return sc.getCurrentSessionId();
        }
        SessionQuery sq = Lookup.getDefault().lookup(SessionQuery.class);
        return sq != null ? sq.getCurrentSessionId() : null;
    }

    /**
     * Validates a {@code filePath} argument for tools that operate on an
     * existing file: blank check, open-project containment, existence and
     * file-ness. Returns the error map to send back, or {@code null} when
     * the path is valid.
     */
    private Map<String, Object> validateExistingFile(String filePath) {
        return validateExistingFile(filePath, false);
    }

    /**
     * Validates a path for an existing-file tool, applying the shared
     * file-access policy for a read or a write.
     */
    private Map<String, Object> validateExistingFile(String filePath, boolean write) {
        if (isBlank(filePath)) {
            return ToolResults.required("filePath");
        }
        Map<String, Object> access = checkAccess(filePath, write);
        if (access != null) {
            return access;
        }
        File file = new File(filePath);
        if (!file.exists()) {
            return ToolResults.error("File not found: " + filePath);
        }
        if (!file.isFile()) {
            return ToolResults.error("Not a file: " + filePath);
        }
        return null;
    }

    public void registerTools(McpTools mcpTools) {
        registerReadFile(mcpTools);
        registerWriteToFile(mcpTools);
        registerReplaceLines(mcpTools);
        registerInsertInFile(mcpTools);
        registerDeleteLines(mcpTools);
        registerSearchProject(mcpTools);
        registerListDirectory(mcpTools);
        registerRunCommand(mcpTools);
    }

    private void registerReadFile(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", "Absolute path to file")
                .integer("startLine", "Start line (1-indexed, inclusive)")
                .integer("endLine", "End line (1-indexed, inclusive)")
                .require("filePath")
                .build();

        mcpTools.registerTool(
                "read_file",
                "Read content of a file. Returns file contents as text.",
                schema,
                new ToolExecutor<ReadFileInput, Map<String, Object>>(ReadFileInput.class) {
                    @Override
                    public Map<String, Object> execute(ReadFileInput args) throws Exception {
                        Map<String, Object> err = validateExistingFile(args.filePath());
                        if (err != null) {
                            return err;
                        }
                        File file = new File(args.filePath());
                        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
                        int start = args.startLine() != null ? args.startLine() : 1;
                        int end = args.endLine() != null ? args.endLine() : lines.size();
                        start = Math.max(1, start);
                        end = Math.min(lines.size(), end);
                        StringBuilder sb = new StringBuilder();
                        for (int i = start - 1; i < end; i++) {
                            sb.append(lines.get(i));
                            if (i < end - 1) sb.append("\n");
                        }
                        Map<String, Object> result = new HashMap<>();
                        result.put("status", "ok");
                        result.put("content", sb.toString());
                        result.put("totalLines", lines.size());
                        result.put("linesReturned", end - start + 1);
                        return result;
                    }
                });
    }

    /**
     * Guard shared by every write tool: the policy must allow writes (not
     * read-only), the path must be inside an open project, outside VCS/build
     * metadata, and not look like a credential file.
     *
     * @return the rejection response, or {@code null} when the write may proceed
     */
    private Map<String, Object> validateWritePath(String filePath) {
        if (isBlank(filePath)) {
            return ToolResults.required("filePath");
        }
        return checkAccess(filePath, true);
    }

    /**
     * Applies the shared file-access policy (the same one the ACP fs tools use)
     * to one MCP path access.
     *
     * @return the rejection response, or {@code null} when the access may proceed
     */
    private Map<String, Object> checkAccess(String path, boolean write) {
        AcpFsPolicy policy = fsPolicySupplier.get();
        FileAccessGuard.Denial denial = FileAccessGuard.check(policy, path, write,
                ProjectPathGuard::isInOpenProject);
        return switch (denial) {
            case ALLOWED -> null;
            case SECRET_FILE -> secretFileError(path);
            case PROTECTED_PATH -> protectedWriteError(path);
            case WRITE_DENIED -> writeDeniedError(path);
            case OUTSIDE_PROJECT -> handleOutsideProject(policy, denial, path, write);
        };
    }

    private Map<String, Object> handleOutsideProject(AcpFsPolicy policy, FileAccessGuard.Denial denial,
            String path, boolean write) {
        if (!FileAccessGuard.isEscalatable(policy, denial, write, breakModeSupplier.getAsBoolean())) {
            return outsideProjectError(path);
        }
        if (ProjectPathGuard.firstOpenProjectRoot() == null) {
            return outsideProjectError(path);
        }
        ProcessControl processControl = processControlSupplier.get();
        if (processControl == null) {
            return outsideProjectError(path);
        }
        String sessionId = sessionIdSupplier.get();
        if (isBlank(sessionId)) {
            return outsideProjectError(path);
        }
        if (processControl.consumeFileAccessApproval(sessionId, path, write)) {
            return null;
        }
        processControl.recordFileAccessPending(sessionId, path, write);
        return confirmOutsideProjectError(path);
    }

    private static Map<String, Object> confirmOutsideProjectError(String path) {
        return ToolResults.error("Path is outside the open projects: " + path
                + ". Ask the user for confirmation via session/request_permission and retry within 30 seconds.");
    }

    /** Rejects writes while the file-access policy is read-only. */
    private static Map<String, Object> writeDeniedError(String path) {
        return ToolResults.error("Refusing to write " + path + ": BeanBot's file-access policy is read-only.");
    }

    /** Rejects writes into VCS metadata or Maven wrapper configuration. */
    private static Map<String, Object> protectedWriteError(String path) {
        return ToolResults.error("Refusing to modify " + path + ": .git, .hg and .mvn directories are protected.");
    }

    /** Rejects reads and writes of files that look like credentials. */
    private static Map<String, Object> secretFileError(String path) {
        return ToolResults.error("Refusing to access " + path + ": it looks like a secrets file.");
    }

    private void registerWriteToFile(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", "Absolute path to file")
                .str("content", "Content to write")
                .require("filePath", "content")
                .build();

        mcpTools.registerTool(
                "write_to_file",
                "Write content to a file (creates or overwrites).",
                schema,
                new ToolExecutor<WriteToFileInput, Map<String, Object>>(WriteToFileInput.class) {
                    @Override
                    public Map<String, Object> execute(WriteToFileInput args) throws Exception {
                        if (isBlank(args.filePath())) {
                            return ToolResults.required("filePath");
                        }
                        if (args.content() == null) {
                            return ToolResults.required("content");
                        }
                        Map<String, Object> pathGuard = validateWritePath(args.filePath());
                        if (pathGuard != null) {
                            return pathGuard;
                        }
                        File file = new File(args.filePath());
                        File parent = file.getParentFile();
                        if (parent != null && !parent.exists()) {
                            parent.mkdirs();
                        }
                        Files.writeString(file.toPath(), args.content(), StandardCharsets.UTF_8);
                        return Map.of("status", "ok", "bytesWritten", args.content().length());
                    }
                });
    }

    /** Blank-path plus write-guard check shared by the write tools; null when the path may be written. */
    private Map<String, Object> guardWritablePath(String filePath) {
        if (isBlank(filePath)) {
            return ToolResults.required("filePath");
        }
        return validateWritePath(filePath);
    }

    /** Writes lines back joined with {@code \n}. */
    private void writeJoinedLines(File file, List<String> lines) throws IOException {
        Files.writeString(file.toPath(), String.join("\n", lines), StandardCharsets.UTF_8);
    }

    /** Replaces the 1-indexed inclusive range {@code [start, end]} with {@code replacement}. */
    private static void replaceLineRange(List<String> lines, int start, int end, String[] replacement) {
        lines.subList(start - 1, end).clear();
        lines.addAll(start - 1, Arrays.asList(replacement));
    }

    /** Inserts {@code insertion} at the 1-indexed {@code line} (before the current line there). */
    private static void insertLines(List<String> lines, int line, String[] insertion) {
        lines.addAll(line - 1, Arrays.asList(insertion));
    }

    /**
     * Validates the file path and reads all lines. Returns {@code null} when
     * {@code filePath} is blank; throws an {@link IOException} when the file
     * does not exist.
     */
    private List<String> readLinesFromPath(String filePath) throws IOException {
        if (isBlank(filePath)) {
            return null;
        }
        File file = new File(filePath);
        if (!file.exists()) {
            throw new IOException("File not found: " + filePath);
        }
        return new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }

    private void registerReplaceLines(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", "Absolute path to file")
                .integer("startLine", "Start line to replace (1-indexed, inclusive)")
                .integer("endLine", "End line to replace (1-indexed, inclusive)")
                .str("content", "Replacement content for lines startLine-endLine")
                .require("filePath", "startLine", "endLine", "content")
                .build();

        mcpTools.registerTool(
                "replace_lines",
                "Replace specific lines in a file with new content.",
                schema,
                new ToolExecutor<ReplaceLinesInput, Map<String, Object>>(ReplaceLinesInput.class) {
                    @Override
                    public Map<String, Object> execute(ReplaceLinesInput args) throws Exception {
                        Map<String, Object> pathGuard = guardWritablePath(args.filePath());
                        if (pathGuard != null) {
                            return pathGuard;
                        }
                        List<String> lines = readLinesFromPath(args.filePath());
                        File file = new File(args.filePath());
                        int start = Math.max(1, args.startLine());
                        int end = Math.min(lines.size(), args.endLine());
                        if (start > end) {
                            return ToolResults.error("startLine > endLine");
                        }
                        String[] replacementLines = args.content().split("\n", -1);
                        replaceLineRange(lines, start, end, replacementLines);
                        writeJoinedLines(file, lines);
                        return Map.of("status", "ok", "linesReplaced", end - start + 1);
                    }
                });
    }

    private void registerInsertInFile(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", "Absolute path to file")
                .integer("line", "Line number to insert before")
                .str("content", "Content to insert")
                .require("filePath", "line", "content")
                .build();

        mcpTools.registerTool(
                "insert_in_file",
                "Insert content at a specific line in a file.",
                schema,
                new ToolExecutor<InsertInFileInput, Map<String, Object>>(InsertInFileInput.class) {
                    @Override
                    public Map<String, Object> execute(InsertInFileInput args) throws Exception {
                        Map<String, Object> pathGuard = guardWritablePath(args.filePath());
                        if (pathGuard != null) {
                            return pathGuard;
                        }
                        List<String> lines = readLinesFromPath(args.filePath());
                        File file = new File(args.filePath());
                        int line = Math.max(1, Math.min(lines.size() + 1, args.line()));
                        String[] insertionLines = args.content().split("\n", -1);
                        insertLines(lines, line, insertionLines);
                        writeJoinedLines(file, lines);
                        return Map.of("status", "ok", "linesInserted", insertionLines.length);
                    }
                });
    }

    private void registerDeleteLines(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("filePath", "Absolute path to file")
                .integer("startLine", "Start line to delete (1-indexed, inclusive)")
                .integer("endLine", "End line to delete (1-indexed, inclusive)")
                .require("filePath", "startLine", "endLine")
                .build();

        mcpTools.registerTool(
                "delete_lines",
                "Delete a range of lines from a file (end inclusive). "
                        + "Accepts both \\r\\n and \\n line endings.",
                schema,
                new ToolExecutor<DeleteLinesInput, Map<String, Object>>(DeleteLinesInput.class) {
                    @Override
                    public Map<String, Object> execute(DeleteLinesInput args) throws Exception {
                        Map<String, Object> pathGuard = guardWritablePath(args.filePath());
                        if (pathGuard != null) {
                            return pathGuard;
                        }
                        File file = new File(args.filePath());
                        if (!file.exists()) {
                            return ToolResults.error("File not found: " + args.filePath());
                        }
                        // Read raw bytes to detect original line separator
                        byte[] raw = Files.readAllBytes(file.toPath());
                        String content = new String(raw, StandardCharsets.UTF_8);

                        // Detect line separator: prefer \r\n if present, else \n
                        String separator = content.contains("\r\n") ? "\r\n" : "\n";

                        // Split preserving empty trailing segment when file ends with separator
                        String[] lines = content.split(
                                separator.equals("\r\n") ? "\r\n" : "\n", -1);

                        int start = Math.max(1, args.startLine());
                        int end = Math.min(lines.length, args.endLine());
                        if (start > end) {
                            return ToolResults.error("startLine (" + start + ") > endLine (" + end + ")");
                        }

                        // Build new array excluding the deleted range
                        String[] result = new String[lines.length - (end - start + 1)];
                        System.arraycopy(lines, 0, result, 0, start - 1);
                        System.arraycopy(lines, end, result, start - 1, lines.length - end);

                        Files.writeString(file.toPath(),
                                String.join(separator, result), StandardCharsets.UTF_8);
                        return Map.of("status", "ok", "linesDeleted", end - start + 1);
                    }
                });
    }


    private void registerSearchProject(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("query", "Search pattern (regex supported)")
                .str("filePattern", "Glob filter, e.g. '*.java'")
                .str("directory", "Subdirectory to restrict search")
                .require("query")
                .build();

        mcpTools.registerTool(
                "search_project",
                "Search for a text pattern or regex in project files. Returns matching file paths and line numbers.",
                schema,
                new ToolExecutor<SearchProjectInput, Map<String, Object>>(SearchProjectInput.class) {
                    @Override
                    public Map<String, Object> execute(SearchProjectInput args) throws Exception {
                        if (isBlank(args.query())) {
                            return ToolResults.required("query");
                        }
                        Pattern pattern;
                        try {
                            pattern = Pattern.compile(args.query(), Pattern.CASE_INSENSITIVE);
                        } catch (PatternSyntaxException e) {
                            return ToolResults.error("Invalid regex: " + e.getMessage());
                        }
                        ProjectQuery pq = Lookup.getDefault().lookup(ProjectQuery.class);
                        Project[] projects = pq == null ? new Project[0] : pq.getAllOpenProjects();
                        if (projects.length == 0) {
                            return ToolResults.error("No open projects");
                        }
                        String searchDir = args.directory();
                        String fileGlob = args.filePattern();
                        // Compile the glob once per search and match with a
                        // precompiled Pattern — matchGlob() used String.matches()
                        // per file (recompiles on every call) and left regex
                        // metacharacters unescaped, so a crafted filePattern
                        // could backtrack catastrophically (ReDoS).
                        GlobPattern globPattern = (fileGlob != null && !fileGlob.isEmpty())
                                ? GlobPattern.compile(fileGlob) : null;
                        List<Map<String, Object>> matches = new ArrayList<>();
                        for (Project p : projects) {
                            File projectDirFile = FileUtil.toFile(p.getProjectDirectory());
                            if (projectDirFile == null) continue;
                            Path projectDir = projectDirFile.toPath().normalize();
                            Path searchRoot = searchDir != null ? projectDir.resolve(searchDir).normalize() : projectDir;
                            // Reject traversal escapes (e.g. "../../..") so the
                            // search cannot scan directories outside the project.
                            if (!searchRoot.startsWith(projectDir)) {
                                return ToolResults.error("directory escapes the project root: " + searchDir);
                            }
                            if (!Files.isDirectory(searchRoot)) continue;
                            Files.walkFileTree(searchRoot, new SimpleFileVisitor<>() {
                                @Override
                                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                                    if (SecretPaths.isSecret(file.toString())) {
                                        return FileVisitResult.CONTINUE;
                                    }
                                    if (globPattern != null) {
                                        String fileName = file.getFileName().toString();
                                        if (!globPattern.matches(fileName)) {
                                            return FileVisitResult.CONTINUE;
                                        }
                                    }
                                    try {
                                        List<String> fileLines = Files.readAllLines(file, StandardCharsets.UTF_8);
                                        for (int i = 0; i < fileLines.size(); i++) {
                                            if (pattern.matcher(fileLines.get(i)).find()) {
                                                Map<String, Object> match = new HashMap<>();
                                                match.put("file", file.toString());
                                                match.put("line", i + 1);
                                                match.put("content", fileLines.get(i).trim());
                                                matches.add(match);
                                                if (matches.size() >= 200) {
                                                    return FileVisitResult.TERMINATE;
                                                }
                                            }
                                        }
                                    } catch (IOException e) {
                                        LOG.fine("Error reading file: {0}", e.getMessage());
                                    }
                                    return FileVisitResult.CONTINUE;
                                }
                            });
                            if (matches.size() >= 200) break;
                        }
                        Map<String, Object> result = new HashMap<>();
                        result.put("status", "ok");
                        result.put("matches", matches);
                        result.put("totalMatches", matches.size());
                        return result;
                    }

                });
    }

    private void registerListDirectory(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("dirPath", "Absolute path to directory")
                .bool("recursive", "Whether to list recursively", false)
                .require("dirPath")
                .build();

        mcpTools.registerTool(
                "list_directory",
                "List files and subdirectories in a directory.",
                schema,
                new ToolExecutor<ListDirectoryInput, Map<String, Object>>(ListDirectoryInput.class) {
                    @Override
                    public Map<String, Object> execute(ListDirectoryInput args) throws Exception {
                        if (isBlank(args.dirPath())) {
                            return ToolResults.required("dirPath");
                        }
                        Map<String, Object> access = checkAccess(args.dirPath(), false);
                        if (access != null) {
                            return access;
                        }
                        File dir = new File(args.dirPath());
                        if (!dir.exists()) {
                            return ToolResults.error("Directory not found: " + args.dirPath());
                        }
                        if (!dir.isDirectory()) {
                            return ToolResults.error("Not a directory: " + args.dirPath());
                        }
                        boolean recursive = args.recursive() != null && args.recursive();
                        List<Map<String, Object>> entries = new ArrayList<>();
                        if (recursive) {
                            Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<>() {
                                @Override
                                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                                    Map<String, Object> entry = new HashMap<>();
                                    entry.put("path", file.toString());
                                    entry.put("type", "file");
                                    entry.put("size", attrs.size());
                                    entries.add(entry);
                                    return FileVisitResult.CONTINUE;
                                }

                                @Override
                                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                                    Map<String, Object> entry = new HashMap<>();
                                    entry.put("path", dir.toString());
                                    entry.put("type", "directory");
                                    entries.add(entry);
                                    return FileVisitResult.CONTINUE;
                                }
                            });
                        } else {
                            File[] files = dir.listFiles();
                            if (files != null) {
                                for (File f : files) {
                                    Map<String, Object> entry = new HashMap<>();
                                    entry.put("path", f.getAbsolutePath());
                                    entry.put("type", f.isDirectory() ? "directory" : "file");
                                    entry.put("size", f.length());
                                    entries.add(entry);
                                }
                            }
                        }
                        Map<String, Object> result = new HashMap<>();
                        result.put("status", "ok");
                        result.put("entries", entries);
                        result.put("totalEntries", entries.size());
                        return result;
                    }
                });
    }

    private void registerRunCommand(McpTools mcpTools) {
        Json schema = ToolSchema.object()
                .str("command", "Shell command to execute")
                .str("workingDirectory", "Working directory for the command")
                .integer("timeoutSeconds", "Timeout in seconds", 120)
                .require("command")
                .build();

        mcpTools.registerTool(
                "run_command",
                "Execute a shell command. Returns stdout, stderr, and exit code.",
                schema,
                new ToolExecutor<RunCommandInput, Map<String, Object>>(RunCommandInput.class) {
                    @Override
                    public Map<String, Object> execute(RunCommandInput args) throws Exception {
                        if (isBlank(args.command())) {
                            return ToolResults.required("command");
                        }
                        String workDir = args.workingDirectory();
                        if (isBlank(workDir)) {
                            // Default to current session's working directory
                            SessionQuery sq = Lookup.getDefault().lookup(SessionQuery.class);
                            workDir = sq != null ? sq.getCurrentSessionDirectory() : null;
                        }
                        if (isBlank(workDir)) {
                            return ToolResults.error("No working directory specified and no active session");
                        }
                        // Validate working directory is under project root for security
                        if (!ProjectPathGuard.isInOpenProject(workDir)) {
                            return ProjectPathGuard.outsideProjectError(workDir);
                        }
                        String policyError = RunCommandPolicy.rejection(
                                args.command(), PluginSettings.getRunCommandAllowlist(),
                                PluginSettings.getRunCommandDenylist());
                        if (policyError != null) {
                            return ToolResults.error(policyError);
                        }
                        File dir = new File(workDir);
                        if (!dir.exists() || !dir.isDirectory()) {
                            return ToolResults.error("Invalid working directory: " + workDir);
                        }
                        int timeout = args.timeoutSeconds() != null ? args.timeoutSeconds() : 120;
                        ProcessBuilder pb = new ProcessBuilder("bash", "-c", args.command());
                        pb.directory(dir);
                        // stdout and stderr are drained independently so they can
                        // be reported separately. BOTH pipes must be drained
                        // concurrently: a child that fills one pipe's buffer
                        // blocks until that stream is read, so a sequential
                        // drain can deadlock. Background threads also let
                        // waitFor(timeout) actually enforce the deadline.
                        Process proc = pb.start();
                        Capture out = new Capture();
                        Capture err = new Capture();
                        RequestProcessor.Task outTask =
                                CMD_IO_RP.post(() -> drain(proc.getInputStream(), out));
                        RequestProcessor.Task errTask =
                                CMD_IO_RP.post(() -> drain(proc.getErrorStream(), err));
                        boolean finished = proc.waitFor(timeout, TimeUnit.SECONDS);
                        if (!finished) {
                            // Kill the child and anything it spawned: a grandchild
                            // holding a pipe keeps its reader blocked after the direct
                            // child is gone, which would leak the drain threads.
                            proc.descendants().forEach(ProcessHandle::destroyForcibly);
                            proc.destroyForcibly();
                            awaitDrain(outTask, errTask);
                            Map<String, Object> timedOut = new HashMap<>();
                            timedOut.put("status", "error");
                            timedOut.put("message", "Command timed out after " + timeout + "s");
                            putStreams(timedOut, out, err);
                            return timedOut;
                        }
                        awaitDrain(outTask, errTask);
                        int exitCode = proc.exitValue();
                        Map<String, Object> result = new HashMap<>();
                        result.put("status", "ok");
                        result.put("exitCode", exitCode);
                        putStreams(result, out, err);
                        return result;
                    }
                });
    }

    /** Drains a process stream into {@code sink} on a background thread. */
    private static void drain(InputStream stream, Capture sink) {
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sink.appendLine(line);
            }
        } catch (IOException e) {
            LOG.fine("Error draining command output: {0}", e.getMessage());
        }
    }

    /** Waits for both readers; a pipe held open elsewhere must not hang the call. */
    private static void awaitDrain(RequestProcessor.Task... tasks) {
        for (RequestProcessor.Task task : tasks) {
            try {
                if (!task.waitFinished(DRAIN_WAIT_MS)) {
                    LOG.fine("Command output drain still running after {0}ms", DRAIN_WAIT_MS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Adds stdout/stderr/output, plus a truncation note when a cap was hit. */
    private static void putStreams(Map<String, Object> result, Capture out, Capture err) {
        String stdout = out.text();
        String stderr = err.text();
        result.put("stdout", stdout);
        result.put("stderr", stderr);
        // Merged view kept for callers that only read "output"; stdout comes first,
        // so the original interleaving is not preserved here.
        result.put("output", merge(stdout, stderr));
        if (out.truncated() || err.truncated()) {
            result.put("truncated", Boolean.TRUE);
            result.put("note", "Output truncated at " + MAX_CAPTURE_CHARS + " characters per stream");
        }
    }

    /** One drained stream: bounded text plus whether the cap was reached. */
    private static final class Capture {
        private final StringBuilder text = new StringBuilder();
        private boolean truncated;

        synchronized void appendLine(String line) {
            if (truncated) {
                return;
            }
            int separator = text.length() == 0 ? 0 : 1;
            int room = MAX_CAPTURE_CHARS - text.length() - separator;
            if (room <= 0) {
                truncated = true;
                return;
            }
            if (separator == 1) {
                text.append('\n');
            }
            if (line.length() <= room) {
                text.append(line);
            } else {
                // Keep the prefix rather than dropping the whole line, so a single
                // huge line still yields usable output.
                text.append(line, 0, room);
                truncated = true;
            }
        }

        synchronized String text() {
            return text.toString();
        }

        synchronized boolean truncated() {
            return truncated;
        }
    }

    /** Merged stdout+stderr view kept for backward compatibility. */
    private static String merge(String stdout, String stderr) {
        if (stdout.isEmpty()) return stderr;
        if (stderr.isEmpty()) return stdout;
        return stdout + "\n" + stderr;
    }
}
