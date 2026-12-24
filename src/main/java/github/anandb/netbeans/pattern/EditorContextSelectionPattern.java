package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The injected editor-selection block appended to a prompt as a separate text part.
 * Stripped on replay so the selection does not reappear in the chat thread.
 */
public final class EditorContextSelectionPattern {
    private static final Pattern PATTERN = Pattern.compile(
            "(?m)^\\n?Selection from `[^`\\n]+`:\\n```[^\\n]*\\n.*?\\n```\\n?",
            Pattern.DOTALL);

    private EditorContextSelectionPattern() {}

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }

    public static String stripFrom(String text) {
        return text == null ? null : PATTERN.matcher(text).replaceAll("");
    }
}
