package github.anandb.netbeans.manager;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import github.anandb.netbeans.json.MapperSupplier;
import java.io.EOFException;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Scripted ACP peer for headless protocol tests: a pair of pipes wired to a real
 * {@link AcpProtocolClient}, so tests can push agent-side wire bytes at the client and
 * read the client's outbound JSON-RPC messages.
 *
 * <p>Outbound reads use Jackson's streaming parser (never {@code BufferedReader.readLine()}),
 * mirroring the production {@code readLoop} framing: whitespace-separated JSON objects.
 * One daemon reader thread owns the parser for the server's whole life and hands each
 * parsed message to {@link #readFromClient} through a queue, so a read never races a
 * second parser thread and never pays thread creation per message.</p>
 */
final class MockAcpServer implements AutoCloseable {

    private static final int PIPE_SIZE = 64 * 1024;
    private final ObjectMapper mapper = MapperSupplier.get();

    /** Test writes here; the client reads it as the process stdin. */
    private final PipedOutputStream toClient = new PipedOutputStream();

    /** Client writes here; the test reads its outbound JSON-RPC messages. */
    private final PipedInputStream fromClient = new PipedInputStream(PIPE_SIZE);

    /** Parsed outbound messages (JsonNode) or the IOException that ended the stream. */
    private final BlockingQueue<Object> received = new LinkedBlockingQueue<>();

    private final AcpProtocolClient client;
    private final Thread readerThread;

    MockAcpServer() throws IOException {
        PipedInputStream processStdin = new PipedInputStream(toClient, PIPE_SIZE);
        PipedOutputStream processStdout = new PipedOutputStream(fromClient);
        this.client = new AcpProtocolClient(processStdin, processStdout);
        this.client.start();
        this.readerThread = new Thread(this::readLoop, "mock-acp-read");
        this.readerThread.setDaemon(true);
        this.readerThread.start();
    }

    private void readLoop() {
        try {
            JsonParser parser = mapper.getFactory().createParser(fromClient);
            JsonToken token;
            while (true) {
                try {
                    while ((token = parser.nextToken()) != null && token != JsonToken.START_OBJECT) {
                        // skip separators/whitespace between messages
                    }
                } catch (JsonProcessingException e) {
                    received.offer(new IOException("MockAcpServer failed to parse client message", e));
                    return;
                }
                if (token == null) {
                    received.offer(new EOFException(
                            "MockAcpServer: client stream closed before a JSON object arrived"));
                    return;
                }
                received.offer(mapper.readTree(parser));
            }
        } catch (IOException e) {
            received.offer(e);
        } catch (RuntimeException e) {
            received.offer(new IOException("MockAcpServer: client read failed", e));
        }
    }

    AcpProtocolClient client() {
        return client;
    }

    /** Pushes one wire message (or a fixture blob containing several) toward the client. */
    void sendToClient(String json) throws IOException {
        try {
            toClient.write(json.getBytes(StandardCharsets.UTF_8));
            toClient.flush();
        } catch (IOException e) {
            throw new IOException("MockAcpServer failed to send payload: " + json, e);
        }
    }

    /**
     * Reads the next complete JSON object the client sent. The default wait is generous
     * (30s): under full-suite load a 5s deadline was occasionally exceeded even though
     * the client answered correctly, which made the suite flaky in CI.
     *
     * @throws EOFException when the client closed its output stream first
     * @throws IOException when the bytes are not a parseable JSON object or the wait times out
     */
    JsonNode readFromClient() throws IOException {
        return readFromClient(30, TimeUnit.SECONDS);
    }

    JsonNode readFromClient(long timeout, TimeUnit unit) throws IOException {
        Object message;
        try {
            message = received.poll(timeout, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("MockAcpServer: interrupted waiting for client", e);
        }
        if (message == null) {
            throw new IOException("MockAcpServer: timed out after " + timeout + " " + unit + " waiting for client");
        }
        if (message instanceof IOException io) {
            throw io;
        }
        return (JsonNode) message;
    }

    @Override
    public void close() throws IOException {
        // Close the write end first so the client's reader sees EOF and exits its loop.
        toClient.close();
        client.close();
        // The reader owns the parser: it ends at EOF, where Jackson auto-closes the
        // source, so the parser is not closed from here (a second close races the reader).
        readerThread.interrupt();
        fromClient.close();
        try {
            readerThread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
