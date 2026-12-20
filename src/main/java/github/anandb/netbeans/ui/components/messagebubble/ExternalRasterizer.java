package github.anandb.netbeans.ui.components.messagebubble;

import java.awt.Dimension;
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
import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TempImageDir;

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

    private static final Pattern GRAPHVIZ_LAYOUT = Pattern.compile(
            "layout\\s*=\\s*\"?("
                    + String.join("|", ExternalToolAvailability.GRAPHVIZ_ENGINES) + ")\\b",
            Pattern.CASE_INSENSITIVE);

    /** The root {@code <svg>} start tag, the only place intrinsic dimensions are declared. */
    private static final Pattern SVG_ROOT = Pattern.compile("<svg\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    /** One quoted attribute of that tag. */
    private static final Pattern SVG_ATTRIBUTE = Pattern.compile(
            "([A-Za-z_:][-A-Za-z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    /** An SVG length with an optional CSS unit. */
    private static final Pattern SVG_LENGTH = Pattern.compile(
            "([+-]?(?:\\d+\\.?\\d*|\\.\\d+))\\s*([a-zA-Z%]*)");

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

    /** Rasterization outcome carrying either the decoded image or a user-facing failure reason. */
    record Result(BufferedImage image, String failureReason) {
    }

    /**
     * Rasterizes {@code payload}; the bubble scales the result down for display. SVG is the
     * exception: a vector has no raster size of its own, so it renders at exactly
     * {@code width}×{@code height} when both are positive, or at {@code width} keeping the
     * file's aspect ratio when {@code height} is not. The original SVG is what "open in
     * browser" shows.
     */
    static BufferedImage rasterize(String mimeType, byte[] payload, int width, int height) {
        return rasterizeWithReason(mimeType, payload, width, height).image();
    }

    /**
     * Like {@link #rasterize}, but distinguishes a missing converter binary (returning an
     * install hint naming the optional tool) from a conversion failure.
     */
    static Result rasterizeWithReason(String mimeType, byte[] payload, int width, int height) {
        if (payload == null || payload.length == 0 || width <= 0) {
            return new Result(null, "unsupported format");
        }
        if (isSvg(mimeType)) {
            return rasterize(mimeType, payload, ".svg", (input, output) ->
                    convertSvg(input, output, width, Math.max(0, height)));
        }
        if (isWebp(mimeType)) {
            return rasterize(mimeType, payload, ".webp", ExternalRasterizer::convertWebp);
        }
        if (isGraphviz(mimeType)) {
            return rasterize(mimeType, payload, ".dot", ExternalRasterizer::convertGraphviz);
        }
        if (isGnuplot(mimeType)) {
            return rasterize(mimeType, payload, ".gp", ExternalRasterizer::convertGnuplot);
        }
        return new Result(null, "unsupported format");
    }

    /** User-facing fallback message naming the optional tool(s) needed for {@code mimeType}. */
    static String missingToolReason(String mimeType) {
        if (isSvg(mimeType)) {
            return "install rsvg-convert (librsvg), inkscape, or ImageMagick to render inline";
        }
        if (isWebp(mimeType)) {
            return "install dwebp (libwebp) or ImageMagick to render inline";
        }
        if (isGraphviz(mimeType)) {
            return "install graphviz (dot) to render inline";
        }
        if (isGnuplot(mimeType)) {
            return "install gnuplot to render inline";
        }
        return "unsupported format";
    }

    /**
     * Intrinsic size of an SVG: the root {@code width}/{@code height} attributes, completed
     * from the {@code viewBox} when only one side is given, and the {@code viewBox} alone when
     * neither is. Absolute units convert to pixels; a percentage or relative unit counts as
     * missing. Returns {@code null} when the file declares no usable size.
     */
    static Dimension svgSize(byte[] payload) {
        if (payload == null || payload.length == 0) {
            return null;
        }
        Matcher root = SVG_ROOT.matcher(new String(payload, StandardCharsets.UTF_8));
        if (!root.find()) {
            return null;
        }
        String width = null;
        String height = null;
        String viewBox = null;
        Matcher attribute = SVG_ATTRIBUTE.matcher(root.group());
        while (attribute.find()) {
            String value = attribute.group(2) != null ? attribute.group(2) : attribute.group(3);
            switch (attribute.group(1).toLowerCase(Locale.ROOT)) {
                case "width" -> width = value;
                case "height" -> height = value;
                case "viewbox" -> viewBox = value;
                default -> { }
            }
        }
        double w = lengthPx(width);
        double h = lengthPx(height);
        Dimension box = viewBoxSize(viewBox);
        if (w <= 0 || h <= 0) {
            if (box == null) {
                return null;
            }
            if (w > 0) {
                h = box.height * (w / box.width);
            } else if (h > 0) {
                w = box.width * (h / box.height);
            } else {
                w = box.width;
                h = box.height;
            }
        }
        return new Dimension(Math.max(1, (int) Math.round(w)), Math.max(1, (int) Math.round(h)));
    }

    /** Length in CSS pixels, or -1 for a missing, non-absolute or non-positive value. */
    private static double lengthPx(String value) {
        if (value == null) {
            return -1;
        }
        Matcher matcher = SVG_LENGTH.matcher(value.trim());
        if (!matcher.matches()) {
            return -1;
        }
        double number;
        try {
            number = Double.parseDouble(matcher.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
        if (!(number > 0)) {
            return -1;
        }
        return switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
            case "", "px" -> number;
            case "pt" -> number * 96 / 72;
            case "pc" -> number * 16;
            case "mm" -> number * 96 / 25.4;
            case "cm" -> number * 96 / 2.54;
            case "in" -> number * 96;
            default -> -1;
        };
    }

    /** Width and height from a four-number {@code viewBox}, or null when it is not one. */
    private static Dimension viewBoxSize(String viewBox) {
        if (viewBox == null) {
            return null;
        }
        String[] parts = viewBox.trim().split("[\\s,]+");
        if (parts.length != 4) {
            return null;
        }
        try {
            double width = Double.parseDouble(parts[2]);
            double height = Double.parseDouble(parts[3]);
            if (width > 0 && height > 0) {
                return new Dimension((int) Math.round(width), (int) Math.round(height));
            }
        } catch (NumberFormatException e) {
            // Not a usable viewBox; the caller falls back to the bubble width.
        }
        return null;
    }

    /**
     * Runs the Graphviz engine a {@code layout=} attribute names (default {@code dot}),
     * falling back to the first engine on PATH when that binary is missing.
     */
    private static Outcome convertGraphviz(Path input, Path output) {
        byte[] dot;
        try {
            dot = Files.readAllBytes(input);
        } catch (IOException e) {
            LOG.fine("Couldn't read the Graphviz source: {0}", e.getMessage());
            return Outcome.FAILED;
        }
        String tool = BinaryResolver.findToolOnPath(graphvizEngine(dot));
        if (tool == null) {
            for (String engine : ExternalToolAvailability.GRAPHVIZ_ENGINES) {
                tool = BinaryResolver.findToolOnPath(engine);
                if (tool != null) {
                    break;
                }
            }
        }
        if (tool == null) {
            return Outcome.TOOL_MISSING;
        }
        return run(List.of(tool, "-Tpng", input.toString(), "-o", output.toString()))
                ? Outcome.OK : Outcome.FAILED;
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
    private static Outcome convertGnuplot(Path input, Path output) {
        String gnuplot = BinaryResolver.findToolOnPath(ExternalToolAvailability.GNUPLOT_TOOL);
        if (gnuplot == null) {
            return Outcome.TOOL_MISSING;
        }
        String script;
        try {
            script = Files.readString(input, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.fine("Couldn't read the gnuplot script: {0}", e.getMessage());
            return Outcome.FAILED;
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
                    return Outcome.OK;
                }
            } catch (IOException e) {
                LOG.fine("Couldn't write the gnuplot wrapper: {0}", e.getMessage());
            } finally {
                delete(wrapper);
            }
        }
        return Outcome.FAILED;
    }

    private static Outcome convertSvg(Path input, Path output, int width, int height) {
        String widthArg = Integer.toString(width);
        String heightArg = height > 0 ? Integer.toString(height) : null;
        boolean foundAny = false;
        String rsvg = BinaryResolver.findToolOnPath("rsvg-convert");
        if (rsvg != null) {
            foundAny = true;
            List<String> command = heightArg == null
                    ? List.of(rsvg, "--width", widthArg, "--output", output.toString(),
                            input.toString())
                    : List.of(rsvg, "--width", widthArg, "--height", heightArg,
                            "--output", output.toString(), input.toString());
            if (run(command)) {
                return Outcome.OK;
            }
        }
        String inkscape = BinaryResolver.findToolOnPath("inkscape");
        if (inkscape != null) {
            foundAny = true;
            List<String> command = heightArg == null
                    ? List.of(inkscape, "--export-type=png",
                            "--export-filename=" + output, "--export-width=" + widthArg,
                            input.toString())
                    : List.of(inkscape, "--export-type=png",
                            "--export-filename=" + output, "--export-width=" + widthArg,
                            "--export-height=" + heightArg, input.toString());
            if (run(command)) {
                return Outcome.OK;
            }
        }
        Outcome magick = convertSvgWithImageMagick(input, output, width, height);
        if (magick == Outcome.OK) {
            return Outcome.OK;
        }
        return (foundAny || magick == Outcome.FAILED) ? Outcome.FAILED : Outcome.TOOL_MISSING;
    }

    /** Last-resort SVG fallback; some distributions' policy.xml blocks the SVG coder. */
    private static Outcome convertSvgWithImageMagick(Path input, Path output, int width,
            int height) {
        String tool = imageMagickTool();
        if (tool == null) {
            return Outcome.TOOL_MISSING;
        }
        String geometry = height > 0 ? width + "x" + height : width + "x";
        return run(List.of(tool, "-background", "none", input.toString(),
                "-resize", geometry, output.toString())) ? Outcome.OK : Outcome.FAILED;
    }

    /** Decodes WebP at its native size: {@code dwebp} first, then ImageMagick. */
    private static Outcome convertWebp(Path input, Path output) {
        boolean foundAny = false;
        String dwebp = BinaryResolver.findToolOnPath("dwebp");
        if (dwebp != null) {
            foundAny = true;
            if (run(List.of(dwebp, "-quiet", input.toString(), "-o", output.toString()))) {
                return Outcome.OK;
            }
        }
        Outcome magick = convertWebpWithImageMagick(input, output);
        if (magick == Outcome.OK) {
            return Outcome.OK;
        }
        return (foundAny || magick == Outcome.FAILED) ? Outcome.FAILED : Outcome.TOOL_MISSING;
    }

    private static Outcome convertWebpWithImageMagick(Path input, Path output) {
        String tool = imageMagickTool();
        if (tool == null) {
            return Outcome.TOOL_MISSING;
        }
        return run(List.of(tool, input.toString(), output.toString())) ? Outcome.OK : Outcome.FAILED;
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
        return rasterize("image/webp", payload, ".webp",
                ExternalRasterizer::convertWebpWithImageMagick).image();
    }

    private enum Outcome {
        OK, TOOL_MISSING, FAILED
    }

    private interface Conversion {
        Outcome convert(Path input, Path output);
    }

    /** Runs one converter over a temp copy of {@code payload} and reads the PNG result. */
    private static Result rasterize(String mimeType, byte[] payload, String suffix,
            Conversion conversion) {
        Path input = null;
        Path output = null;
        try {
            Path imageDir = TempImageDir.ensureCreated();
            input = Files.createTempFile(imageDir, "beanbot-image-", suffix);
            output = Files.createTempFile(imageDir, "beanbot-image-", ".png");
            Files.write(input, payload);
            Outcome outcome = conversion.convert(input, output);
            if (outcome == Outcome.TOOL_MISSING) {
                return new Result(null, missingToolReason(mimeType));
            }
            if (outcome != Outcome.OK) {
                return new Result(null, "conversion failed");
            }
            BufferedImage image = ImageIO.read(output.toFile());
            return image != null ? new Result(image, null) : new Result(null, "conversion failed");
        } catch (IOException | RuntimeException e) {
            LOG.fine("Image rasterization failed: {0}", e.getMessage());
            return new Result(null, "conversion failed");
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
