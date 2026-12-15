package github.anandb.netbeans.mcp;

import github.anandb.netbeans.json.Json;

/** One MCP tool as advertised to clients: its name, description and input schema. */
public record McpToolDefinition(String name, String description, Json inputSchema) {
}
