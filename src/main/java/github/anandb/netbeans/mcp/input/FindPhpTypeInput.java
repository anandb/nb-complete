package github.anandb.netbeans.mcp.input;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import github.anandb.netbeans.stereotype.McpToolInput;

/**
 * Input for the {@code find_php_type} MCP tool.
 *
 * @param query       type or function name; camel-case initials by default
 * @param kind        {@code camel} (default), {@code prefix}, {@code exact} or {@code regexp}
 * @param type        {@code all} (default), {@code class}, {@code interface}, {@code trait},
 *                    {@code enum} or {@code function}
 * @param projectPath absolute root of one open project to search; defaults to all open projects
 * @param limit       maximum matches returned (1-200)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@McpToolInput
public record FindPhpTypeInput(String query, String kind, String type, String projectPath, Integer limit) {
}
