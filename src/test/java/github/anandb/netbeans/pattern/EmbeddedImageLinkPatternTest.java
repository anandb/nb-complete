package github.anandb.netbeans.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;

import org.junit.jupiter.api.Test;

class EmbeddedImageLinkPatternTest {

    @Test
    void incompletePayloadIsCutBackToItsOpener() {
        String text = "before ![shot](data:image/png;base64,iVBORw0KGgo";

        assertTrue(EmbeddedImageLinkPattern.hasIncompleteDataUrl(text));
        assertEquals("before ", EmbeddedImageLinkPattern.stripIncompleteTail(text));
    }

    @Test
    void plainLinkWithoutBangIsCutBackToo() {
        String text = "before [shot](data:image/png;base64,AAEC";

        assertEquals("before ", EmbeddedImageLinkPattern.stripIncompleteTail(text));
    }

    @Test
    void completePayloadIsLeftAlone() {
        String text = "![shot](data:image/png;base64,AAEC) after";

        assertFalse(EmbeddedImageLinkPattern.hasIncompleteDataUrl(text));
        assertEquals(text, EmbeddedImageLinkPattern.stripIncompleteTail(text));
    }

    @Test
    void dataUrlAndFileGroupsKeepTheirPositions() {
        Matcher data = EmbeddedImageLinkPattern.matcher("![x](data:image/png;base64,AAEC)");
        assertTrue(data.find());
        assertEquals("image/png", data.group(2));
        assertEquals("AAEC", data.group(3));
        assertNull(data.group(4));

        Matcher file = EmbeddedImageLinkPattern.matcher("![x](file:///tmp/plot.png)");
        assertTrue(file.find());
        assertEquals("file:///tmp/plot.png", file.group(4));
        assertNull(file.group(2));
    }

    @Test
    void graphvizDataUrlParticipatesInStreamingSanitization() {
        String text = "Graph: ![g](data:text/vnd.graphviz;base64,ZGlncmFwaCB7fQ==";

        assertTrue(EmbeddedImageLinkPattern.hasIncompleteDataUrl(text));
        assertEquals("Graph: ", EmbeddedImageLinkPattern.stripIncompleteTail(text));
        assertFalse(EmbeddedImageLinkPattern.hasIncompleteDataUrl(text + ")"));
    }

    @Test
    void completeImageFollowedByTextIsNotMistakenForAnIncompleteOne() {
        String text = "![a](data:image/png;base64,AAEC) tail without a marker";

        assertFalse(EmbeddedImageLinkPattern.hasIncompleteDataUrl(text));
    }
}
