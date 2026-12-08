package github.anandb.netbeans.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Dimension;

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
}
