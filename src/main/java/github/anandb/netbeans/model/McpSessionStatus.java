package github.anandb.netbeans.model;

import java.util.List;

/**
 * The MCP receipt for one new session: the servers the accepted {@code session/new} request
 * carried, plus the facts needed to explain the cases where it carried none.
 *
 * @param sessionId           session the receipt belongs to
 * @param servers             rows in display order, embedded server first
 * @param harnessAcceptsMcp   whether the agent advertises MCP support at all
 * @param rejected            this request was rejected and retried without MCP servers
 * @param disabledForProcess  MCP was disabled for this agent process by an earlier rejection
 * @param postedCount         how many entries the accepted request carried
 */
public record McpSessionStatus(String sessionId, List<McpServerStatus> servers,
        boolean harnessAcceptsMcp, boolean rejected, boolean disabledForProcess, int postedCount) {

    public McpSessionStatus {
        servers = servers == null ? List.of() : List.copyOf(servers);
    }
}
