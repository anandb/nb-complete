package github.anandb.netbeans.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void completeImageFollowedByTextIsNotMistakenForAnIncompleteOne() {
        String text = "![a](data:image/png;base64,AAEC) tail without a marker";

        assertFalse(EmbeddedImageLinkPattern.hasIncompleteDataUrl(text));
    }
}
