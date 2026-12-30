package github.anandb.netbeans.support;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.MustacheException;
import com.samskivert.mustache.Template;

/**
 * Renders the single-file preamble template with JMustache. Variables are {@code harness},
 * {@code platform}, {@code wsl} and {@code graphics_tool_availability}; there is deliberately
 * no environment-variable access and no partial (file-include) support: a pre-scan rejects
 * {@code {{> …}}} tags and unknown variable names in every branch, including excluded ones.
 * Equality sections use derived booleans computed from the scanned tags:
 * {@code {{#harness_claude}}} is true when the harness is {@code claude},
 * {@code {{#wsl_hosted}}}} when wsl is {@code hosted}, and likewise for {@code platform_…}.
 * A section on a plain variable is true when its value is non-blank, so
 * {@code {{#graphics_tool_availability}}} gates the detected renderer line, substituted with
 * {@code {{graphics_tool_availability}}}. HTML escaping is disabled: the output is a prompt,
 * not markup.
 */
public final class PreambleTemplateRenderer {

    private static final Logger LOG = Logger.from(PreambleTemplateRenderer.class);
    private static final String GRAPHICS_VARIABLE = "graphics_tool_availability";
    private static final Pattern TAG = Pattern.compile(
            "\\{\\{\\{\\s*([A-Za-z][A-Za-z0-9_-]*)\\s*\\}\\}\\}"
                    + "|\\{\\{\\s*([#^/>!&]?)\\s*([A-Za-z][A-Za-z0-9_.-]*)\\s*\\}\\}");
    private static final Pattern DERIVED_SECTION = Pattern.compile("^(harness|platform|wsl)_(.+)$");
    private static final Set<String> KNOWN_VARIABLES =
            Set.of("harness", "platform", "wsl", GRAPHICS_VARIABLE);

    public record Context(String harness, String platform, String wsl) { }

    private record PlatformState(String platform, String wsl) { }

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

    /** Renders with an explicit context. Graphics availability is probed eagerly */
    public static String render(String template, Context context, Supplier<String> renderersLineSupplier) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(context, "context");
        String normalized = template.startsWith("\uFEFF") ? template.substring(1) : template;
        normalized = normalized.replace("\r\n", "\n").replace("\r", "\n");
        Map<String, String> variables = Map.of(
                "harness", nullToEmpty(context.harness()),
                "platform", nullToEmpty(context.platform()),
                "wsl", nullToEmpty(context.wsl()),
                GRAPHICS_VARIABLE, normalized.contains(GRAPHICS_VARIABLE)
                        ? safeHintsLine(renderersLineSupplier) : "");
        Map<String, Object> values = new HashMap<>(variables);
        scanTags(normalized, variables, values);
        Template compiled;
        String rendered;
        try {
            compiled = Mustache.compiler()
                    .escapeHTML(false)
                    .strictSections(true)
                    .emptyStringIsFalse(true)
                    .withLoader(name -> {
                        throw new PreambleTemplateException(
                                "Partials are not supported in preamble template: " + name, null);
                    })
                    .compile(normalized);
            rendered = compiled.execute(values);
        } catch (MustacheException.Context e) {
            throw new PreambleTemplateException(
                    e.getMessage() + " at line " + e.lineNo, e);
        } catch (MustacheException e) {
            throw new PreambleTemplateException(
                    "Failed to render preamble template: " + e.getMessage(), e);
        }
        return String.join("\n", collapseBlankLines(List.of(rendered.split("\n", -1))));
    }

    /**
     * Statically rejects partial tags and unknown variables in every branch and registers a
     * derived equality boolean for each {@code harness_…} / {@code platform_…} / {@code wsl_…}
     * section or inverted-section name found in the template.
     */
    private static void scanTags(String template, Map<String, String> variables, Map<String, Object> values) {
        Matcher matcher = TAG.matcher(template);
        while (matcher.find()) {
            String sigil = matcher.group(2);
            String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(3);
            if (">".equals(sigil)) {
                throw new PreambleTemplateException("Partials are not supported in preamble template"
                        + " at line " + lineOf(template, matcher.start()), null);
            }
            if ("/".equals(sigil) || "!".equals(sigil) || KNOWN_VARIABLES.contains(name)) {
                continue;
            }
            Matcher derived = DERIVED_SECTION.matcher(name);
            if (derived.matches()) {
                values.putIfAbsent(name, variables.get(derived.group(1)).equals(derived.group(2)));
                continue;
            }
            throw new PreambleTemplateException("Unknown preamble variable '" + name
                    + "' at line " + lineOf(template, matcher.start()), null);
        }
    }

    private static int lineOf(String template, int offset) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (template.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static List<String> collapseBlankLines(List<String> lines) {
        List<String> collapsed = new ArrayList<>();
        boolean previousBlank = true;
        for (String line : lines) {
            if (line.isBlank()) {
                if (!previousBlank) {
                    collapsed.add("");
                }
                previousBlank = true;
            } else {
                collapsed.add(line);
                previousBlank = false;
            }
        }
        while (!collapsed.isEmpty() && collapsed.get(collapsed.size() - 1).isBlank()) {
            collapsed.remove(collapsed.size() - 1);
        }
        return collapsed;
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
