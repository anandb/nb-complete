package github.anandb.netbeans.ui.session;

import java.util.List;

import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.ui.UIBundle;

import org.openide.util.NbBundle;

/**
 * Renders the MCP receipt as the plain text of one info bubble: a title line, one line per
 * server, and — only when something was actually posted — the footer that says so.
 *
 * <p>Pure and headless-testable. Every fixed word comes from the bundle, and no field of the
 * status can carry a token: {@code McpServerStatus.detail} is built with its query string
 * stripped before it gets here.</p>
 */
final class McpStatusText {

    /** Markdown list marker: the info bubble is rendered as markdown, single newlines collapse. */
    private static final String BULLET = "- ";
    private static final String OK = "✓";
    private static final String ATTENTION = "!";

    private McpStatusText() {
    }

    static String render(McpSessionStatus status) {
        List<McpServerStatus> servers = status.servers();
        if (!status.harnessAcceptsMcp()) {
            return message("INFO_McpHarnessUnsupported");
        }
        if (status.rejected()) {
            String title = servers.isEmpty()
                    ? null : message("INFO_McpTitleSome", 0, servers.size());
            return joinLines(title, rows(servers), message("INFO_McpFooterRejected"));
        }
        if (servers.isEmpty()) {
            return status.disabledForProcess()
                    ? message("INFO_McpDisabledForProcess")
                    : message("INFO_McpNoneAttached");
        }
        String title = allAttached(servers)
                ? message("INFO_McpTitleAll", servers.size())
                : message("INFO_McpTitleSome", attachedCount(servers), servers.size());
        String footer = status.postedCount() > 0 ? message("INFO_McpFooterPosted") : null;
        return joinLines(title, rows(servers), footer);
    }

    private static boolean allAttached(List<McpServerStatus> servers) {
        return servers.stream().allMatch(server -> isGreen(server.state()));
    }

    private static int attachedCount(List<McpServerStatus> servers) {
        return (int) servers.stream().filter(server -> isGreen(server.state())).count();
    }

    private static boolean isGreen(McpServerStatus.State state) {
        return state == McpServerStatus.State.READY || state == McpServerStatus.State.ATTACHED;
    }

    /** Problem rows first, then green ones, so one line of the collapsed body already helps. */
    private static String rows(List<McpServerStatus> servers) {
        StringBuilder text = new StringBuilder();
        for (McpServerStatus server : servers) {
            if (!isGreen(server.state())) {
                appendRow(text, server);
            }
        }
        for (McpServerStatus server : servers) {
            if (isGreen(server.state())) {
                appendRow(text, server);
            }
        }
        return text.toString();
    }

    private static void appendRow(StringBuilder text, McpServerStatus server) {
        if (!text.isEmpty()) {
            text.append('\n');
        }
        text.append(BULLET)
                .append(isGreen(server.state()) ? OK : ATTENTION)
                .append(' ')
                .append(displayName(server))
                .append(" · ")
                .append(stateWord(server.state()));
        String detail = detail(server);
        if (!detail.isEmpty()) {
            text.append(" · ").append(detail);
        }
    }

    private static String displayName(McpServerStatus server) {
        return "nb".equals(server.name()) ? message("INFO_McpServerNb") : server.name();
    }

    private static String stateWord(McpServerStatus.State state) {
        return switch (state) {
            case READY -> message("INFO_McpStateReady");
            case STARTING -> message("INFO_McpStateStarting");
            case OFF -> message("INFO_McpStateOff");
            case FAILED -> message("INFO_McpStateFailed");
            case ATTACHED -> message("INFO_McpStateAttached");
            case NOT_ATTACHED -> message("INFO_McpStateNotAttached");
        };
    }

    private static String detail(McpServerStatus server) {
        if (server.state() == McpServerStatus.State.STARTING) {
            return message("INFO_McpStartingDetail");
        }
        return server.detail();
    }

    /** Joins non-empty parts as markdown blocks, in argument order. */
    private static String joinLines(String... parts) {
        StringBuilder text = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.isEmpty()) {
                if (!text.isEmpty()) {
                    text.append("\n\n");
                }
                text.append(part);
            }
        }
        return text.toString();
    }

    private static String message(String key, Object... args) {
        return NbBundle.getMessage(UIBundle.class, key, args);
    }
}
