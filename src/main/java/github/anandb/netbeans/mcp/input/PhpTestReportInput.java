package github.anandb.netbeans.mcp.input;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import github.anandb.netbeans.stereotype.McpToolInput;

/**
 * Input for the {@code php_test_report} MCP tool.
 *
 * @param path   the JUnit XML file to read; relative paths resolve against the single open
 *               project
 * @param limit  maximum failures returned (1-100)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@McpToolInput
public record PhpTestReportInput(String path, Integer limit) {
}
