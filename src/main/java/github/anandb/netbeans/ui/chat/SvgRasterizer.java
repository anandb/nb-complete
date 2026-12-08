package github.anandb.netbeans.ui.chat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import github.anandb.netbeans.support.Logger;

/**
 * Rasterizes an SVG payload with an external converter when one is on PATH:
 * {@code rsvg-convert} first, {@code inkscape} second. Runs on the caller's background
 * thread and returns {@code null} when neither tool exists or the conversion fails.
 */
final class SvgRasterizer {

    private static final Logger LOG = Logger.from(SvgRasterizer.class);
    private static final long TIMEOUT_SECONDS = 5;

    private SvgRasterizer() {}

    /** True when {@code mimeType} denotes SVG (e.g. {@code image/svg+xml}). */
    static boolean isSvg(String mimeType) {
        return mimeType != null
                && mimeType.regionMatches(true, 0, "image/svg", 0, "image/svg".length());
    }

    /** Rasterizes at {@code width}, keeping the SVG's aspect ratio. */
    static BufferedImage rasterize(byte[] svg, int width) {
        if (svg == null || svg.length == 0 || width <= 0) {
            return null;
        }
        Path svgFile = null;
        Path pngFile = null;
        try {
            svgFile = Files.createTempFile("beanbot-image-", ".svg");
            pngFile = Files.createTempFile("beanbot-image-", ".png");
            Files.write(svgFile, svg);
            boolean converted = run(List.of("rsvg-convert",
                    "--width", Integer.toString(width),
                    "--output", pngFile.toString(), svgFile.toString()))
                    || run(List.of("inkscape",
                    "--export-type=png", "--export-filename=" + pngFile,
                    "--export-width=" + width, svgFile.toString()));
            return converted ? ImageIO.read(pngFile.toFile()) : null;
        } catch (IOException | RuntimeException e) {
            LOG.fine("SVG rasterization failed: {0}", e.getMessage());
            return null;
        } finally {
            delete(svgFile);
            delete(pngFile);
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
                LOG.fine("SVG converter timed out: {0}", command.get(0));
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            LOG.fine("SVG converter not available: {0}", command.get(0));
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
