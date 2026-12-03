package github.anandb.netbeans.mcp.input;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import github.anandb.netbeans.stereotype.McpToolInput;

/**
 * Input for the {@code composer_info} MCP tool.
 *
 * @param path absolute project root holding {@code composer.json}; omit when exactly one
 *             project is open
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@McpToolInput
public record ComposerInfoInput(String path) {
}
