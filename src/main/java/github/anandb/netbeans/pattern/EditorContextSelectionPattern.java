package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The injected editor-selection block appended to a prompt as a separate text part.
 * Stripped on replay so the selection does not reappear in the chat thread.
 */
public final class EditorContextSelectionPattern {
    private static final Pattern PATTERN = Pattern.compile(
            "(?m)^\\n?Selection from `[^`\\n]+`:\\n(`+)[^\\n]*\\n.*?\\n\\1[^\\n]*\\n?",
            Pattern.DOTALL);

    private EditorContextSelectionPattern() {}

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }

    public static String stripFrom(String text) {
        return text == null ? null : PATTERN.matcher(text).replaceAll("");
    }

    /**
     * Returns a backtick fence longer than the longest backtick run in {@code content}
     * (minimum three), so no line inside the selection can close the injected block early.
     */
    public static String fenceFor(String content) {
        int longest = 0;
        int run = 0;
        if (content != null) {
            for (int i = 0; i < content.length(); i++) {
                if (content.charAt(i) == '`') {
                    run++;
                    longest = Math.max(longest, run);
                } else {
                    run = 0;
                }
            }
        }
        return "`".repeat(Math.max(3, longest + 1));
    }
}
