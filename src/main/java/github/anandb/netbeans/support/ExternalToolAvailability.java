package github.anandb.netbeans.support;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Probes the IDE host's {@code PATH} for the optional external converters used to render
 * inline images and LaTeX math in chat bubbles.
 *
 * <p>Kept in {@code support/} so both {@code ui/components/chat} (rendering and missing-tool fallbacks)
 * and {@code manager} (session preamble capability summary) share one list of binaries
 * without violating layer boundaries.</p>
 */
public final class ExternalToolAvailability {

    /** Graphviz layout engine binaries recognized by {@code layout=...} attributes. */
    public static final List<String> GRAPHVIZ_ENGINES =
            List.of("dot", "neato", "fdp", "sfdp", "twopi", "circo", "osage", "patchwork");

    /** SVG rasterizer binaries in preference order. */
    public static final List<String> SVG_TOOLS =
            List.of("rsvg-convert", "inkscape", "magick", "convert");

    /** WebP decoder binaries in preference order. */
    public static final List<String> WEBP_TOOLS =
            List.of("dwebp", "magick", "convert");

    /** Gnuplot executable name. */
    public static final String GNUPLOT_TOOL = "gnuplot";

    /** MathJax TeX-to-SVG CLI from the {@code mathjax-node-cli} npm package. */
    public static final String MATHJAX_TOOL = "tex2svg";

    /** Snapshot of optional inline renderers detected on the IDE host. */
    public record RendererStatus(
            boolean svg,
            boolean webp,
            boolean graphviz,
            boolean gnuplot,
            boolean latex,
            boolean mathjax) {
    }

    /**
     * One optional inline-image capability and the binary that implements it. {@code tool}
     * names the found binary when {@code found} is true, or the candidate binaries to install
     * when false.
     */
    public record ToolStatus(String capability, String tool, boolean found) {
        public String displayText() {
            return capability + " (" + tool + ")";
        }
    }

    /** {@code anyOf} lists alternatives of which at least one must be found. */
    private record ToolProbe(String capability, List<String> binaries, String missingLabel,
            boolean allRequired, List<String> anyOf) {
        ToolProbe(String capability, List<String> binaries, String missingLabel,
                boolean allRequired) {
            this(capability, binaries, missingLabel, allRequired, List.of());
        }
    }

    private static final List<ToolProbe> TOOL_PROBES = List.of(
            new ToolProbe("SVG", SVG_TOOLS, "rsvg-convert / inkscape / ImageMagick", false),
            new ToolProbe("WebP", WEBP_TOOLS, "dwebp / ImageMagick", false),
            new ToolProbe("Graphviz", GRAPHVIZ_ENGINES, "dot (Graphviz)", false),
            new ToolProbe("gnuplot", List.of(GNUPLOT_TOOL), "gnuplot", false),
            new ToolProbe("LaTeX", List.of("latex", "dvipng"), "latex + dvipng", true),
            new ToolProbe("MathJax", List.of(MATHJAX_TOOL), "tex2svg + SVG rasterizer", true,
                    SVG_TOOLS));

    private static volatile List<ToolStatus> cachedTools = List.of();

    private ExternalToolAvailability() {
    }

    /**
     * Last probed image-tool snapshot for the startup card. Never probes; empty until
     * {@link #detect()} runs.
     */
    public static List<ToolStatus> cachedTools() {
        return cachedTools;
    }

    /** Test seam: installs a fixed tool snapshot for {@link #cachedTools()}. */
    public static void installToolsForTest(List<ToolStatus> tools) {
        cachedTools = tools == null ? List.of() : List.copyOf(tools);
    }

    /**
     * Probes the IDE host's {@code PATH} and standard install directories, also caching the
     * image-tool snapshot the startup card reads on the EDT. Never call on the EDT.
     */
    public static RendererStatus detect() {
        List<ToolStatus> tools = detectTools(BinaryResolver::findToolOnPath);
        cachedTools = tools;
        return statusOf(tools);
    }

    /** Probes using an injectable binary lookup so callers and tests stay deterministic. */
    public static RendererStatus detect(Function<String, String> finder) {
        return statusOf(detectTools(finder));
    }

    /** Probes the IDE host's {@code PATH} for every inline-image tool. Never call on the EDT. */
    public static List<ToolStatus> detectTools() {
        return detectTools(BinaryResolver::findToolOnPath);
    }

    /** Probes using an injectable binary lookup so callers and tests stay deterministic. */
    public static List<ToolStatus> detectTools(Function<String, String> finder) {
        Objects.requireNonNull(finder, "finder");
        Map<String, Boolean> cache = new HashMap<>();
        List<ToolStatus> tools = new ArrayList<>(TOOL_PROBES.size());
        for (ToolProbe probe : TOOL_PROBES) {
            tools.add(detect(probe, finder, cache));
        }
        // LaTeX and MathJax are alternatives: once either renders math, the other is not missing.
        boolean mathRenderable = tools.stream().anyMatch(status -> status.found()
                && (isMathCapability(status.capability())));
        if (mathRenderable) {
            tools.removeIf(status -> !status.found() && isMathCapability(status.capability()));
        }
        return List.copyOf(tools);
    }

    private static boolean isMathCapability(String capability) {
        return "LaTeX".equals(capability) || "MathJax".equals(capability);
    }

    private static ToolStatus detect(ToolProbe probe, Function<String, String> finder,
            Map<String, Boolean> cache) {
        if (probe.allRequired()) {
            for (String binary : probe.binaries()) {
                if (!isFound(finder, cache, binary)) {
                    return new ToolStatus(probe.capability(), probe.missingLabel(), false);
                }
            }
            if (!probe.anyOf().isEmpty()) {
                boolean anyFound = false;
                for (String binary : probe.anyOf()) {
                    if (isFound(finder, cache, binary)) {
                        anyFound = true;
                        break;
                    }
                }
                if (!anyFound) {
                    return new ToolStatus(probe.capability(), probe.missingLabel(), false);
                }
            }
            return new ToolStatus(probe.capability(), String.join(" + ", probe.binaries()), true);
        }
        for (String binary : probe.binaries()) {
            if (isFound(finder, cache, binary)) {
                return new ToolStatus(probe.capability(), binary, true);
            }
        }
        return new ToolStatus(probe.capability(), probe.missingLabel(), false);
    }

    private static RendererStatus statusOf(List<ToolStatus> tools) {
        Map<String, Boolean> found = new HashMap<>();
        for (ToolStatus status : tools) {
            found.put(status.capability(), status.found());
        }
        return new RendererStatus(
                found.getOrDefault("SVG", false),
                found.getOrDefault("WebP", false),
                found.getOrDefault("Graphviz", false),
                found.getOrDefault("gnuplot", false),
                found.getOrDefault("LaTeX", false),
                found.getOrDefault("MathJax", false));
    }

    /**
     * One-line summary of detected IDE-host inline renderers for the session preamble.
     * Built-in JDK raster formats (PNG, JPEG, GIF, BMP) are always listed as installed.
     */
    public static String formatPreambleLine(RendererStatus status) {
        Objects.requireNonNull(status, "status");
        List<String> installed = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        installed.add("PNG/JPEG/GIF/BMP");

        classify(status.svg(), "SVG", "SVG (rsvg-convert/inkscape/ImageMagick)", installed, missing);
        classify(status.webp(), "WebP", "WebP (dwebp/ImageMagick)", installed, missing);
        classify(status.graphviz(), "Graphviz", "Graphviz (graphviz)", installed, missing);
        classify(status.gnuplot(), "gnuplot", "gnuplot (gnuplot)", installed, missing);
        if (status.latex()) {
            installed.add("LaTeX");
        }
        if (status.mathjax()) {
            installed.add("MathJax");
        }
        if (!status.latex() && !status.mathjax()) {
            missing.add("LaTeX (latex+dvipng) or MathJax (tex2svg)");
        }

        StringBuilder sb = new StringBuilder();
        sb.append("IDE inline renderers — installed: ").append(String.join(", ", installed)).append('.');
        if (!missing.isEmpty()) {
            sb.append(" Not installed: ").append(String.join(", ", missing))
                    .append(". Only emit an optional format when installed; otherwise fall back to"
                            + " a PNG file or text and briefly tell the user what to install on"
                            + " the IDE host.");
        }
        return sb.toString();
    }

    /** Probes the IDE host and formats the preamble renderer-status line. Never call on the EDT. */
    public static String preambleLine() {
        return formatPreambleLine(detect());
    }

    private static void classify(boolean present, String installedLabel, String missingLabel,
            List<String> installed, List<String> missing) {
        if (present) {
            installed.add(installedLabel);
        } else {
            missing.add(missingLabel);
        }
    }

    private static boolean isFound(Function<String, String> finder, Map<String, Boolean> cache,
            String name) {
        return cache.computeIfAbsent(name, key -> finder.apply(key) != null);
    }
}
