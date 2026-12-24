package github.anandb.netbeans.mcp.input;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import github.anandb.netbeans.stereotype.McpToolInput;

/**
 * Input for the {@code show_coverage_report} MCP tool.
 *
 * @param path absolute path to an open project root (or a file inside it); omit to use
 *             the active session's open project or the single open project
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@McpToolInput
public record ShowCoverageReportInput(String path) {
}
