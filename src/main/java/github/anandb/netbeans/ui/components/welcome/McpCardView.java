package github.anandb.netbeans.ui.components.welcome;

import java.util.List;

/**
 * What the startup card says about MCP servers: a section title, its rows and a footnote. One
 * view feeds both the card and the plain-text fallback, so the two never disagree.
 *
 * @param title  plain section title, or {@code null} when the view is a single note
 * @param rows   rows in display order
 * @param footer muted footnote, or {@code null}
 */
public record McpCardView(String title, List<Row> rows, String footer) {

    /**
     * How a row is marked.
     * <ul>
     *   <li>{@code READY} — a fact the IDE verified (the embedded server is bound);</li>
     *   <li>{@code ACCEPTED} — carried by the accepted request; connection is not reported;</li>
     *   <li>{@code ATTENTION} — something the user may need to act on;</li>
     *   <li>{@code NOTE} — a one-line statement that stands alone, with no title.</li>
     * </ul>
     */
    public enum Kind { READY, ACCEPTED, ATTENTION, NOTE }

    /**
     * One row.
     *
     * @param kind  its marker
     * @param text  the row text; empty when the row is only chips
     * @param chips short names rendered as wrapping chips; empty for a plain text row
     */
    public record Row(Kind kind, String text, List<String> chips) {
        public Row {
            text = text == null ? "" : text;
            chips = chips == null ? List.of() : List.copyOf(chips);
        }

        public static Row of(Kind kind, String text) {
            return new Row(kind, text, List.of());
        }

        public static Row chips(List<String> names) {
            return new Row(Kind.ACCEPTED, "", names);
        }
    }

    public McpCardView {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }

    /** A view that is one sentence and nothing else. */
    public static McpCardView note(String text) {
        return new McpCardView(null, List.of(Row.of(Kind.NOTE, text)), null);
    }
}
