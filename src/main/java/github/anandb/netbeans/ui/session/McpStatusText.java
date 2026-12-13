package github.anandb.netbeans.ui.session;

import java.util.ArrayList;
import java.util.List;

import github.anandb.netbeans.model.McpServerStatus;
import github.anandb.netbeans.model.McpSessionStatus;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.assistant.McpCardView;
import github.anandb.netbeans.ui.assistant.McpCardView.Kind;
import github.anandb.netbeans.ui.assistant.McpCardView.Row;

import org.openide.util.NbBundle;

/**
 * Turns the MCP receipt into {@link McpCardView} — the rows the startup card draws — and into the
 * plain markdown of one info bubble for places that cannot draw the card.
 *
 * <p>The view holds a title, the embedded server and any problem rows, one grouped row for
 * accepted extras, and — only when something was actually posted — the footnote that says so.</p>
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

    /** The receipt as plain markdown. */
    static String render(McpSessionStatus status) {
        return markdown(view(status));
    }

    /** The receipt as the rows the startup card draws. */
    static McpCardView view(McpSessionStatus status) {
        List<McpServerStatus> servers = status.servers();
        if (!status.harnessAcceptsMcp()) {
            return McpCardView.note(message("INFO_McpHarnessUnsupported"));
        }
        if (status.rejected()) {
            String title = servers.isEmpty()
                    ? null : message("INFO_McpTitleSome", 0, servers.size());
            List<Row> rows = new ArrayList<>();
            for (McpServerStatus server : servers) {
                rows.add(problemRow(server));
            }
            return new McpCardView(title, rows, message("INFO_McpFooterRejected"));
        }
        if (servers.isEmpty()) {
            return McpCardView.note(status.disabledForProcess()
                    ? message("INFO_McpDisabledForProcess")
                    : message("INFO_McpNoneAttached"));
        }
        String title = allAttached(servers)
                ? message("INFO_McpTitleAll", servers.size())
                : message("INFO_McpTitleSome", attachedCount(servers), servers.size());
        String footer = status.postedCount() > 0 ? message("INFO_McpFooterPosted") : null;
        return new McpCardView(title, acceptedRows(servers), footer);
    }

    private static String markdown(McpCardView view) {
        StringBuilder bullets = new StringBuilder();
        List<String> notes = new ArrayList<>();
        for (Row row : view.rows()) {
            switch (row.kind()) {
                case NOTE -> notes.add(row.text());
                case ATTENTION -> appendBullet(bullets, ATTENTION + " " + row.text());
                case ACCEPTED -> appendBullet(bullets, String.join(", ", row.chips()));
                case READY -> appendBullet(bullets, row.text());
            }
        }
        String title = view.title() == null ? null : "**" + view.title() + "**";
        List<String> parts = new ArrayList<>();
        parts.add(title);
        parts.add(bullets.toString());
        parts.addAll(notes);
        parts.add(view.footer());
        return joinLines(parts.toArray(new String[0]));
    }

    private static void appendBullet(StringBuilder text, String line) {
        startLine(text);
        text.append(BULLET).append(line);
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

    /**
     * Problem rows first, then the embedded server, then one grouped row for accepted
     * extras: the header already states their state, and the model carries no per-extra
     * detail to show.
     */
    private static List<Row> acceptedRows(List<McpServerStatus> servers) {
        List<Row> rows = new ArrayList<>();
        for (McpServerStatus server : servers) {
            if (!isGreen(server.state())) {
                rows.add(problemRow(server));
            }
        }
        for (McpServerStatus server : servers) {
            if (isGreen(server.state()) && isEmbedded(server)) {
                rows.add(Row.of(Kind.READY, stateLine(server)));
            }
        }
        List<String> grouped = new ArrayList<>();
        for (McpServerStatus server : servers) {
            if (isGreen(server.state()) && !isEmbedded(server)) {
                grouped.add(displayName(server));
            }
        }
        if (!grouped.isEmpty()) {
            rows.add(Row.chips(grouped));
        }
        return rows;
    }

    private static boolean isEmbedded(McpServerStatus server) {
        return "nb".equals(server.name());
    }

    private static Row problemRow(McpServerStatus server) {
        return Row.of(Kind.ATTENTION, stateLine(server));
    }

    /** {@code name · state}, plus {@code · detail} when the server has one. */
    private static String stateLine(McpServerStatus server) {
        StringBuilder text = new StringBuilder()
                .append(displayName(server))
                .append(" · ")
                .append(stateWord(server.state()));
        String detail = detail(server);
        if (!detail.isEmpty()) {
            text.append(" · ").append(detail);
        }
        return text.toString();
    }

    private static void startLine(StringBuilder text) {
        if (!text.isEmpty()) {
            text.append('\n');
        }
    }

    private static String displayName(McpServerStatus server) {
        return isEmbedded(server) ? message("INFO_McpServerNb") : server.name();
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
