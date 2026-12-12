package github.anandb.netbeans.support;

import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTimestampsTest {

    @Test
    void parsesIso8601WithOffsetAndNanosecondPrecision() {
        long earlier = SessionTimestamps.parseNanos("2026-12-12T10:30:00.123000001Z");
        long later = SessionTimestamps.parseNanos("2026-12-12T10:30:00.123000002Z");
        long offsetSame = SessionTimestamps.parseNanos("2026-12-12T16:00:00.123000002+05:30");

        assertTrue(later > earlier, "nanosecond difference must be preserved");
        assertEquals(later, offsetSame, "equivalent UTC and offset timestamps must match");
    }

    @Test
    void parsesZoneLessIso8601WithTAndSpaceSeparatorsAsUtc() {
        long expected = SessionTimestamps.parseNanos("2026-12-12T10:30:00.500Z");

        assertEquals(expected, SessionTimestamps.parseNanos("2026-12-12T10:30:00.500"));
        assertEquals(expected, SessionTimestamps.parseNanos("2026-12-12 10:30:00.500"));
        assertEquals(SessionTimestamps.parseNanos("2026-12-12T10:30:00Z"),
                SessionTimestamps.parseNanos("2026-12-12 10:30:00"));
    }

    @Test
    void parsesNumericEpochSecondsMillisMicrosNanosAndDecimalSeconds() {
        long secs = Instant.parse("2026-12-12T10:30:00Z").getEpochSecond();
        long expectedNanos = secs * 1_000_000_000L;

        assertEquals(expectedNanos, SessionTimestamps.parseNanos(String.valueOf(secs)));
        assertEquals(expectedNanos, SessionTimestamps.parseNanos(String.valueOf(secs * 1_000L)));
        assertEquals(expectedNanos, SessionTimestamps.parseNanos(String.valueOf(secs * 1_000_000L)));
        assertEquals(expectedNanos, SessionTimestamps.parseNanos(String.valueOf(expectedNanos)));
        assertEquals(expectedNanos + 250_000_000L, SessionTimestamps.parseNanos(secs + ".25"));
    }

    @Test
    void returnsZeroForNullBlankInvalidOrOversizedInput() {
        assertEquals(0L, SessionTimestamps.parseNanos(null));
        assertEquals(0L, SessionTimestamps.parseNanos(""));
        assertEquals(0L, SessionTimestamps.parseNanos("   "));
        assertEquals(0L, SessionTimestamps.parseNanos("not-a-timestamp"));
        assertEquals(0L, SessionTimestamps.parseNanos("2".repeat(200)));
    }
}
