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

    /** Snapshot of optional inline renderers detected on the IDE host. */
    public record RendererStatus(
            boolean svg,
            boolean webp,
            boolean graphviz,
            boolean gnuplot,
            boolean latex) {
    }

    private ExternalToolAvailability() {
    }

    /** Probes the IDE host's {@code PATH} and standard install directories. Never call on the EDT. */
    public static RendererStatus detect() {
        return detect(BinaryResolver::findToolOnPath);
    }

    /** Probes using an injectable binary lookup so callers and tests stay deterministic. */
    public static RendererStatus detect(Function<String, String> finder) {
        Objects.requireNonNull(finder, "finder");
        Map<String, Boolean> cache = new HashMap<>();
        boolean svg = anyFound(finder, cache, SVG_TOOLS);
        boolean webp = anyFound(finder, cache, WEBP_TOOLS);
        boolean graphviz = anyFound(finder, cache, GRAPHVIZ_ENGINES);
        boolean gnuplot = isFound(finder, cache, GNUPLOT_TOOL);
        boolean latex = isFound(finder, cache, "latex") && isFound(finder, cache, "dvipng");
        return new RendererStatus(svg, webp, graphviz, gnuplot, latex);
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
        classify(status.latex(), "LaTeX", "LaTeX (latex+dvipng)", installed, missing);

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

    private static boolean anyFound(Function<String, String> finder, Map<String, Boolean> cache,
            List<String> names) {
        for (String name : names) {
            if (isFound(finder, cache, name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFound(Function<String, String> finder, Map<String, Boolean> cache,
            String name) {
        return cache.computeIfAbsent(name, key -> finder.apply(key) != null);
    }
}
