package github.anandb.netbeans.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;

/** One MCP tool as advertised to clients: its name, description and input schema. */
public record McpToolDefinition(String name, String description, ObjectNode inputSchema) {
}
