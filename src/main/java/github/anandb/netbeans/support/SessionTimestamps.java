package github.anandb.netbeans.support;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses session timestamps reported by ACP harnesses into comparable nanosecond epoch values.
 *
 * <p>Uses full nanosecond resolution so two sessions updated within the same millisecond
 * (for example a sub-agent spawned by a tool call) remain deterministically ordered.
 * Accepts ISO-8601 strings with or without offsets, space-separated SQL-style ISO timestamps
 * (interpreted as UTC), and numeric Unix epoch values in seconds, milliseconds, microseconds,
 * or nanoseconds.</p>
 */
public final class SessionTimestamps {

    private static final Logger LOG = Logger.from(SessionTimestamps.class);

    private static final int MAX_TIMESTAMP_LENGTH = 128;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final long NANOS_PER_MICRO = 1_000L;
    private static final long EPOCH_MILLIS_THRESHOLD = 1_000_000_000_000L;
    private static final long EPOCH_MICROS_THRESHOLD = 1_000_000_000_000_000L;
    private static final long EPOCH_NANOS_THRESHOLD = 1_000_000_000_000_000_000L;
    private static final int DATE_TIME_SEPARATOR_INDEX = 10;

    private static final Pattern DIGITS_ONLY = Pattern.compile("\\d+");
    private static final Pattern DECIMAL_EPOCH = Pattern.compile("(\\d+)\\.(\\d+)");

    private SessionTimestamps() {
    }

    /**
     * Parses {@code ts} into nanoseconds since the Unix epoch, or {@code 0L} when
     * {@code ts} is null, blank, or unparseable.
     */
    public static long parseNanos(String ts) {
        if (ts == null) {
            return 0L;
        }
        String trimmed = ts.trim();
        if (trimmed.isEmpty()) {
            return 0L;
        }
        if (trimmed.length() > MAX_TIMESTAMP_LENGTH) {
            LOG.log(Level.WARNING, "Timestamp exceeds max length ({0})", trimmed.length());
            return 0L;
        }

        try {
            return toEpochNanos(OffsetDateTime.parse(trimmed).toInstant());
        } catch (DateTimeParseException ignored) {
            // Try numeric epoch and zone-less ISO-8601 forms below.
        }

        Long numeric = tryParseNumericEpoch(trimmed);
        if (numeric != null) {
            return numeric;
        }

        Long local = tryParseZoneLessIso(trimmed);
        if (local != null) {
            return local;
        }

        LOG.log(Level.WARNING, "Failed to parse timestamp: {0}", trimmed);
        return 0L;
    }

    private static Long tryParseNumericEpoch(String trimmed) {
        if (DIGITS_ONLY.matcher(trimmed).matches()) {
            try {
                long value = Long.parseLong(trimmed);
                if (value >= EPOCH_NANOS_THRESHOLD) {
                    return value;
                }
                if (value >= EPOCH_MICROS_THRESHOLD) {
                    return multiplyCapped(value, NANOS_PER_MICRO);
                }
                if (value >= EPOCH_MILLIS_THRESHOLD) {
                    return multiplyCapped(value, NANOS_PER_MILLI);
                }
                return multiplyCapped(value, NANOS_PER_SECOND);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        Matcher decimal = DECIMAL_EPOCH.matcher(trimmed);
        if (decimal.matches()) {
            try {
                long wholeSeconds = Long.parseLong(decimal.group(1));
                if (wholeSeconds >= EPOCH_MILLIS_THRESHOLD) {
                    return null;
                }
                String frac = decimal.group(2);
                String padded = frac.length() >= 9
                        ? frac.substring(0, 9)
                        : frac + "0".repeat(9 - frac.length());
                long nanos = Long.parseLong(padded);
                return toEpochNanos(Instant.ofEpochSecond(wholeSeconds, nanos));
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Long tryParseZoneLessIso(String trimmed) {
        String candidate = trimmed;
        if (candidate.length() > DATE_TIME_SEPARATOR_INDEX
                && candidate.charAt(DATE_TIME_SEPARATOR_INDEX) == ' ') {
            candidate = candidate.substring(0, DATE_TIME_SEPARATOR_INDEX)
                    + 'T' + candidate.substring(DATE_TIME_SEPARATOR_INDEX + 1);
        }
        try {
            Instant inst = LocalDateTime.parse(candidate).toInstant(ZoneOffset.UTC);
            return toEpochNanos(inst);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static long toEpochNanos(Instant inst) {
        try {
            return Math.addExact(
                    Math.multiplyExact(inst.getEpochSecond(), NANOS_PER_SECOND),
                    inst.getNano());
        } catch (ArithmeticException ignored) {
            return inst.getEpochSecond() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    private static long multiplyCapped(long value, long factor) {
        try {
            return Math.multiplyExact(value, factor);
        } catch (ArithmeticException ignored) {
            return Long.MAX_VALUE;
        }
    }
}
