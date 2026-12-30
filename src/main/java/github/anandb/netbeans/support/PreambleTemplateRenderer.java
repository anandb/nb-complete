package github.anandb.netbeans.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders the single-file Markdown preamble template. Conditional blocks are
 * gated by standalone HTML comments on their own line: {@code global} (always
 * true), {@code has(variable)} (true when the value is not blank),
 * {@code variable = "value"}, {@code variable != "value"} and
 * {@code variable contains "value"}, governing the block that follows up to the
 * next conditional comment. Variables are {@code harness}, {@code platform},
 * {@code wsl} and {@code graphics_tool_availability}; there is deliberately no
 * environment-variable access. Included text may substitute {@code {{variable}}}.
 * HTML comments that match none of these forms are passed through verbatim.
 */
public final class PreambleTemplateRenderer {

    private static final Logger LOG = Logger.from(PreambleTemplateRenderer.class);
    private static final String GRAPHICS_VARIABLE = "graphics_tool_availability";
    private static final Pattern HAS_EXPR = Pattern.compile("^has\\(\\s*(.+?)\\s*\\)$");
    private static final Pattern COMPARE_EXPR =
            Pattern.compile("^(.+?)\\s*(=|!=|contains)\\s+\"(.*)\"$");
    private static final Pattern VARIABLE_NAME = Pattern.compile("^[a-z_][a-z0-9_]*$");
    private static final Pattern SUBSTITUTION = Pattern.compile("\\{\\{\\s*(.+?)\\s*\\}\\}");
    private static final Set<String> KNOWN_VARIABLES =
            Set.of("harness", "platform", "wsl", GRAPHICS_VARIABLE);

    public record Context(String harness, String platform, String wsl) { }

    private record PlatformState(String platform, String wsl) { }

    private record Condition(Kind kind, String variable, String value) {
        enum Kind { ALWAYS, HAS, EQUALS, NOT_EQUALS, CONTAINS }
    }

    private record Segment(List<Condition> conditions, List<String> lines) { }

    private PreambleTemplateRenderer() {
    }

    /** Context for the current OS and WSL state and the given harness id. */
    public static Context currentContext(String harnessId) {
        PlatformState state = detectPlatform();
        return new Context(harnessId == null ? "" : harnessId, state.platform(), state.wsl());
    }

    /** Renders with the current harness, OS and WSL state. */
    public static String render(String template, String harnessId, Supplier<String> renderersLineSupplier) {
        return render(template, currentContext(harnessId), renderersLineSupplier);
    }

    /**
     * Renders with an explicit context. Graphics availability is probed eagerly
     * (once per render) when the template references it; probe failures are
     * logged and degrade to an empty value.
     */
    public static String render(String template, Context context, Supplier<String> renderersLineSupplier) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(context, "context");
        String normalized = template.startsWith("\uFEFF") ? template.substring(1) : template;
        Map<String, String> variables = Map.of(
                "harness", nullToEmpty(context.harness()),
                "platform", nullToEmpty(context.platform()),
                "wsl", nullToEmpty(context.wsl()),
                GRAPHICS_VARIABLE, normalized.contains(GRAPHICS_VARIABLE)
                        ? safeHintsLine(renderersLineSupplier) : "");
        List<Segment> segments = parse(normalized.replace("\r\n", "\n").replace("\r", "\n"));
        List<String> rendered = new ArrayList<>();
        for (Segment segment : segments) {
            if (!segment.conditions().stream().allMatch(c -> evaluate(c, variables))) {
                continue;
            }
            String text = substitute(segment.lines(), variables).strip();
            if (!text.isEmpty()) {
                rendered.add(text);
            }
        }
        return String.join("\n\n", rendered).trim();
    }

    private static List<Segment> parse(String template) {
        List<Segment> segments = new ArrayList<>();
        List<Condition> pending = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        boolean inComment = false;
        boolean commentVerbatim = false;
        boolean inFence = false;
        boolean seenElement = false;
        int commentStartLine = -1;
        String[] rawLines = template.split("\n", -1);
        for (int index = 0; index < rawLines.length; index++) {
            String line = rawLines[index];
            String trimmed = line.trim();
            if (inComment) {
                if (commentVerbatim) {
                    validateSubstitutions(line, index + 1);
                    lines.add(line);
                }
                if (trimmed.endsWith("-->")) {
                    inComment = false;
                    commentVerbatim = false;
                }
                continue;
            }
            if (isFenceLine(trimmed)) {
                inFence = !inFence;
                lines.add(line);
                seenElement = true;
                continue;
            }
            if (inFence) {
                lines.add(line);
                continue;
            }
            if (trimmed.startsWith("<!--")) {
                int close = trimmed.indexOf("-->");
                if (close < 0) {
                    inComment = true;
                    commentStartLine = index + 1;
                    commentVerbatim = seenElement || hasContent(lines) || !pending.isEmpty();
                    if (commentVerbatim) {
                        validateSubstitutions(line, index + 1);
                        lines.add(line);
                    }
                    seenElement = true;
                    continue;
                }
                if (!trimmed.substring(close + 3).isBlank()) {
                    validateSubstitutions(line, index + 1);
                    lines.add(line);
                    seenElement = true;
                    continue;
                }
                String expr = trimmed.substring(4, close).trim();
                Condition condition = parseDirective(expr, index + 1);
                if (condition == null) {
                    validateSubstitutions(line, index + 1);
                    lines.add(line);
                    seenElement = true;
                    continue;
                }
                if (hasContent(lines)) {
                    segments.add(new Segment(List.copyOf(pending), lines));
                    pending = new ArrayList<>();
                    lines = new ArrayList<>();
                    pending.add(condition);
                } else if (pending.isEmpty()) {
                    pending.add(condition);
                } else if (condition.kind() != Condition.Kind.ALWAYS) {
                    pending.add(condition);
                }
                seenElement = true;
                continue;
            }
            validateSubstitutions(line, index + 1);
            lines.add(line);
            seenElement = true;
        }
        if (inComment) {
            throw new PreambleTemplateException(
                    "Unclosed HTML comment at line " + commentStartLine + " in preamble template", null);
        }
        if (hasContent(lines) || !pending.isEmpty()) {
            segments.add(new Segment(List.copyOf(pending), lines));
        }
        return segments;
    }

    private static boolean isFenceLine(String trimmed) {
        return trimmed.startsWith("```") || trimmed.startsWith("~~~");
    }

    private static boolean hasContent(List<String> lines) {
        return lines.stream().anyMatch(line -> !line.isBlank());
    }

    /**
     * Parses a conditional-directive expression, or returns {@code null} when the
     * comment matches none of the directive forms and must pass through verbatim.
     */
    private static Condition parseDirective(String expr, int lineNumber) {
        if (expr.isEmpty() || expr.equals("global")) {
            return new Condition(Condition.Kind.ALWAYS, null, null);
        }
        Matcher has = HAS_EXPR.matcher(expr);
        if (has.matches()) {
            return variableCondition(Condition.Kind.HAS, has.group(1).trim(), null, lineNumber);
        }
        Matcher compare = COMPARE_EXPR.matcher(expr);
        if (compare.matches()) {
            Condition.Kind kind = switch (compare.group(2)) {
                case "=" -> Condition.Kind.EQUALS;
                case "!=" -> Condition.Kind.NOT_EQUALS;
                default -> Condition.Kind.CONTAINS;
            };
            return variableCondition(kind, compare.group(1).trim(), compare.group(3), lineNumber);
        }
        return null;
    }

    private static Condition variableCondition(Condition.Kind kind, String reference, String value,
            int lineNumber) {
        if (VARIABLE_NAME.matcher(reference).matches()) {
            if (!KNOWN_VARIABLES.contains(reference)) {
                throw new PreambleTemplateException(
                        "Unknown preamble variable '" + reference + "' at line " + lineNumber, null);
            }
            return new Condition(kind, reference, value);
        }
        return null;
    }

    /** Statically rejects unknown or malformed substitutions on every content line, in every branch. */
    private static void validateSubstitutions(String line, int lineNumber) {
        Matcher matcher = SUBSTITUTION.matcher(line);
        while (matcher.find()) {
            String reference = matcher.group(1).trim();
            if (VARIABLE_NAME.matcher(reference).matches()) {
                if (!KNOWN_VARIABLES.contains(reference)) {
                    throw new PreambleTemplateException(
                            "Unknown preamble variable '" + reference + "' at line " + lineNumber, null);
                }
            } else {
                throw new PreambleTemplateException(
                        "Invalid preamble substitution at line " + lineNumber + ": {{" + reference + "}}", null);
            }
        }
    }

    private static boolean evaluate(Condition condition, Map<String, String> variables) {
        if (condition.kind() == Condition.Kind.ALWAYS) {
            return true;
        }
        String actual = resolve(condition.variable(), variables);
        return switch (condition.kind()) {
            case ALWAYS -> true;
            case HAS -> !actual.isBlank();
            case EQUALS -> actual.equals(condition.value());
            case NOT_EQUALS -> !actual.equals(condition.value());
            case CONTAINS -> actual.contains(condition.value());
        };
    }

    private static String substitute(List<String> lines, Map<String, String> variables) {
        StringBuilder out = new StringBuilder();
        boolean inFence = false;
        for (String line : lines) {
            if (isFenceLine(line.trim())) {
                inFence = !inFence;
                out.append(line).append("\n");
                continue;
            }
            if (inFence) {
                out.append(line).append("\n");
                continue;
            }
            Matcher matcher = SUBSTITUTION.matcher(line);
            StringBuilder replaced = new StringBuilder();
            while (matcher.find()) {
                String reference = matcher.group(1).trim();
                String value = resolveReference(reference, variables);
                matcher.appendReplacement(replaced, Matcher.quoteReplacement(value));
            }
            matcher.appendTail(replaced);
            out.append(replaced).append("\n");
        }
        return out.toString();
    }

    private static String resolveReference(String reference, Map<String, String> variables) {
        if (VARIABLE_NAME.matcher(reference).matches()) {
            return resolve(reference, variables);
        }
        throw new PreambleTemplateException("Invalid preamble substitution: {{" + reference + "}}", null);
    }

    private static String resolve(String variable, Map<String, String> variables) {
        String value = variables.get(variable);
        if (value == null) {
            throw new PreambleTemplateException("Unknown preamble variable: " + variable, null);
        }
        return value;
    }

    private static String safeHintsLine(Supplier<String> supplier) {
        if (supplier == null) {
            return "";
        }
        try {
            return nullToEmpty(supplier.get());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Failed to detect graphics tool availability", e);
            return "";
        }
    }

    private static PlatformState detectPlatform() {
        boolean wsl = BinaryResolver.isWslAvailable();
        boolean hosted = BinaryResolver.isWindowsHostedOpencode();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String platform = os.startsWith("win")
                ? (wsl ? "windows_wsl" : "windows")
                : (os.contains("mac") ? "mac" : "linux");
        String wslValue = !wsl ? "" : (hosted ? "hosted" : "native");
        return new PlatformState(platform, wslValue);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
