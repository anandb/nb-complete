package github.anandb.netbeans.support;

import github.anandb.netbeans.pattern.GlobPattern;
import github.anandb.netbeans.pattern.ShellOperatorPattern;
import github.anandb.netbeans.pattern.WhitespacePattern;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Restricts {@code run_command} with an allowlist and a denylist of executable
 * names or glob patterns ({@code *} and {@code ?}). With both empty the previous behaviour is kept (any command); as soon
 * as either list is set, shell operators and environment assignments are
 * rejected so an allowed binary cannot chain an arbitrary one. A binary on both
 * lists is denied.
 *
 * <p>This is a guardrail, not a sandbox: an allowlisted interpreter ({@code bash},
 * {@code python}) can still execute arbitrary code by design.</p>
 */
public final class RunCommandPolicy {

    /** A single glob star, which matches every executable name. */
    private static final String MATCH_ALL = "*";

    /**
     * Executable names a Composer project needs, offered as a preset in the policy editor.
     * {@code php} is included because artisan and most Composer wrappers need it, and an
     * allowlisted interpreter can still run arbitrary code — this is a guardrail, not a sandbox.
     */
    public static final List<String> PHP_PRESET = List.of(
            "php", "composer", "phpunit", "phpstan", "psalm", "pint", "artisan", "phpcs", "php-cs-fixer");

    private RunCommandPolicy() {
    }

    /**
     * Appends {@code preset} to an allowlist setting, skipping names already present
     * (case-insensitively) so a repeated click does not grow the list.
     *
     * @return the merged comma-separated list, or the preset alone when the setting is empty
     */
    public static String withPreset(String allowlist, List<String> preset) {
        List<String> merged = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (allowlist != null) {
            for (String token : allowlist.split("[,\\s]+")) {
                String name = token.trim();
                if (!name.isEmpty() && seen.add(executableName(name))) {
                    merged.add(name);
                }
            }
        }
        for (String name : preset) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty() && seen.add(executableName(trimmed))) {
                merged.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        return String.join(", ", merged);
    }

    /** Parses the comma/space-separated setting into lower-case executable names. */
    public static Set<String> parse(String allowlist) {
        Set<String> names = new LinkedHashSet<>();
        if (allowlist == null || allowlist.isBlank()) {
            return names;
        }
        for (String token : allowlist.split("[,\\s]+")) {
            String name = token.trim();
            if (name.isEmpty()) {
                continue;
            }
            names.add(executableName(name));
        }
        return names;
    }

    /**
     * Checks one command against the allowlist.
     *
     * @return the rejection message, or {@code null} when the command may run
     */
    public static String rejection(String command, String allowlist, String denylist) {
        Set<String> allowed = parse(allowlist);
        Set<String> denied = parse(denylist);
        if (allowed.isEmpty() && denied.isEmpty()) {
            return null;
        }
        if (command == null || command.isBlank()) {
            return "command is required";
        }
        if (ShellOperatorPattern.containsOperator(command)) {
            return "Shell operators are not allowed while a run_command allowlist is set.";
        }
        String first = WhitespacePattern.split(command.trim(), 2)[0];
        if (first.indexOf('=') >= 0) {
            return "Environment assignments are not allowed while a run_command allowlist is set.";
        }
        String executable = executableName(first);
        if (matchesAny(executable, denied)) {
            return "Command is denied: " + executable + ".";
        }
        if (!allowed.isEmpty() && !matchesAny(executable, allowed)) {
            return "Command not allowlisted: " + executable
                    + ". Allowed: " + String.join(", ", allowed) + ".";
        }
        return null;
    }

    /**
     * True when no command can run: the denylist contains {@code *}.
     * Used by the policy editor to explain the setting.
     */
    public static boolean deniesAllCommands(String allowlist, String denylist) {
        return parse(denylist).contains(MATCH_ALL);
    }

    /**
     * True when every command is permitted: nothing is denied and the allowlist
     * is empty or {@code *}.
     */
    public static boolean allowsAllCommands(String allowlist, String denylist) {
        Set<String> denied = parse(denylist);
        if (!denied.isEmpty()) {
            return false;
        }
        Set<String> allowed = parse(allowlist);
        return allowed.isEmpty() || allowed.contains(MATCH_ALL);
    }

    /** Matches an executable name against glob patterns ({@code *} and {@code ?}). */
    private static boolean matchesAny(String executable, Set<String> patterns) {
        return patterns.stream().anyMatch(p -> GlobPattern.compile(p).matches(executable));
    }

    /** Last path segment, lower-cased, so {@code ./mvnw} matches {@code mvnw}. */
    private static String executableName(String token) {
        String normalized = token.replace('\\', '/');
        String name = new File(normalized).getName();
        return name.toLowerCase(Locale.ROOT);
    }
}
