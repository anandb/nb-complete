package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Harness-injected {@code <system-reminder>} block folded into echoed message text. An
 * opening tag may carry attributes ({@code <system-reminder id="...">}); the block ends at
 * its closing tag. Reminders are harness-internal replay state and are dropped.
 *
 * <p>{@code <system-notice>} blocks are not stripped here: ACP notices are first-class
 * updates rendered as their own entry, and an inline notice block stays in the text rather
 * than being dropped with reminders.
 */
public final class SystemReminderPattern {
    private static final Pattern PATTERN = Pattern.compile(
            "<system-reminder\\b[^>]*>.*?</system-reminder\\s*>", Pattern.DOTALL);

    private SystemReminderPattern() {}

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }

    public static String stripFrom(String text) {
        return text == null ? null : PATTERN.matcher(text).replaceAll("");
    }
}
