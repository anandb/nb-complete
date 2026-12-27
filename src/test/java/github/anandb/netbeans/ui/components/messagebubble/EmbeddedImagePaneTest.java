package github.anandb.netbeans.ui.components.messagebubble;



import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.swing.Icon;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.TempImageDir;
import github.anandb.netbeans.ui.TestUiUtils;

class EmbeddedImagePaneTest {

    @Test
    void wideImageShrinksToTheAvailableBubbleWidth() {
        assertEquals(new Dimension(600, 300), EmbeddedImagePane.fittedSize(2000, 1000, 600));
    }

    @Test
    void smallImageIsNeverUpscaled() {
        assertEquals(new Dimension(400, 200), EmbeddedImagePane.fittedSize(400, 200, 600));
    }

    @Test
    void decodedSizeIsKeptBeforeTheFirstLayout() {
        assertEquals(new Dimension(1024, 512), EmbeddedImagePane.fittedSize(1024, 512, 0));
    }

    @Test
    void smallSvgEnlargesItsShorterSideTo256() {
        assertEquals(new Dimension(256, 256),
                EmbeddedImagePane.svgTargetSize(new Dimension(32, 32), 600));
        assertEquals(new Dimension(640, 256),
                EmbeddedImagePane.svgTargetSize(new Dimension(100, 40), 1000));
    }

    @Test
    void enlargedSvgStillShrinksToTheBubbleWidth() {
        // 100×40 -> shorter side 40 -> 256 gives 640×256, then the 600 bubble caps it.
        assertEquals(new Dimension(600, 240),
                EmbeddedImagePane.svgTargetSize(new Dimension(100, 40), 600));
    }

    @Test
    void svgWiderThanTheBubbleFitsByItsLongerSide() {
        assertEquals(new Dimension(600, 300),
                EmbeddedImagePane.svgTargetSize(new Dimension(800, 400), 600));
        assertEquals(new Dimension(300, 600),
                EmbeddedImagePane.svgTargetSize(new Dimension(400, 800), 600));
    }

    @Test
    void svgAtLeast256OnOneSideKeepsItsSizeInsideTheBubble() {
        assertEquals(new Dimension(400, 100),
                EmbeddedImagePane.svgTargetSize(new Dimension(400, 100), 600));
    }

    @Test
    void fitWidthMakesTheLongerSideTheBubbleWidth() {
        assertEquals(new Dimension(600, 300), EmbeddedImagePane.fitWidthSize(2000, 1000, 600));
        assertEquals(new Dimension(300, 600), EmbeddedImagePane.fitWidthSize(400, 800, 600));
    }

    @Test
    void fitWidthEnlargesASmallImage() {
        assertEquals(new Dimension(600, 240), EmbeddedImagePane.fitWidthSize(100, 40, 600));
        assertEquals(new Dimension(600, 600), EmbeddedImagePane.fitWidthSize(32, 32, 600));
    }

    @Test
    void fitWidthBeforeTheFirstLayoutKeepsTheDecodedSize() {
        assertEquals(new Dimension(300, 200), EmbeddedImagePane.fitWidthSize(300, 200, 0));
    }

    @Test
    void svgIconWithA32PixelBoxBecomes256() {
        byte[] icon = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 32'></svg>"
                .getBytes(StandardCharsets.UTF_8);

        assertEquals(new Dimension(256, 256),
                EmbeddedImagePane.svgTargetSize(ExternalRasterizer.svgSize(icon), 600));
    }

    @Test
    void svgWithoutAnIntrinsicSizeRendersAtTheBubbleWidth() {
        assertNull(EmbeddedImagePane.svgTargetSize(null, 600));
        assertNull(EmbeddedImagePane.svgTargetSize(new Dimension(0, 0), 600));
    }

    @Test
    void fitWidthMenuActionScalesTheLongerSideToTheBubbleWidth() throws Exception {
        TestUiUtils.setupTestUIManager();
        BufferedImage raster = new BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(raster, "png", png);
        String data = Base64.getEncoder().encodeToString(png.toByteArray());

        EmbeddedImagePane[] pane = new EmbeddedImagePane[1];
        JPanel[] parent = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            pane[0] = new EmbeddedImagePane("image/png", data);
            parent[0] = new JPanel(new BorderLayout());
            parent[0].add(pane[0], BorderLayout.CENTER);
            // 624 px parent - 24 px horizontal insets = a 600 px bubble content width.
            parent[0].setSize(624, 400);
        });
        try {
            JMenuItem fitWidth = (JMenuItem) pane[0].getComponentPopupMenu().getComponent(0);
            awaitEnabled(fitWidth);
            SwingUtilities.invokeAndWait(() -> {
                JLabel imageLabel = (JLabel) pane[0].getComponent(0);
                assertTrue(fitWidth instanceof JCheckBoxMenuItem);
                assertFalse(fitWidth.isSelected());

                fitWidth.doClick();
                assertTrue(fitWidth.isSelected());
                Dimension stretched = pane[0].getPreferredSize();
                assertEquals(624, stretched.width, "the longer side did not take the bubble width");
                assertEquals(308, stretched.height, "the aspect ratio was not kept");
                Icon stretchedIcon = imageLabel.getIcon();
                assertEquals(600, stretchedIcon.getIconWidth());
                assertEquals(300, stretchedIcon.getIconHeight());

                fitWidth.doClick();
                assertFalse(fitWidth.isSelected());
                Dimension restored = pane[0].getPreferredSize();
                assertEquals(224, restored.width, "second click did not restore the original width");
                assertEquals(108, restored.height, "second click did not restore the original height");
                Icon restoredIcon = imageLabel.getIcon();
                assertEquals(200, restoredIcon.getIconWidth());
                assertEquals(100, restoredIcon.getIconHeight());

                fitWidth.doClick();
                assertTrue(fitWidth.isSelected());
                Dimension restretched = pane[0].getPreferredSize();
                assertEquals(624, restretched.width, "third click did not stretch again");
                assertEquals(308, restretched.height, "third click did not keep the aspect ratio");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> pane[0].removeNotify());
        }
    }

    /** Waits until the image decoded and the menu items were enabled. */
    private static void awaitEnabled(JMenuItem item) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            boolean[] enabled = new boolean[1];
            SwingUtilities.invokeAndWait(() -> enabled[0] = item.isEnabled());
            if (enabled[0]) {
                return;
            }
            Thread.sleep(20);
        }
        fail("the image did not decode in time");
    }

    @Test
    void supportedFileSuffixesResolveToMimeTypes() {
        assertEquals("image/png", EmbeddedImagePane.mimeForPath(Path.of("a.png")));
        assertEquals("image/jpeg", EmbeddedImagePane.mimeForPath(Path.of("a.JPEG")));
        assertEquals("image/svg+xml", EmbeddedImagePane.mimeForPath(Path.of("a.svg")));
        assertEquals("image/webp", EmbeddedImagePane.mimeForPath(Path.of("a.webp")));
        assertNull(EmbeddedImagePane.mimeForPath(Path.of("a.txt")));
    }

    @Test
    void browserFileIsReusedForTheSameBytes() throws Exception {
        byte[] bytes = {1, 2, 3, 4};

        Path first = EmbeddedImagePane.cachedImageFile(bytes, ".png");
        Path second = EmbeddedImagePane.cachedImageFile(new byte[]{1, 2, 3, 4}, ".png");

        assertEquals(first, second);
        assertEquals(TempImageDir.path().toAbsolutePath().normalize(),
                first.getParent().toAbsolutePath().normalize(),
                "browser image files must be stored in the beanbot/images temp subdirectory");
        assertTrue(first.getFileName().toString().startsWith("beanbot-image-"));
        assertArrayEquals(bytes, Files.readAllBytes(first));
        assertTrue(EmbeddedImagePane.cachedImageFile(bytes, ".webp").getFileName().toString().endsWith(".webp"));
    }

    @Test
    void browserFormatsKeepTheirPayloadAndExtension() {
        assertTrue(EmbeddedImagePane.isBrowserImage("image/svg+xml"));
        assertTrue(EmbeddedImagePane.isBrowserImage("IMAGE/WEBP"));
        assertFalse(EmbeddedImagePane.isBrowserImage("text/vnd.graphviz"));
        assertFalse(EmbeddedImagePane.isBrowserImage(null));

        assertEquals(".svg", EmbeddedImagePane.extensionFor("image/svg+xml"));
        assertEquals(".jpg", EmbeddedImagePane.extensionFor("image/jpeg"));
        assertEquals(".webp", EmbeddedImagePane.extensionFor("image/webp"));
        assertEquals(".png", EmbeddedImagePane.extensionFor("text/vnd.graphviz"));
    }

    @Test
    void svgFallbackKeepsOpenInBrowserEnabledWhileGraphvizDisablesIt() throws Exception {
        TestUiUtils.setupTestUIManager();
        String invalidSvg = Base64.getEncoder().encodeToString(
                "not valid svg xml".getBytes(StandardCharsets.UTF_8));
        String invalidDot = Base64.getEncoder().encodeToString(
                "not valid dot {{{".getBytes(StandardCharsets.UTF_8));

        EmbeddedImagePane[] panes = new EmbeddedImagePane[2];
        JPanel[] parents = new JPanel[2];
        SwingUtilities.invokeAndWait(() -> {
            panes[0] = new EmbeddedImagePane("image/svg+xml", invalidSvg);
            parents[0] = new JPanel(new BorderLayout());
            parents[0].add(panes[0], BorderLayout.CENTER);
            parents[0].setSize(624, 400);

            panes[1] = new EmbeddedImagePane("text/vnd.graphviz", invalidDot);
            parents[1] = new JPanel(new BorderLayout());
            parents[1].add(panes[1], BorderLayout.CENTER);
            parents[1].setSize(624, 400);
        });
        try {
            awaitFallbackText(panes[0]);
            awaitFallbackText(panes[1]);
            SwingUtilities.invokeAndWait(() -> {
                JMenuItem svgFit = (JMenuItem) panes[0].getComponentPopupMenu().getComponent(0);
                JMenuItem svgOpen = (JMenuItem) panes[0].getComponentPopupMenu().getComponent(1);
                assertFalse(svgFit.isEnabled());
                assertTrue(svgOpen.isEnabled(),
                        "SVG fallback should still allow Open in Browser");

                JMenuItem dotFit = (JMenuItem) panes[1].getComponentPopupMenu().getComponent(0);
                JMenuItem dotOpen = (JMenuItem) panes[1].getComponentPopupMenu().getComponent(1);
                assertFalse(dotFit.isEnabled());
                assertFalse(dotOpen.isEnabled(),
                        "Graphviz DOT cannot open directly in a browser without a raster");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                panes[0].removeNotify();
                panes[1].removeNotify();
            });
        }
    }

    private static void awaitFallbackText(EmbeddedImagePane pane) {
        await().atMost(10, TimeUnit.SECONDS).until(() -> {
            String[] text = new String[1];
            SwingUtilities.invokeAndWait(() -> text[0] = ((JLabel) pane.getComponent(0)).getText());
            return text[0] != null && text[0].contains("—");
        });
    }
}
