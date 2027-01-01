package github.anandb.netbeans.support;

import java.util.Locale;

/** Slash command name normalization shared by storage, display and dispatch. */
public final class CommandNames {

    private CommandNames() {}

    /** Strips every slash from a command name so the popup never renders a double slash. */
    public static String stripSlashes(String name) {
        return name == null ? null : name.replace("/", "");
    }

    /** Lowercase, slash-free key used when comparing command names. */
    public static String key(String name) {
        String stripped = stripSlashes(name);
        return stripped == null ? "" : stripped.toLowerCase(Locale.ROOT);
    }
}
