package github.anandb.netbeans.mcp;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.node.ObjectNode;

import github.anandb.netbeans.mcp.input.PhpTestReportInput;
import github.anandb.netbeans.stereotype.McpToolProvider;
import github.anandb.netbeans.support.JUnitXmlReport;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * MCP tool that turns a PHPUnit JUnit XML report into a compact summary the agent can act on:
 * counts plus each failing test with its assertion message and the first part of its trace.
 *
 * <p>The tool only reads the report. Running PHPUnit stays with {@code run_command}, so no new
 * command-execution surface is added; the description teaches the loop instead.</p>
 */
@McpToolProvider
final class PhpTestReportToolProvider {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    public void registerTools(McpTools mcpTools) {
        ObjectNode schema = ToolSchema.object()
                .str("path", "JUnit XML file written by phpunit --log-junit; relative paths resolve "
                        + "against the open project")
                .integer("limit", "Maximum failing tests returned (1-100)", DEFAULT_LIMIT)
                .require("path")
                .build();

        mcpTools.registerTool(
                "php_test_report",
                ToolDescriptions.get("php_test_report"),
                schema,
                new ToolExecutor<PhpTestReportInput, Map<String, Object>>(PhpTestReportInput.class) {
                    @Override
                    public Map<String, Object> execute(PhpTestReportInput args) {
                        return executeReport(args);
                    }
                });
    }

    private Map<String, Object> executeReport(PhpTestReportInput args) {
        String requested = args == null ? null : args.path();
        if (isBlank(requested)) {
            return ToolResults.required("path");
        }
        File file = resolve(requested.trim());
        if (file == null) {
            return ToolResults.error("No project is open; pass an absolute path: " + requested.trim());
        }
        if (!ProjectPathGuard.isInOpenProject(file.getAbsolutePath())) {
            return ToolResults.error("Path is outside the open projects: " + requested.trim());
        }
        if (!file.isFile()) {
            return ToolResults.error("Not a file: " + requested.trim()
                    + ". Write the report with vendor/bin/phpunit --log-junit <path> first.");
        }
        Optional<JUnitXmlReport.Summary> parsed = JUnitXmlReport.parse(file);
        if (parsed.isEmpty()) {
            return ToolResults.error("Not a readable JUnit XML report: " + requested.trim()
                    + ". Write the report with vendor/bin/phpunit --log-junit <path> first.");
        }
        return toResult(file, parsed.get(), clampLimit(args.limit()));
    }

    /** Absolute path for {@code path}; a relative one is resolved against the open project. */
    private static File resolve(String path) {
        File file = new File(path);
        if (file.isAbsolute()) {
            return file;
        }
        String projectRoot = ProjectPathGuard.firstOpenProjectRoot();
        return projectRoot == null ? null : new File(projectRoot, path);
    }

    private static Map<String, Object> toResult(File file, JUnitXmlReport.Summary summary, int limit) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("file", file.getAbsolutePath());
        result.put("tests", summary.tests());
        result.put("failures", summary.failures());
        result.put("errors", summary.errors());
        result.put("skipped", summary.skipped());
        result.put("time", summary.timeSeconds());

        int failingCount = summary.failing().size();
        result.put("failingCount", failingCount);
        List<Map<String, Object>> failing = new ArrayList<>();
        for (JUnitXmlReport.Failure failure : summary.failing()) {
            if (failing.size() >= limit) {
                result.put("truncated", true);
                break;
            }
            failing.add(toEntry(failure));
        }
        result.put("failing", failing);
        return result;
    }

    private static Map<String, Object> toEntry(JUnitXmlReport.Failure failure) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("kind", failure.kind());
        entry.put("test", failure.test());
        putIfPresent(entry, "type", failure.type());
        putIfPresent(entry, "message", failure.message());
        putIfPresent(entry, "file", failure.file());
        if (failure.line() != null) {
            entry.put("line", failure.line());
        }
        putIfPresent(entry, "trace", failure.trace());
        return entry;
    }

    private static void putIfPresent(Map<String, Object> entry, String key, String value) {
        if (value != null && !value.isEmpty()) {
            entry.put(key, value);
        }
    }

    private static int clampLimit(Integer value) {
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, value));
    }
}
