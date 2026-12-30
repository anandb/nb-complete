package github.anandb.netbeans.support;

import github.anandb.netbeans.json.MapperSupplier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import static org.apache.commons.lang3.StringUtils.defaultIfBlank;

import static org.apache.commons.lang3.StringUtils.isNotBlank;


public final class WireLogger implements Closeable {
    private static final Logger LOG = Logger.from(WireLogger.class);
    private static final ObjectMapper MAPPER = MapperSupplier.get();

    /** Local wall-clock time, no zone or offset, printed before every logged message. */
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    /** Calendar day used in the fixed log file name. */
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private final boolean wireLoggingEnabled;
    private final BufferedWriter wireLogWriter;

    /**
     * Production constructor.
     *
     * @param harnessId the harness the log belongs to, already reduced to a safe
     *                  filename token by its producer; null or blank logs as
     *                  {@code unknown}
     */
    public WireLogger(String harnessId) {
        this(configuredTemplate(), harnessId);
    }

    /**
     * Wire-log location source, in priority order: the Developer setting
     * ({@link PluginSettings#getWireLogPath()}), then the {@code ACP_WIRE_LOG} system
     * property, then the {@code ACP_WIRE_LOG} environment variable. Blank at every
     * level disables logging.
     */
    private static String configuredTemplate() {
        if (PluginSettings.isLocked(PreferenceKeys.WIRE_LOG_PATH)) {
            // Locked (possibly empty) admin value wins; empty disables logging
            // instead of falling through to the property/environment.
            return AdminPrefs.current().lockedValue(PreferenceKeys.WIRE_LOG_PATH);
        }
        String setting = PluginSettings.getWireLogPath();
        if (isNotBlank(setting)) {
            return setting;
        }
        String property = System.getProperty("ACP_WIRE_LOG");
        return isNotBlank(property) ? property : System.getenv("ACP_WIRE_LOG");
    }

    /**
     * Explicit-path constructor: the log is written in {@code template}'s directory (or in
     * {@code template} itself when that is an existing directory), always named
     * {@code wire_<yyyyMMdd>-<harnessId>.log}, instead of using the {@code ACP_WIRE_LOG}
     * environment variable.
     */
    public WireLogger(String template, String harnessId) {
        String wireLogFileName = null;
        BufferedWriter writer = null;
        try {
            if (isNotBlank(template)) {
                Path dir = logDirectory(Paths.get(template));
                String harness = defaultIfBlank(harnessId, "unknown");
                wireLogFileName = dir.resolve("wire_"
                        + LocalDate.now().format(FILE_DATE) + "-" + harness + ".log").toString();
                Files.createDirectories(dir);
                writer = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(wireLogFileName, true), StandardCharsets.UTF_8));
            }
        } catch (FileNotFoundException ex) {
            LOG.warn("Couldn't open Wire Log for writing: " + wireLogFileName, ex);
        } catch (IOException ex) {
            LOG.warn("Couldn't create parent directories for Wire Log: " + wireLogFileName, ex);
        }
        this.wireLogWriter = writer;
        this.wireLoggingEnabled = (writer != null);
    }

    /** Directory the wire log is written to, or null when no wire-log location is configured. */
    public static Path logDirectory() {
        String template = configuredTemplate();
        return isNotBlank(template) ? logDirectory(Paths.get(template)) : null;
    }

    /** {@code ACP_WIRE_LOG} locates the log; only its directory is used. */
    private static Path logDirectory(Path configured) {
        if (Files.isDirectory(configured)) {
            return configured;
        }
        Path parent = configured.getParent();
        return parent != null ? parent : Paths.get(".");
    }

    public synchronized void log(String json) {
        if (wireLoggingEnabled) {
            try {
                writeLine(json);
            } catch (IOException e) {
                LOG.warn("Couldn't write to wire log", e);
            }
        }
    }

    public synchronized void log(JsonNode node) {
        if (wireLoggingEnabled) {
            try {
                writeLine(MAPPER.writeValueAsString(node));
            } catch (IOException e) {
                LOG.warn("Couldn't write to wire log", e);
            }
        }
    }

    /** Writes one entry as {@code <local time> <json>} followed by a newline. */
    private void writeLine(String json) throws IOException {
        wireLogWriter.write(LocalDateTime.now().format(TIMESTAMP_FORMAT));
        wireLogWriter.write(' ');
        wireLogWriter.write(json);
        wireLogWriter.write('\n');
        wireLogWriter.flush();
    }

    @Override
    public synchronized void close() throws IOException {
        if (this.wireLogWriter != null) {
            this.wireLogWriter.close();
        }
    }
}
