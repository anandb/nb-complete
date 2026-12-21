package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Inline or display LaTeX math in assistant markdown: {@code $...$} and {@code $$...$$}.
 * Group 1 is the display content, group 2 the inline content.
 *
 * <p>An escaped {@code \$} never opens a formula. Inline math stays on one line, cannot
 * start with whitespace and cannot end with whitespace. The opening {@code $} must sit on a
 * word boundary, so a mid-word dollar stays text, but a digit-leading formula such as
 * {@code $1/r$} after a word still matches: the price guard only rejects a {@code $} glued
 * to a preceding word. Fenced code is split off before matching; callers skip inline code.
 */
public final class LatexMathPattern {

    private static final Pattern PATTERN = Pattern.compile(
            "(?<!\\\\)\\$\\$(.+?)\\$\\$"
                    + "|(?<!\\\\)(?<![\\w$])\\$(?![\\s])((?:[^$\\r\\n\\\\]|\\\\.)+?)(?<!\\s)\\$(?!\\d)",
            Pattern.DOTALL);

    private LatexMathPattern() {}

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }
}
