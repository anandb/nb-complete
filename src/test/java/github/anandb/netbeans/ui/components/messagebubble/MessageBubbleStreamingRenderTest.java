package github.anandb.netbeans.ui.components.messagebubble;



import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.ui.TestUiUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A streamed turn must stay a lightweight {@code JTextArea} and pay HTML
 * rendering exactly once, at finalization. The mini assistant and the main
 * thread both build bubbles through {@link MessageBubble}, so this covers the
 * shared path the review flagged: per-chunk {@code FitEditorPane.setText()}.
 */
class MessageBubbleStreamingRenderTest {

    @BeforeEach
    void setUp() throws Exception {
        TestUiUtils.setupTestUIManager();
    }

    @Test
    void streamedChunksNeverRenderHtml() throws Exception {
        MessageBubble[] bubble = new MessageBubble[1];
        SwingUtilities.invokeAndWait(() -> bubble[0] = new MessageBubble(
                MessageType.agent_message_chunk, "first ", "m1", null,
                MessageBubble.AvatarPosition.NONE, true, null));
        try {
            assertTrue(bubble[0].hasStreamingTextArea(),
                    "a streaming bubble must start as a JTextArea");

            for (int i = 0; i < 40; i++) {
                SwingUtilities.invokeAndWait(() -> {
                    bubble[0].appendText("chunk ");
                    bubble[0].flushUpdate(true);
                });
            }

            assertEquals(0, countHtmlPanes(bubble[0]),
                    "a streamed chunk rendered HTML mid-turn");
            assertTrue(bubble[0].hasStreamingTextArea(),
                    "streaming text lost its JTextArea");
            assertNull(findHtmlPane(bubble[0]));
        } finally {
            SwingUtilities.invokeAndWait(() -> bubble[0].removeNotify());
        }
    }

    @Test
    void finalizationRendersHtmlExactlyOnce() throws Exception {
        MessageBubble[] bubble = new MessageBubble[1];
        SwingUtilities.invokeAndWait(() -> bubble[0] = new MessageBubble(
                MessageType.agent_message_chunk, "first ", "m1", null,
                MessageBubble.AvatarPosition.NONE, true, null));
        try {
            SwingUtilities.invokeAndWait(() -> {
                bubble[0].appendText("second");
                bubble[0].flushUpdate(true);
            });
            SwingUtilities.invokeAndWait(() -> bubble[0].finalizeStreaming(false));
            flushEdt();

            assertEquals(1, countHtmlPanes(bubble[0]),
                    "finalization must leave exactly one HTML pane");
            assertFalse(bubble[0].hasStreamingTextArea(),
                    "the JTextArea survived finalization");
            String rendered = htmlText(findHtmlPane(bubble[0]));
            assertTrue(rendered.contains("first") && rendered.contains("second"),
                    () -> "the HTML pane lost streamed text: " + rendered);
        } finally {
            SwingUtilities.invokeAndWait(() -> bubble[0].removeNotify());
        }
    }

    @Test
    void embeddedImageRendersAsItsOwnSegment() throws Exception {
        // 1×1 transparent PNG.
        String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQ"
                + "DwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
        MessageBubble[] bubble = new MessageBubble[1];
        SwingUtilities.invokeAndWait(() -> bubble[0] = new MessageBubble(
                MessageType.agent_message_chunk, "", "m1", null,
                MessageBubble.AvatarPosition.NONE, true, null));
        try {
            SwingUtilities.invokeAndWait(() -> {
                bubble[0].appendText("before\n\n![image](data:image/png;base64," + png + ")\n\nafter");
                bubble[0].flushUpdate(true);
            });
            SwingUtilities.invokeAndWait(() -> bubble[0].finalizeStreaming(false));
            flushEdt();

            assertEquals(1, countComponents(bubble[0], EmbeddedImagePane.class),
                    "the image did not get its own segment");
            assertEquals(0, countHtmlContaining(bubble[0], png),
                    "the base64 payload leaked into the rendered HTML");
            EmbeddedImagePane pane = findFirst(bubble[0], EmbeddedImagePane.class);
            assertNotNull(pane);
            for (int i = 0; i < 50 && !pane.hasImage(); i++) {
                flushEdt();
            }
            assertTrue(pane.hasImage(), "the data-URL image did not decode");
        } finally {
            SwingUtilities.invokeAndWait(() -> bubble[0].removeNotify());
        }
    }

    @Test
    void fileReferenceLoadsTheImageFromDisk() throws Exception {
        // 1×1 transparent PNG.
        String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQ"
                + "DwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
        Path file = Files.createTempFile("beanbot-test-", ".png");
        Files.write(file, Base64.getDecoder().decode(png));
        MessageBubble[] bubble = new MessageBubble[1];
        SwingUtilities.invokeAndWait(() -> bubble[0] = new MessageBubble(
                MessageType.agent_message_chunk, "", "m1", null,
                MessageBubble.AvatarPosition.NONE, true, null));
        try {
            SwingUtilities.invokeAndWait(() -> {
                bubble[0].appendText("look ![plot](" + file.toUri() + ")");
                bubble[0].flushUpdate(true);
            });
            SwingUtilities.invokeAndWait(() -> bubble[0].finalizeStreaming(false));
            flushEdt();

            assertEquals(1, countComponents(bubble[0], EmbeddedImagePane.class),
                    "the file reference did not produce an image segment");
            EmbeddedImagePane pane = findFirst(bubble[0], EmbeddedImagePane.class);
            assertNotNull(pane);
            for (int i = 0; i < 50 && !pane.hasImage(); i++) {
                flushEdt();
            }
            assertTrue(pane.hasImage(), "the referenced file was not loaded");
        } finally {
            SwingUtilities.invokeAndWait(() -> bubble[0].removeNotify());
            Files.deleteIfExists(file);
        }
    }

    @Test
    void dataUrlInsideInlineCodeIsNotRenderedAsImage() throws Exception {
        MessageBubble[] bubble = new MessageBubble[1];
        SwingUtilities.invokeAndWait(() -> bubble[0] = new MessageBubble(
                MessageType.agent_message_chunk, "", "m1", null,
                MessageBubble.AvatarPosition.NONE, true, null));
        try {
            SwingUtilities.invokeAndWait(() -> {
                bubble[0].appendText("Example: `![diagram](data:image/png;base64,AAAA)` and done.");
                bubble[0].flushUpdate(true);
            });
            SwingUtilities.invokeAndWait(() -> bubble[0].finalizeStreaming(false));
            flushEdt();

            assertEquals(0, countComponents(bubble[0], EmbeddedImagePane.class),
                    "an inline-code example was rendered as an image");
            String rendered = htmlText(findHtmlPane(bubble[0]));
            assertTrue(rendered.contains("data:image/png"),
                    () -> "the code example was not rendered literally: " + rendered);
        } finally {
            SwingUtilities.invokeAndWait(() -> bubble[0].removeNotify());
        }
    }

    @Test
    void streamingHidesImagePayloadUntilItCompletes() throws Exception {
        // 1×1 transparent PNG.
        String png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQ"
                + "DwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
        MessageBubble[] bubble = new MessageBubble[1];
        SwingUtilities.invokeAndWait(() -> bubble[0] = new MessageBubble(
                MessageType.agent_message_chunk, "", "m1", null,
                MessageBubble.AvatarPosition.NONE, true, null));
        try {
            SwingUtilities.invokeAndWait(() -> {
                bubble[0].appendText("before\n\n![image](data:image/png;base64,");
                bubble[0].appendText(png.substring(0, 12));
                bubble[0].flushUpdate(true);
            });
            String partial = streamingText(bubble[0]);
            assertFalse(partial.contains(png.substring(0, 12)),
                    () -> "payload leaked while incomplete: " + partial);
            assertTrue(partial.contains("before"), () -> "text before the image was lost: " + partial);

            SwingUtilities.invokeAndWait(() -> {
                bubble[0].appendText(png.substring(12) + ")\n\nafter");
                bubble[0].flushUpdate(true);
            });
            String complete = streamingText(bubble[0]);
            assertFalse(complete.contains(png), () -> "payload leaked after completion: " + complete);
            assertTrue(complete.contains("[Image"), () -> "placeholder missing: " + complete);
            assertTrue(complete.contains("after"), () -> "text after the image was lost: " + complete);
        } finally {
            SwingUtilities.invokeAndWait(() -> bubble[0].removeNotify());
        }
    }

    /** Streaming text area content, or "" when the bubble has no text area. */
    private static String streamingText(Component c) throws Exception {
        JTextArea[] found = new JTextArea[1];
        findTextArea(c, found);
        if (found[0] == null) {
            return "";
        }
        String[] text = new String[1];
        SwingUtilities.invokeAndWait(() -> text[0] = found[0].getText());
        return text[0];
    }

    private static void findTextArea(Component c, JTextArea[] found) {
        if (found[0] != null) {
            return;
        }
        if (c instanceof JTextArea area) {
            found[0] = area;
            return;
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                findTextArea(child, found);
            }
        }
    }

    /** Text collected from the single HTML pane's document. */
    private static String htmlText(Component htmlPane) throws Exception {
        String[] text = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            if (htmlPane instanceof JTextPane pane) {
                try {
                    text[0] = pane.getDocument().getText(0, pane.getDocument().getLength());
                } catch (BadLocationException ex) {
                    throw new IllegalStateException(ex);
                }
            }
        });
        return text[0] == null ? "" : text[0];
    }

    private static void flushEdt() throws Exception {
        for (int i = 0; i < 6; i++) {
            SwingUtilities.invokeAndWait(() -> { });
            TimeUnit.MILLISECONDS.sleep(40);
        }
    }

    private static Component findHtmlPane(Component c) {
        if (c.getClass().getSimpleName().equals("FitEditorPane")) {
            return c;
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                Component hit = findHtmlPane(child);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private static int countHtmlPanes(Component c) {
        int total = c.getClass().getSimpleName().equals("FitEditorPane") ? 1 : 0;
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                total += countHtmlPanes(child);
            }
        }
        return total;
    }

    private static <T extends Component> T findFirst(Component c, Class<T> type) {
        if (type.isInstance(c)) {
            return type.cast(c);
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                T hit = findFirst(child, type);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private static int countComponents(Component c, Class<?> type) {
        int total = type.isInstance(c) ? 1 : 0;
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                total += countComponents(child, type);
            }
        }
        return total;
    }

    /** HTML panes whose document text contains {@code needle}. */
    private static int countHtmlContaining(Component c, String needle) throws Exception {
        int total = 0;
        if (c.getClass().getSimpleName().equals("FitEditorPane") && c instanceof JTextPane pane) {
            String[] text = new String[1];
            SwingUtilities.invokeAndWait(() -> {
                try {
                    text[0] = pane.getDocument().getText(0, pane.getDocument().getLength());
                } catch (BadLocationException ex) {
                    throw new IllegalStateException(ex);
                }
            });
            if (text[0] != null && text[0].contains(needle)) {
                total++;
            }
        }
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                total += countHtmlContaining(child, needle);
            }
        }
        return total;
    }
}
