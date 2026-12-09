package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown image or link carrying a rasterizable payload as a base64 data URL.
 * Group 1 is the label, group 2 the MIME type and group 3 the base64 payload.
 * Accepted types are images and source formats the plugin renders itself
 * (Graphviz DOT and gnuplot scripts).
 */
public final class EmbeddedImageLinkPattern {

    /** MIME alternatives whose data URL can be rasterized and shown inline. */
    private static final String MIME = "(?:image/[A-Za-z0-9.+-]+"
            + "|text/(?:vnd\\.graphviz|x-graphviz|x-gnuplot))";

    /** A local {@code file:} URI with an image extension the pane can load. */
    private static final String FILE = "file:[^)\\s]+\\.(?:png|jpe?g|gif|webp|svg|bmp)";

    /**
     * Groups: 1 label, 2 data-URL MIME, 3 data-URL payload, 4 file URI. A whole-image
     * match carries either 2+3 or 4.
     */
    private static final Pattern PATTERN = Pattern.compile(
            "!?\\[([^\\]\\r\\n]*)\\]\\((?:data:(" + MIME + ");base64,([A-Za-z0-9+/=\\r\\n]+)"
                    + "|(" + FILE + "))\\)",
            Pattern.CASE_INSENSITIVE);

    /** Where a markdown image starts feeding a data URL. */
    private static final String DATA_URL_OPEN = "](data:";

    private static final String[] MIME_PREFIXES = {
        "image/", "text/vnd.graphviz", "text/x-graphviz", "text/x-gnuplot",
    };

    private EmbeddedImageLinkPattern() {}

    /** True when the text ends inside a rendered data URL (its closing {@code )} is missing). */
    public static boolean hasIncompleteDataUrl(CharSequence input) {
        return incompleteDataUrlStart(input) >= 0;
    }

    /** Drops a trailing in-flight data URL so its payload never reaches the screen. */
    public static String stripIncompleteTail(String input) {
        int start = incompleteDataUrlStart(input);
        return start >= 0 ? input.substring(0, start) : input;
    }

    /**
     * Start of the last rendered data URL that has no closing parenthesis yet, or -1.
     * Base64 never contains {@code )}, so the first one after the marker proves completion.
     * Plain index scans: this runs on every streaming tick over the accumulated text.
     */
    private static int incompleteDataUrlStart(CharSequence input) {
        int from = input.length();
        while (from >= 0) {
            int marker = lastIndexOf(input, DATA_URL_OPEN, from);
            if (marker < 0) {
                return -1;
            }
            int mimeStart = marker + DATA_URL_OPEN.length();
            if (supportedMimeAt(input, mimeStart) && indexOf(input, ')', mimeStart) < 0) {
                return openerStart(input, marker);
            }
            from = marker - 1;
        }
        return -1;
    }

    /** Backs up from the label's {@code ]} to {@code ![} (or {@code [}); the marker when malformed. */
    private static int openerStart(CharSequence input, int marker) {
        int open = marker;
        while (open > 0) {
            char c = input.charAt(open - 1);
            if (c == '[') {
                return open > 1 && input.charAt(open - 2) == '!' ? open - 2 : open - 1;
            }
            if (c == '\n' || c == '\r') {
                return marker;
            }
            open--;
        }
        return marker;
    }

    private static boolean supportedMimeAt(CharSequence input, int offset) {
        for (String prefix : MIME_PREFIXES) {
            if (startsWith(input, offset, prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWith(CharSequence input, int offset, String prefix) {
        if (input.length() - offset < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            char actual = Character.toLowerCase(input.charAt(offset + i));
            if (actual != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(CharSequence input, char needle, int from) {
        for (int i = Math.max(0, from); i < input.length(); i++) {
            if (input.charAt(i) == needle) {
                return i;
            }
        }
        return -1;
    }

    private static int lastIndexOf(CharSequence input, String needle, int from) {
        int last = Math.min(from, input.length() - needle.length());
        outer:
        for (int i = last; i >= 0; i--) {
            for (int j = 0; j < needle.length(); j++) {
                if (input.charAt(i + j) != needle.charAt(j)) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }
}
