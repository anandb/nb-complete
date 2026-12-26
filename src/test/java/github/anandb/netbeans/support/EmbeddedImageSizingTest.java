package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class EmbeddedImageSizingTest {

    @Test
    void classifiesMimeBrowserSupportAndExtensions() {
        assertEquals("image/svg+xml", EmbeddedImageSizing.mimeForPath(Path.of("icon.SVG")));
        assertEquals("image/jpeg", EmbeddedImageSizing.mimeForPath(Path.of("photo.jpeg")));
        assertNull(EmbeddedImageSizing.mimeForPath(Path.of("notes.txt")));
        assertNull(EmbeddedImageSizing.mimeForPath(Path.of("/")));
        assertNull(EmbeddedImageSizing.mimeForPath(null));
        assertTrue(EmbeddedImageSizing.isBrowserImage("image/webp"));
        assertFalse(EmbeddedImageSizing.isBrowserImage("image/bmp"));
        assertEquals(".jpg", EmbeddedImageSizing.extensionFor("image/jpeg"));
        assertEquals(".png", EmbeddedImageSizing.extensionFor(null));
    }

    @Test
    void fitsNormalAndSvgSizes() {
        assertEquals(new Dimension(600, 300), EmbeddedImageSizing.fittedSize(2000, 1000, 600));
        assertEquals(new Dimension(400, 200), EmbeddedImageSizing.fittedSize(400, 200, 600));
        assertEquals(new Dimension(600, 240), EmbeddedImageSizing.fitWidthSize(100, 40, 600));
        assertEquals(new Dimension(256, 256),
                EmbeddedImageSizing.svgTargetSize(new Dimension(32, 32), 600));
        assertNull(EmbeddedImageSizing.svgRasterSize(null, 600, false));
    }

    @Test
    void parsesOnlyFileUrisAndEncodesPng() throws Exception {
        assertEquals(Path.of("/tmp/a.png"),
                EmbeddedImageSizing.filePath("file:///tmp/a.png", null));
        assertNull(EmbeddedImageSizing.filePath("data:image/png;base64,AAAA", null));
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        assertTrue(EmbeddedImageSizing.pngBytes(image).length > 0);
    }
}
