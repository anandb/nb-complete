package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PEM-style start/end markers wrapping the startup preamble posted by the plugin.
 * Stripped on session reload so preamble prompts do not appear in the chat thread.
 */
public final class PreambleBlockPattern {
    public static final String BEGIN_MARKER = "-----BEGIN BEANBOT PREAMBLE-----";
    public static final String END_MARKER = "-----END BEANBOT PREAMBLE-----";

    private static final Pattern PATTERN = Pattern.compile(
            Pattern.quote(BEGIN_MARKER) + ".*?" + Pattern.quote(END_MARKER), Pattern.DOTALL);

    private PreambleBlockPattern() {}

    public static String wrap(String content) {
        return BEGIN_MARKER + "\n" + content + "\n" + END_MARKER;
    }

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }

    public static String stripFrom(String text) {
        return text == null ? null : PATTERN.matcher(text).replaceAll("");
    }
}
