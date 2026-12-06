package github.anandb.netbeans.ui.session;

import java.util.ArrayList;
import java.util.List;

import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.ui.UIBundle;

import org.openide.util.NbBundle;

/**
 * Renders the MCP receipt as the plain text of one info bubble: a title line, the embedded
 * server and any problem rows, one grouped row for accepted extras, and — only when something
 * was actually posted — the footer that says so.
 *
 * <p>Pure and headless-testable. Every fixed word comes from the bundle, and no field of the
 * status can carry a token: {@code McpServerStatus.detail} is built with its query string
 * stripped before it gets here.</p>
 */
final class McpStatusText {

    /** Markdown list marker: the info bubble is rendered as markdown, single newlines collapse. */
    private static final String BULLET = "- ";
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
            return joinLines(title, rejectedRows(servers), message("INFO_McpFooterRejected"));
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
        return joinLines(title, acceptedRows(servers), footer);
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

    /** Every configured server on its own row: the rejected receipt must name what was dropped. */
    private static String rejectedRows(List<McpServerStatus> servers) {
        StringBuilder text = new StringBuilder();
        for (McpServerStatus server : servers) {
            appendProblem(text, server);
        }
        return text.toString();
    }

    /**
     * Problem rows first, then the embedded server, then one grouped row for green extras:
     * the header already states their state, so repeating it per server adds nothing.
     */
    private static String acceptedRows(List<McpServerStatus> servers) {
        StringBuilder text = new StringBuilder();
        for (McpServerStatus server : servers) {
            if (!isGreen(server.state())) {
                appendProblem(text, server);
            }
        }
        for (McpServerStatus server : servers) {
            if (isGreen(server.state()) && carriesFacts(server)) {
                appendOnline(text, server);
            }
        }
        List<String> grouped = new ArrayList<>();
        for (McpServerStatus server : servers) {
            if (isGreen(server.state()) && !carriesFacts(server)) {
                grouped.add(displayName(server));
            }
        }
        if (!grouped.isEmpty()) {
            startLine(text);
            text.append(BULLET).append(String.join(", ", grouped));
        }
        return text.toString();
    }

    /** The embedded server always keeps its own row; a green extra does only with a detail. */
    private static boolean carriesFacts(McpServerStatus server) {
        return "nb".equals(server.name()) || !detail(server).isEmpty();
    }

    private static void appendProblem(StringBuilder text, McpServerStatus server) {
        startLine(text);
        text.append(BULLET)
                .append(ATTENTION)
                .append(' ')
                .append(displayName(server))
                .append(" · ")
                .append(stateWord(server.state()));
        String detail = detail(server);
        if (!detail.isEmpty()) {
            text.append(" · ").append(detail);
        }
    }

    /** A green server with facts of its own: no check mark, the state word carries it. */
    private static void appendOnline(StringBuilder text, McpServerStatus server) {
        startLine(text);
        text.append(BULLET)
                .append(displayName(server))
                .append(" · ")
                .append(stateWord(server.state()));
        String detail = detail(server);
        if (!detail.isEmpty()) {
            text.append(" · ").append(detail);
        }
    }

    private static void startLine(StringBuilder text) {
        if (!text.isEmpty()) {
            text.append('\n');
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
