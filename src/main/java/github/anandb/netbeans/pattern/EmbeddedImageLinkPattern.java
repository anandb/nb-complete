package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown image or link carrying an embedded base64 image data URL.
 * Group 1 is the label, group 2 the MIME type and group 3 the base64 payload.
 */
public final class EmbeddedImageLinkPattern {
    private static final Pattern PATTERN = Pattern.compile(
            "!?\\[([^\\]\\r\\n]*)\\]\\(data:(image/[A-Za-z0-9.+-]+);base64,([A-Za-z0-9+/=\\r\\n]+)\\)",
            Pattern.CASE_INSENSITIVE);

    /** Where a markdown image starts feeding a data URL. */
    private static final String DATA_URL_OPEN = "](data:image/";

    private EmbeddedImageLinkPattern() {}

    /** True when the text ends inside an image data URL (its closing {@code )} is missing). */
    public static boolean hasIncompleteDataUrl(CharSequence input) {
        return incompleteDataUrlStart(input) >= 0;
    }

    /** Drops a trailing in-flight data URL so its payload never reaches the screen. */
    public static String stripIncompleteTail(String input) {
        int start = incompleteDataUrlStart(input);
        return start >= 0 ? input.substring(0, start) : input;
    }

    /**
     * Start of the last markdown image whose data URL has no closing parenthesis yet, or -1.
     * Base64 never contains {@code )}, so the first one after the last marker proves completion.
     * Plain index scans: this runs on every streaming tick over the accumulated text.
     */
    private static int incompleteDataUrlStart(CharSequence input) {
        int marker = lastIndexOf(input, DATA_URL_OPEN);
        if (marker < 0) {
            return -1;
        }
        for (int i = marker + DATA_URL_OPEN.length(); i < input.length(); i++) {
            if (input.charAt(i) == ')') {
                return -1;
            }
        }
        return openerStart(input, marker);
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

    private static int lastIndexOf(CharSequence input, String needle) {
        int last = input.length() - needle.length();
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
