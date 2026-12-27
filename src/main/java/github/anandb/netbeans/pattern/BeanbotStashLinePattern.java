package github.anandb.netbeans.pattern;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Matches a {@code git stash list --format="%gd: %s"} line whose subject starts with the
 * {@code beanbot} prefix and extracts its {@code stash@{N}} reference.
 */
public final class BeanbotStashLinePattern {

    private static final Pattern PATTERN = Pattern.compile("^(stash@\\{\\d+\\}): beanbot.*");

    private BeanbotStashLinePattern() {
    }

    /**
     * Returns the {@code stash@{N}} reference when {@code line} begins with
     * {@code stash@{N}: beanbot}, or {@code null} otherwise.
     */
    public static String extractRef(String line) {
        if (line == null || line.isEmpty()) {
            return null;
        }
        Matcher m = PATTERN.matcher(line);
        return m.matches() ? m.group(1) : null;
    }
}
