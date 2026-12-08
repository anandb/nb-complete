package github.anandb.netbeans.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class SvgRasterizerTest {

    private static final String SVG = "<svg xmlns='http://www.w3.org/2000/svg' width='100' height='50'>"
            + "<rect width='100' height='50' fill='#3366cc'/></svg>";

    @Test
    void convertsAtTheRequestedWidthKeepingAspectRatio() {
        assumeTrue(converterAvailable(), "no rsvg-convert or inkscape on PATH");

        BufferedImage image = SvgRasterizer.rasterize(SVG.getBytes(StandardCharsets.UTF_8), 300);

        assertNotNull(image, "the converter produced no image");
        assertEquals(300, image.getWidth());
        assertEquals(150, image.getHeight());
    }

    @Test
    void recognizesSvgMimeTypes() {
        assertTrue(SvgRasterizer.isSvg("image/svg+xml"));
        assertTrue(SvgRasterizer.isSvg("IMAGE/SVG+XML"));
        assertFalse(SvgRasterizer.isSvg("image/png"));
        assertFalse(SvgRasterizer.isSvg(null));
    }

    private static boolean converterAvailable() {
        return available("rsvg-convert") || available("inkscape");
    }

    private static boolean available(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder(command, "--version")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            return process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException e) {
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
}
