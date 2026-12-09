package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Inline or display LaTeX math in assistant markdown: {@code $...$} and {@code $$...$$}.
 * Group 1 is the display content, group 2 the inline content.
 *
 * <p>An escaped {@code \$} never opens a formula. Inline math stays on one line, cannot
 * start with whitespace or a digit (so prices such as {@code $5} stay text) and cannot
 * end with whitespace. Fenced code is split off before matching; callers skip inline code.
 */
public final class LatexMathPattern {

    private static final Pattern PATTERN = Pattern.compile(
            "(?<!\\\\)\\$\\$(.+?)\\$\\$"
                    + "|(?<!\\\\)\\$(?![\\s\\d])((?:[^$\\r\\n\\\\]|\\\\.)+?)(?<!\\s)\\$(?!\\d)",
            Pattern.DOTALL);

    private LatexMathPattern() {}

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }
}
