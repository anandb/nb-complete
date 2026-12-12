package github.anandb.netbeans.pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SystemReminderPatternTest {

    @Test
    void matcherFindsReminderBlock() {
        assertTrue(SystemReminderPattern.matcher(
                "x <system-reminder>be nice</system-reminder> y").find());
        assertFalse(SystemReminderPattern.matcher("plain text").find());
    }

    @Test
    void matcherFindsNoticeBlockWithAttributes() {
        assertTrue(SystemReminderPattern.matcher(
                "<system-notice id=\"mcp-instructions\">\nserver changed\n</system-notice>").find());
    }

    @Test
    void matcherDoesNotPairATagWithAnotherTagsClose() {
        assertFalse(SystemReminderPattern.matcher(
                "<system-reminder>open</system-notice>").find());
        assertFalse(SystemReminderPattern.matcher(
                "<system-notice>open</system-reminder>").find());
    }

    @Test
    void stripFromRemovesBlockAcrossLines() {
        assertEquals("a\n\nb", SystemReminderPattern.stripFrom(
                "a\n<system-reminder>\nbe nice\n</system-reminder>\nb"));
    }

    @Test
    void stripFromRemovesEveryBlock() {
        assertEquals(" keep ", SystemReminderPattern.stripFrom(
                "<system-reminder>one</system-reminder> keep "
                + "<system-notice id=\"x\">two</system-notice>"));
    }

    @Test
    void stripFromNullIsNull() {
        assertNull(SystemReminderPattern.stripFrom(null));
    }

    @Test
    void extractNoticesReturnsTheBodyWithoutTheWrapper() {
        assertEquals("server changed", SystemReminderPattern.extractNotices(
                "<system-notice id=\"mcp-instructions\">\nserver changed\n</system-notice>"));
    }

    @Test
    void extractNoticesJoinsSeveralBodiesInOrder() {
        assertEquals("first\n\nsecond", SystemReminderPattern.extractNotices(
                "<system-notice>\nfirst\n</system-notice>"
                + "<system-reminder>ignored</system-reminder>"
                + "<system-notice>second</system-notice>"));
    }

    @Test
    void extractNoticesIsEmptyWithoutANotice() {
        assertEquals("", SystemReminderPattern.extractNotices("plain text"));
        assertEquals("", SystemReminderPattern.extractNotices(
                "<system-reminder>only a reminder</system-reminder>"));
        assertEquals("", SystemReminderPattern.extractNotices(null));
    }
}
