package github.anandb.netbeans.ui.components.messagebubble;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.ui.rendering.HtmlContentPreparer;

class LatexMathRendererTest {

    @Test
    void documentWrapsDisplayAndInlineMath() {
        String display = LatexMathRenderer.document("\\frac{1}{2}", true);
        assertTrue(display.contains("\\[\\frac{1}{2}\\]"), display);
        assertTrue(display.contains("\\usepackage{amsmath,amssymb}"), display);
        assertTrue(display.contains("\\pagestyle{empty}"), display);

        String inline = LatexMathRenderer.document("x^2", false);
        assertTrue(inline.contains("$x^2$"), inline);
    }

    @Test
    void mathIsSlightlyLargerThanTheChatFont() {
        assertTrue(LatexMathRenderer.dpi(14, true) > 14 * 96 / 12,
                "dpi=" + LatexMathRenderer.dpi(14, true));
        assertTrue(LatexMathRenderer.dpi(14, true) < 14 * 96 / 12 * 1.5,
                "dpi=" + LatexMathRenderer.dpi(14, true));
        assertEquals(Math.round(14 * 96 / 12f), LatexMathRenderer.dpi(14, false),
                "inline math renders at body size");
    }

    @Test
    void literalFallbackKeepsTheDollarNotation() {
        assertEquals("$$", LatexMathRenderer.markup("", false, 14, Color.BLACK, () -> { }));
        assertEquals("$x^2$", LatexMathRenderer.markup("x^2", false, 14, null, () -> { }));
    }

    @Test
    void mathJaxSvgScalesExLengthsAndUsesTheThemeColor() {
        String svg = "<svg width=\"10.5ex\" height=\"2ex\" style=\"vertical-align: -0.5ex;\">"
                + "<g stroke=\"currentColor\" fill=\"currentColor\"></g></svg>";

        String prepared = LatexMathRenderer.prepareMathJaxSvg(svg, new Color(0xFF112233), 7);

        assertTrue(prepared.contains("width=\"73.500px\""), prepared);
        assertTrue(prepared.contains("height=\"14.000px\""), prepared);
        assertTrue(prepared.contains("vertical-align: -3.500px;"), prepared);
        assertTrue(prepared.contains("#112233"), prepared);
        assertTrue(!prepared.contains("currentColor"), prepared);
    }

    @Test
    void mathJaxExStaysAtBodySizeInlineAndScalesDisplay() {
        assertEquals(6, LatexMathRenderer.mathJaxEx(14, false));
        assertTrue(LatexMathRenderer.mathJaxEx(14, true) > LatexMathRenderer.mathJaxEx(14, false));
    }

    @Test
    void rendersWhenTexIsInstalled() {
        assumeTrue(LatexMathRenderer.isAvailable(), "latex and dvipng are not installed");

        BufferedImage image = LatexMathRenderer.renderImage("E = mc^2", false, 14, Color.BLACK);

        assertNotNull(image);
        assertTrue(image.getWidth() > 10, "width=" + image.getWidth());
        assertTrue(image.getHeight() > 5, "height=" + image.getHeight());
    }

    @Test
    void rejectedFormulaFallsBackInsteadOfThrowing() {
        assumeTrue(LatexMathRenderer.isAvailable(), "latex and dvipng are not installed");

        assertNull(LatexMathRenderer.renderImage("\\definitelyNotACommand{x}", false, 14,
                Color.BLACK));
    }

    @Test
    void mathUsesTheRequestedColor() {
        assumeTrue(LatexMathRenderer.isAvailable(), "latex and dvipng are not installed");

        BufferedImage image = LatexMathRenderer.renderImage("x", false, 20, Color.RED);

        assertNotNull(image);
        assertTrue(containsRedInk(image), "no red pixel found");
    }

    @Test
    void renderedFormulaBecomesAnInlineImage() {
        assumeTrue(LatexMathRenderer.isAvailable(), "latex and dvipng are not installed");

        // First call schedules the render and keeps the literal text, also when a cache from
        // an earlier run exists (the in-memory ready map starts empty).
        String first = LatexMathRenderer.markup("a^2+b^2", false, 14, Color.BLACK, () -> { });
        assertTrue(first.equals("$a^2+b^2$") || first.startsWith("<img"), first);
    }

    @Test
    void inlineImageMarkupSurvivesMarkdownParsing() {
        String markdown = "energy "
                + "<img src='file:///tmp/beanbot-math-test.png' align='middle'> where";

        String html = HtmlContentPreparer.htmlFor(markdown);

        assertTrue(html.contains("<img src='file:///tmp/beanbot-math-test.png'"), html);
    }

    @Test
    void rendersAndServesInlineImageMarkup() throws Exception {
        assumeTrue(LatexMathRenderer.isAvailable(), "latex and dvipng are not installed");
        long deadline = System.currentTimeMillis() + 5000;
        String markup = "";

        while (System.currentTimeMillis() < deadline) {
            markup = LatexMathRenderer.markup("\\sqrt{2}", false, 14, Color.BLACK, () -> { });
            if (markup.startsWith("<img")) {
                break;
            }
            Thread.sleep(50);
        }

        assertTrue(markup.startsWith("<img"), markup);
        assertTrue(markup.contains("beanbot-math-"), markup);
        assertTrue(markup.contains("align='middle'"), markup);
    }

    @Test
    void markupReturnsReadyEntryWithoutTouchingFilesystemAndBoundsCache() {
        LatexMathRenderer.clearCachesForTest();
        LatexMathRenderer.setAvailableForTest(Boolean.TRUE);
        try {
            // A non-existent path proves markup() serves READY directly without Files.isRegularFile on EDT.
            Path phantom = Path.of("/nonexistent-dir-should-not-stat/beanbot-math-phantom.png");
            String key = LatexMathRenderer.cacheName("x+y", false, 14, Color.BLACK);
            LatexMathRenderer.putReadyForTest(key, phantom);

            String result = LatexMathRenderer.markup("x+y", false, 14, Color.BLACK, () -> { });
            assertTrue(result.contains("beanbot-math-phantom.png"),
                    "READY entry must be served without EDT filesystem stat: " + result);

            for (int i = 0; i < LatexMathRenderer.MAX_CACHE_ENTRIES + 100; i++) {
                LatexMathRenderer.putReadyForTest("k-" + i, phantom);
            }
            assertTrue(LatexMathRenderer.readyCacheSizeForTest() <= LatexMathRenderer.MAX_CACHE_ENTRIES,
                    "READY cache must remain bounded by MAX_CACHE_ENTRIES");
        } finally {
            LatexMathRenderer.clearCachesForTest();
            LatexMathRenderer.setAvailableForTest(null);
        }
    }

    private static boolean containsRedInk(BufferedImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int argb = image.getRGB(x, y);
                int alpha = argb >>> 24;
                int red = (argb >> 16) & 0xFF;
                int green = (argb >> 8) & 0xFF;
                int blue = argb & 0xFF;
                if (alpha > 200 && red > 150 && green < 80 && blue < 80) {
                    return true;
                }
            }
        }
        return false;
    }
}
