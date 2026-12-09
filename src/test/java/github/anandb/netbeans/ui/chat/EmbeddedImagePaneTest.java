package github.anandb.netbeans.ui.chat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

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
}
