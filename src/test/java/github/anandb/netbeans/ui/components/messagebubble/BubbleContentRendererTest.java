package github.anandb.netbeans.ui.components.messagebubble;




import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.awt.Component;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import github.anandb.netbeans.ui.TestUiUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

class BubbleContentRendererTest {

    @Test
    void replacesGenericImageAttachmentWithMimeType() {
        String content = "Look at [@image](data:image/png;base64,AAECAw==)";

        assertEquals("Look at [Image: image/png]", BubbleContentRenderer.imageAttachmentMetadata(content));
    }

    @Test
    void preservesNamedImageMetadataAndReplacesMultiplePayloads() {
        String content = "![diagram](data:image/svg+xml;base64,AAAA) and "
                + "[photo](data:image/jpeg;base64,BBBB)";

        assertEquals("[Image: diagram (image/svg+xml)] and [Image: photo (image/jpeg)]",
                BubbleContentRenderer.imageAttachmentMetadata(content));
    }

    @Test
    void fileReferenceShowsItsFileName() {
        String content = "Graph: ![graph](file:///tmp/plot.png)";

        assertEquals("Graph: [Image: plot.png]", BubbleContentRenderer.imageAttachmentMetadata(content));
    }

    @Test
    void leavesTextWithoutEmbeddedImageDataUnchanged() {
        String content = "![image](https://example.com/image.png)";

        assertEquals(content, BubbleContentRenderer.imageAttachmentMetadata(content));
    }

    @Test
    void detachedMathRefreshIsReplayedWhenBubbleBecomesDisplayable(@TempDir Path tempDir) throws Exception {
        TestUiUtils.setupTestUIManager();
        LatexMathRenderer.clearCachesForTest();
        LatexMathRenderer.setAvailableForTest(true);
        try {
            SwingUtilities.invokeAndWait(() -> {
                AtomicBoolean displayable = new AtomicBoolean(false);
                JPanel segments = new JPanel() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public boolean isDisplayable() {
                        return displayable.get();
                    }
                };
                ColorTheme theme = ThemeManager.getCurrentTheme();
                BubbleContentRenderer renderer = new BubbleContentRenderer(
                        segments, new StringBuilder("Formula $x+y$"), "assistant",
                        new ArrayList<>(), mock(BubbleStreamer.class));
                renderer.setFontSizeOverride(14);

                renderer.updateContent(theme, false, null);
                assertFalse(renderedHtml(segments).contains("beanbot-math-"),
                        "pending formula must keep literal text before render completes");

                String name = LatexMathRenderer.cacheName("x+y", false, 14, theme.assistantForeground());
                Path fakePng = tempDir.resolve(name + ".png");
                LatexMathRenderer.putReadyForTest(name, fakePng);

                // Math render finishes while detached: skip immediate layout, remember pending refresh.
                renderer.refreshMathOnEdt();
                assertFalse(renderedHtml(segments).contains("beanbot-math-"),
                        "detached bubble must defer math refresh until displayable");

                // Re-attach (addNotify -> flushPendingMathRefresh) must replay the refresh.
                displayable.set(true);
                renderer.flushPendingMathRefresh();
                assertTrue(renderedHtml(segments).contains("beanbot-math-"),
                        "re-attached bubble must replay pending math refresh and render img tag");
            });
        } finally {
            LatexMathRenderer.setAvailableForTest(null);
            LatexMathRenderer.clearCachesForTest();
        }
    }

    private static String renderedHtml(JPanel segments) {
        StringBuilder html = new StringBuilder();
        for (Component c : segments.getComponents()) {
            if (c instanceof JEditorPane pane && pane.getText() != null) {
                html.append(pane.getText());
            }
        }
        return html.toString();
    }
}
