package github.anandb.netbeans.ui.components.messagebubble;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import github.anandb.netbeans.support.BinaryResolver;

class ExternalRasterizerTest {

    private static final String SVG = "<svg xmlns='http://www.w3.org/2000/svg' width='100' height='50'>"
            + "<rect width='100' height='50' fill='#3366cc'/></svg>";

    /** 100×50 lossless WebP (VP8L). */
    private static final String WEBP_LOSSLESS =
            "UklGRkoAAABXRUJQVlA4TD0AAAAvY0AMALkyRPQ/dhHR/4Ditm0jItky+49ztH2VINsWd+f6IIfatA0Yp0y"
            + "+pF5ExHT3AkzIDJLnuLMo338FAA==";

    /** 100×50 lossy WebP (VP8). */
    private static final String WEBP_LOSSY =
            "UklGRuYAAABXRUJQVlA4INoAAADQBgCdASpkADIAPm0ulEeyNKShI3VdapANiWUGgYSbBi1/QBQXJMZGsOlJ"
            + "re8wMbCJ52wMbLztD2wZOwzSfGAA/ukMrR7d0Rf/nEv/YH+83nZ/x/vFH2hQmYyVNwsKgD3IkcU2kz5CR"
            + "CnxGe4pJllLk89aIcmSDHZ3NQENRMhqsEKNL+9alE286Ov2nxvyyM+xb6DK1Jk0U3g6i1RiES0ZFLwIi8"
            + "/cihOnr/P6cN+j7iBzEnou6/k1zMl4168fv0lxaGYqPDpMlL/Beq2Kb9h9Fm9ZAt+2SU6AAA==";

    @Test
    void convertsSvgAtTheRequestedWidthKeepingAspectRatio() {
        assumeTrue(available("rsvg-convert") || available("inkscape"),
                "no rsvg-convert or inkscape on PATH");

        BufferedImage image = ExternalRasterizer.rasterize(
                "image/svg+xml", SVG.getBytes(StandardCharsets.UTF_8), 300, 0);

        assertNotNull(image, "the converter produced no image");
        assertEquals(300, image.getWidth());
        assertEquals(150, image.getHeight());
    }

    @Test
    void convertsSvgAtTheExactRequestedSize() {
        assumeTrue(available("rsvg-convert") || available("inkscape"),
                "no rsvg-convert or inkscape on PATH");

        BufferedImage image = ExternalRasterizer.rasterize(
                "image/svg+xml", SVG.getBytes(StandardCharsets.UTF_8), 256, 128);

        assertNotNull(image, "the converter produced no image");
        assertEquals(256, image.getWidth());
        assertEquals(128, image.getHeight());
    }

    @Test
    void svgSizeComesFromTheRootWidthAndHeight() {
        assertEquals(new Dimension(100, 50),
                ExternalRasterizer.svgSize(SVG.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void svgSizeFallsBackToTheViewBox() {
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 12'>"
                + "<rect width='24' height='12'/></svg>";

        assertEquals(new Dimension(24, 12),
                ExternalRasterizer.svgSize(svg.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void svgPercentageSidesFallBackToTheViewBox() {
        String svg = "<svg width='100%' height='100%' viewBox='0 0 24 12'></svg>";

        assertEquals(new Dimension(24, 12),
                ExternalRasterizer.svgSize(svg.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void svgSizeConvertsAbsoluteUnits() {
        String svg = "<svg width='1in' height='2.54cm'></svg>";

        assertEquals(new Dimension(96, 96),
                ExternalRasterizer.svgSize(svg.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void svgWithoutAUsableSizeIsUnknown() {
        assertNull(ExternalRasterizer.svgSize(
                "<svg xmlns='http://www.w3.org/2000/svg'><rect/></svg>"
                        .getBytes(StandardCharsets.UTF_8)));
        assertNull(ExternalRasterizer.svgSize(null));
    }

    @Test
    void decodesWebpAtItsNativeSize() {
        assumeTrue(available("dwebp"), "no dwebp on PATH");
        byte[] payload = webp(WEBP_LOSSY);

        BufferedImage nativeSize = ExternalRasterizer.rasterize("image/webp", payload, 50, 0);
        assertNotNull(nativeSize, "dwebp produced no image");
        assertEquals(100, nativeSize.getWidth(), "the bubble scales display, not the decode");
        assertEquals(50, nativeSize.getHeight());
    }

    @Test
    void imagemagickIsAnAlternateWebpConverter() {
        assumeTrue(available("magick") || available("convert"), "no ImageMagick on PATH");

        BufferedImage nativeSize = ExternalRasterizer.rasterizeWebpWithImageMagick(webp(WEBP_LOSSY));
        assertNotNull(nativeSize, "ImageMagick produced no image");
        assertEquals(100, nativeSize.getWidth());
        assertEquals(50, nativeSize.getHeight());
    }

    @Test
    void rendersGraphvizDotSource() {
        assumeTrue(available("dot"), "no Graphviz on PATH");

        BufferedImage image = ExternalRasterizer.rasterize("text/vnd.graphviz",
                "digraph G { a -> b }\n".getBytes(StandardCharsets.UTF_8), 300, 0);

        assertNotNull(image, "Graphviz produced no image");
        assertTrue(image.getWidth() > 0 && image.getHeight() > 0);
    }

    @Test
    void graphvizEngineFollowsTheLayoutAttribute() {
        byte[] neato = "digraph { layout=neato; a -> b }".getBytes(StandardCharsets.UTF_8);
        byte[] plain = "digraph { a -> b }".getBytes(StandardCharsets.UTF_8);

        assertEquals("neato", ExternalRasterizer.graphvizEngine(neato));
        assertEquals("dot", ExternalRasterizer.graphvizEngine(plain));
    }

    @Test
    void rendersGnuplotScriptAtFullPlotSize() {
        assumeTrue(available("gnuplot"), "no gnuplot on PATH");

        BufferedImage image = ExternalRasterizer.rasterize("text/x-gnuplot",
                "plot sin(x)\n".getBytes(StandardCharsets.UTF_8), 300, 0);

        assertNotNull(image, "gnuplot produced no image");
        assertEquals(1024, image.getWidth());
        assertEquals(768, image.getHeight());
    }

    @Test
    void recognizesExternalMimeTypes() {
        assertTrue(ExternalRasterizer.supports("image/svg+xml"));
        assertTrue(ExternalRasterizer.supports("IMAGE/SVG+XML"));
        assertTrue(ExternalRasterizer.supports("image/webp"));
        assertTrue(ExternalRasterizer.supports("text/vnd.graphviz"));
        assertTrue(ExternalRasterizer.supports("text/x-graphviz"));
        assertTrue(ExternalRasterizer.supports("text/x-gnuplot"));
        assertTrue(ExternalRasterizer.isWebp("IMAGE/WEBP"));
        assertFalse(ExternalRasterizer.supports("image/png"));
        assertFalse(ExternalRasterizer.supports(null));
    }

    @Test
    void missingToolReasonNamesOptionalPackagePerFormat() {
        assertTrue(ExternalRasterizer.missingToolReason("image/svg+xml").contains("rsvg-convert"));
        assertTrue(ExternalRasterizer.missingToolReason("image/webp").contains("dwebp"));
        assertTrue(ExternalRasterizer.missingToolReason("text/vnd.graphviz").contains("graphviz"));
        assertTrue(ExternalRasterizer.missingToolReason("text/x-graphviz").contains("graphviz"));
        assertTrue(ExternalRasterizer.missingToolReason("text/x-gnuplot").contains("gnuplot"));
        assertEquals("unsupported format", ExternalRasterizer.missingToolReason("image/png"));
    }

    @Test
    void rasterizeWithReasonReportsInstallHintWhenConvertersAreAbsent() {
        try (MockedStatic<BinaryResolver> resolver = Mockito.mockStatic(BinaryResolver.class)) {
            resolver.when(() -> BinaryResolver.findToolOnPath(Mockito.anyString())).thenReturn(null);

            ExternalRasterizer.Result dot = ExternalRasterizer.rasterizeWithReason(
                    "text/vnd.graphviz", "digraph G { a -> b }".getBytes(StandardCharsets.UTF_8), 300, 0);
            ExternalRasterizer.Result plot = ExternalRasterizer.rasterizeWithReason(
                    "text/x-gnuplot", "plot sin(x)".getBytes(StandardCharsets.UTF_8), 300, 0);
            ExternalRasterizer.Result svg = ExternalRasterizer.rasterizeWithReason(
                    "image/svg+xml", SVG.getBytes(StandardCharsets.UTF_8), 300, 0);
            ExternalRasterizer.Result webp = ExternalRasterizer.rasterizeWithReason(
                    "image/webp", webp(WEBP_LOSSLESS), 300, 0);

            assertNull(dot.image());
            assertTrue(dot.failureReason().contains("graphviz"));
            assertNull(plot.image());
            assertTrue(plot.failureReason().contains("gnuplot"));
            assertNull(svg.image());
            assertTrue(svg.failureReason().contains("rsvg-convert"));
            assertNull(webp.image());
            assertTrue(webp.failureReason().contains("dwebp"));
        }
    }

    private static byte[] webp(String base64) {
        return Base64.getDecoder().decode(base64);
    }

    private static boolean available(String command) {
        // dwebp accepts only -version, Graphviz only -V; the others take --version.
        return versionAccepted(command, "--version") || versionAccepted(command, "-version")
                || versionAccepted(command, "-V");
    }

    private static boolean versionAccepted(String command, String flag) {
        Process process = null;
        try {
            process = new ProcessBuilder(command, flag)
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
