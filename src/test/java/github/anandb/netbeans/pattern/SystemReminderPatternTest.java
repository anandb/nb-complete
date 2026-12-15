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
    void matcherDoesNotFindNoticeBlocks() {
        // Notices are first-class ACP updates and rendered as entries; an inline notice
        // block must not be dropped together with reminders.
        assertFalse(SystemReminderPattern.matcher(
                "<system-notice id=\"mcp-instructions\">\nserver changed\n</system-notice>").find());
    }

    @Test
    void stripFromRemovesBlockAcrossLines() {
        assertEquals("a\n\nb", SystemReminderPattern.stripFrom(
                "a\n<system-reminder>\nbe nice\n</system-reminder>\nb"));
    }

    @Test
    void stripFromRemovesEveryReminderButKeepsNotices() {
        assertEquals(" keep <system-notice id=\"x\">two</system-notice>",
                SystemReminderPattern.stripFrom(
                        "<system-reminder>one</system-reminder> keep "
                                + "<system-notice id=\"x\">two</system-notice>"));
    }

    @Test
    void stripFromNullIsNull() {
        assertNull(SystemReminderPattern.stripFrom(null));
    }
}
