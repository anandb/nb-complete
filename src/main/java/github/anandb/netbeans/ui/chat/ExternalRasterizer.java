package github.anandb.netbeans.ui.chat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.Logger;

/**
 * Rasterizes payloads the JDK cannot decode — SVG, WebP, Graphviz DOT and gnuplot scripts —
 * with an external converter when one is on PATH. Tools are resolved through
 * {@link BinaryResolver} (PATH, common install dirs, Windows {@code .exe} forms). Runs on the
 * caller's background thread and returns {@code null} when no tool exists or conversion fails.
 */
final class ExternalRasterizer {

    private static final Logger LOG = Logger.from(ExternalRasterizer.class);
    private static final long TIMEOUT_SECONDS = 15;

    /** Plot terminals render at this full 4:3 size; the bubble scales it down for display. */
    private static final int PLOT_WIDTH = 1024;
    private static final int PLOT_HEIGHT = 768;

    private static final List<String> GRAPHVIZ_ENGINES =
            List.of("dot", "neato", "fdp", "sfdp", "twopi", "circo", "osage", "patchwork");
    private static final Pattern GRAPHVIZ_LAYOUT = Pattern.compile(
            "layout\\s*=\\s*\"?(" + String.join("|", GRAPHVIZ_ENGINES) + ")\\b",
            Pattern.CASE_INSENSITIVE);

    private ExternalRasterizer() {}

    /** True when an external converter handles this type (SVG, WebP, Graphviz or gnuplot). */
    static boolean supports(String mimeType) {
        return isSvg(mimeType) || isWebp(mimeType)
                || isGraphviz(mimeType) || isGnuplot(mimeType);
    }

    /** True when {@code mimeType} denotes SVG (e.g. {@code image/svg+xml}). */
    static boolean isSvg(String mimeType) {
        return mimeType != null
                && mimeType.regionMatches(true, 0, "image/svg", 0, "image/svg".length());
    }

    /** True when {@code mimeType} denotes WebP. */
    static boolean isWebp(String mimeType) {
        return mimeType != null
                && mimeType.regionMatches(true, 0, "image/webp", 0, "image/webp".length());
    }

    /** True when {@code mimeType} carries Graphviz DOT source. */
    static boolean isGraphviz(String mimeType) {
        return mimeType != null && (mimeType.regionMatches(true, 0,
                "text/vnd.graphviz", 0, "text/vnd.graphviz".length())
                || mimeType.regionMatches(true, 0,
                "text/x-graphviz", 0, "text/x-graphviz".length()));
    }

    /** True when {@code mimeType} carries a gnuplot script. */
    static boolean isGnuplot(String mimeType) {
        return mimeType != null && mimeType.regionMatches(true, 0,
                "text/x-gnuplot", 0, "text/x-gnuplot".length());
    }

    /**
     * Rasterizes {@code payload} at full size; the bubble scales the result down for display.
     * SVG is the exception: it is rendered at {@code width} because a vector has no raster
     * size of its own, and the original SVG is what "open in browser" shows.
     */
    static BufferedImage rasterize(String mimeType, byte[] payload, int width) {
        if (payload == null || payload.length == 0 || width <= 0) {
            return null;
        }
        if (isSvg(mimeType)) {
            return rasterize(payload, ".svg", (input, output) -> convertSvg(input, output, width));
        }
        if (isWebp(mimeType)) {
            return rasterize(payload, ".webp", ExternalRasterizer::convertWebp);
        }
        if (isGraphviz(mimeType)) {
            return rasterize(payload, ".dot", ExternalRasterizer::convertGraphviz);
        }
        if (isGnuplot(mimeType)) {
            return rasterize(payload, ".gp", ExternalRasterizer::convertGnuplot);
        }
        return null;
    }

    /**
     * Runs the Graphviz engine a {@code layout=} attribute names (default {@code dot}),
     * falling back to the first engine on PATH when that binary is missing.
     */
    private static boolean convertGraphviz(Path input, Path output) {
        byte[] dot;
        try {
            dot = Files.readAllBytes(input);
        } catch (IOException e) {
            LOG.fine("Couldn't read the Graphviz source: {0}", e.getMessage());
            return false;
        }
        String tool = BinaryResolver.findToolOnPath(graphvizEngine(dot));
        if (tool == null) {
            for (String engine : GRAPHVIZ_ENGINES) {
                tool = BinaryResolver.findToolOnPath(engine);
                if (tool != null) {
                    break;
                }
            }
        }
        return tool != null && run(List.of(tool, "-Tpng", input.toString(),
                "-o", output.toString()));
    }

    /** The layout engine requested by a {@code layout=} graph attribute, defaulting to dot. */
    static String graphvizEngine(byte[] dot) {
        if (dot == null) {
            return "dot";
        }
        Matcher matcher = GRAPHVIZ_LAYOUT.matcher(new String(dot, StandardCharsets.UTF_8));
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : "dot";
    }

    /**
     * Runs the script under a pngcairo terminal at a full plot size (4:3), falling back to
     * the plain png terminal when pngcairo is not compiled in. The IDE owns terminal and
     * output; a script that sets its own output produces no image and falls back.
     */
    private static boolean convertGnuplot(Path input, Path output) {
        String gnuplot = BinaryResolver.findToolOnPath("gnuplot");
        if (gnuplot == null) {
            return false;
        }
        String script;
        try {
            script = Files.readString(input, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.fine("Couldn't read the gnuplot script: {0}", e.getMessage());
            return false;
        }
        for (String terminal : List.of("pngcairo", "png")) {
            Path wrapper = null;
            try {
                wrapper = Files.createTempFile("beanbot-plot-", ".gp");
                String header = "set terminal " + terminal + " size " + PLOT_WIDTH + ","
                        + PLOT_HEIGHT + "\n"
                        + "set output '" + output.toString().replace("'", "''") + "'\n";
                Files.writeString(wrapper, header + script, StandardCharsets.UTF_8);
                if (run(List.of(gnuplot, wrapper.toString()))) {
                    return true;
                }
            } catch (IOException e) {
                LOG.fine("Couldn't write the gnuplot wrapper: {0}", e.getMessage());
            } finally {
                delete(wrapper);
            }
        }
        return false;
    }

    private static boolean convertSvg(Path input, Path output, int width) {
        String rsvg = BinaryResolver.findToolOnPath("rsvg-convert");
        if (rsvg != null && run(List.of(rsvg,
                "--width", Integer.toString(width),
                "--output", output.toString(), input.toString()))) {
            return true;
        }
        String inkscape = BinaryResolver.findToolOnPath("inkscape");
        if (inkscape != null && run(List.of(inkscape,
                "--export-type=png", "--export-filename=" + output,
                "--export-width=" + width, input.toString()))) {
            return true;
        }
        return convertSvgWithImageMagick(input, output, width);
    }

    /** Last-resort SVG fallback; some distributions' policy.xml blocks the SVG coder. */
    private static boolean convertSvgWithImageMagick(Path input, Path output, int width) {
        String tool = imageMagickTool();
        if (tool == null) {
            return false;
        }
        return run(List.of(tool, "-background", "none", input.toString(),
                "-resize", width + "x", output.toString()));
    }

    /** Decodes WebP at its native size: {@code dwebp} first, then ImageMagick. */
    private static boolean convertWebp(Path input, Path output) {
        String dwebp = BinaryResolver.findToolOnPath("dwebp");
        if (dwebp != null && run(List.of(dwebp, "-quiet", input.toString(),
                "-o", output.toString()))) {
            return true;
        }
        return convertWebpWithImageMagick(input, output);
    }

    private static boolean convertWebpWithImageMagick(Path input, Path output) {
        String tool = imageMagickTool();
        return tool != null && run(List.of(tool, input.toString(), output.toString()));
    }

    /** ImageMagick 7 ({@code magick}) or its 6-era {@code convert} alias. */
    private static String imageMagickTool() {
        String tool = BinaryResolver.findToolOnPath("magick");
        return tool != null ? tool : BinaryResolver.findToolOnPath("convert");
    }

    /** ImageMagick-only WebP conversion; package-visible so the alternate path is testable. */
    static BufferedImage rasterizeWebpWithImageMagick(byte[] payload) {
        if (payload == null || payload.length == 0) {
            return null;
        }
        return rasterize(payload, ".webp", ExternalRasterizer::convertWebpWithImageMagick);
    }

    private interface Conversion {
        boolean convert(Path input, Path output);
    }

    /** Runs one converter over a temp copy of {@code payload} and reads the PNG result. */
    private static BufferedImage rasterize(byte[] payload, String suffix, Conversion conversion) {
        Path input = null;
        Path output = null;
        try {
            input = Files.createTempFile("beanbot-image-", suffix);
            output = Files.createTempFile("beanbot-image-", ".png");
            Files.write(input, payload);
            return conversion.convert(input, output) ? ImageIO.read(output.toFile()) : null;
        } catch (IOException | RuntimeException e) {
            LOG.fine("Image rasterization failed: {0}", e.getMessage());
            return null;
        } finally {
            delete(input);
            delete(output);
        }
    }

    /** Runs the converter to completion; false when the binary is missing, times out or fails. */
    private static boolean run(List<String> command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                LOG.fine("Image converter timed out: {0}", command.get(0));
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            LOG.fine("Image converter not available: {0}", command.get(0));
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    private static void delete(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            LOG.fine("Couldn't delete temporary image file {0}: {1}", file, e.getMessage());
        }
    }
}
