package github.anandb.netbeans.manager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.McpSessionStatus;

/**
 * Turns the facts available right after {@code session/new} into the MCP receipt the chat
 * renders. Pure: no Lookup, no I/O, no Swing, so every row rule is unit-testable.
 *
 * <p>Rows come from the <em>accepted</em> request. The configured list is consulted only for
 * the rejected case, where the accepted request carried nothing and the user still needs to
 * recognise what was dropped.</p>
 */
final class McpSessionStatusBuilder {

    private McpSessionStatusBuilder() {
    }

    /**
     * @param accepted           the servers the accepted {@code session/new} carried
     * @param embedded           state of the embedded server
     * @param configuredExtras   the user's extra servers, names and transports only
     * @param harnessAcceptsMcp  whether the agent advertises MCP support
     * @param rejected           this request was rejected and retried without servers
     * @param disabledForProcess MCP is latched off after an earlier rejection
     * @param embeddedEnabled    the internal-server preference is on
     */
    static McpSessionStatus build(String sessionId, List<Map<String, Object>> accepted,
            McpServerStatus embedded, List<Map<String, Object>> configuredExtras,
            boolean harnessAcceptsMcp, boolean rejected, boolean disabledForProcess,
            boolean embeddedEnabled) {
        List<Map<String, Object>> acceptedSafe = accepted == null ? List.of() : accepted;
        List<Map<String, Object>> extrasSafe = configuredExtras == null ? List.of() : configuredExtras;

        if (rejected) {
            List<McpServerStatus> rows = new ArrayList<>();
            if (embeddedEnabled && embedded != null) {
                rows.add(notAttached(embedded));
            }
            for (Map<String, Object> extra : extrasSafe) {
                rows.add(notAttached(rowFor(extra)));
            }
            return new McpSessionStatus(sessionId, rows, harnessAcceptsMcp, true, disabledForProcess, 0);
        }

        List<McpServerStatus> rows = new ArrayList<>();
        boolean embeddedAccepted = false;
        for (Map<String, Object> entry : acceptedSafe) {
            McpServerStatus row = rowFor(entry);
            if ("nb".equals(row.name())) {
                embeddedAccepted = true;
                // Surface the embedded server's own state: it may have failed to start
                // or still be binding, and a generic ATTACHED row would hide that.
                rows.add(embedded != null ? embedded : row);
            } else {
                rows.add(new McpServerStatus(row.name(), row.transport(),
                        McpServerStatus.State.ATTACHED, ""));
            }
        }
        if (!embeddedAccepted && embedded != null) {
            boolean needsAttention = embeddedEnabled && embedded.state() != McpServerStatus.State.READY;
            boolean explainMissing = !embeddedEnabled && !rows.isEmpty();
            if (needsAttention || explainMissing) {
                rows.add(0, embedded);
            }
        }
        return new McpSessionStatus(sessionId, rows, harnessAcceptsMcp, false, disabledForProcess,
                acceptedSafe.size());
    }

    private static McpServerStatus notAttached(McpServerStatus row) {
        // Keep the detail: an embedded FAILED row explains the empty receipt,
        // and extras carry no detail anyway.
        return new McpServerStatus(row.name(), row.transport(), McpServerStatus.State.NOT_ATTACHED,
                row.detail());
    }

    private static McpServerStatus rowFor(Map<String, Object> entry) {
        Object name = entry == null ? null : entry.get("name");
        Object type = entry == null ? null : entry.get("type");
        String nameText = name == null ? "" : name.toString().strip();
        String typeText = type == null ? "" : type.toString().strip();
        return new McpServerStatus(
                nameText.isEmpty() ? "(unnamed server)" : nameText,
                typeText.isEmpty() ? "stdio" : typeText,
                McpServerStatus.State.ATTACHED,
                "");
    }
}
