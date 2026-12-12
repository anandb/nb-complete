package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Harness-injected {@code <system-reminder>} or {@code <system-notice>} block folded into
 * echoed message text. An opening tag may carry attributes ({@code <system-notice
 * id="mcp-instructions">}); the block ends at its own closing tag, so a reminder cannot be
 * closed by a notice. Reminders are harness-internal replay state and are dropped; a
 * notice is surfaced where the user can read it, never in the chat transcript.
 */
public final class SystemReminderPattern {
    private static final Pattern PATTERN = Pattern.compile(
            "<(system-(?:reminder|notice))\\b[^>]*>.*?</\\1\\s*>", Pattern.DOTALL);

    /** A notice block's body; its own pattern so the body comes straight out of the match. */
    private static final Pattern NOTICE_PATTERN = Pattern.compile(
            "<system-notice\\b[^>]*>(.*?)</system-notice\\s*>", Pattern.DOTALL);

    private SystemReminderPattern() {}

    public static Matcher matcher(CharSequence input) {
        return PATTERN.matcher(input);
    }

    public static String stripFrom(String text) {
        return text == null ? null : PATTERN.matcher(text).replaceAll("");
    }

    /**
     * Bodies of every {@code <system-notice>} block in {@code text}, in order, separated by
     * a blank line; empty when the text carries none. This is the text a status line shows
     * (truncated) and its tooltip carries in full.
     */
    public static String extractNotices(String text) {
        if (text == null) {
            return "";
        }
        Matcher matcher = NOTICE_PATTERN.matcher(text);
        StringBuilder notices = null;
        while (matcher.find()) {
            String body = matcher.group(1).strip();
            if (body.isEmpty()) {
                continue;
            }
            if (notices == null) {
                notices = new StringBuilder(body);
            } else {
                notices.append("\n\n").append(body);
            }
        }
        return notices == null ? "" : notices.toString();
    }
}
