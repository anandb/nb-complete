package github.anandb.netbeans.manager;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** The terminal stream error must be rethrown by every read after the queue drains. */
class MockAcpServerTest {

    @Test
    void terminalErrorIsRethrownOnEveryReadAfterClose() throws Exception {
        MockAcpServer server = new MockAcpServer();
        server.close();

        IOException first = assertThrows(IOException.class,
                () -> server.readFromClient(5, TimeUnit.SECONDS));
        long startNanos = System.nanoTime();
        IOException second = assertThrows(IOException.class,
                () -> server.readFromClient(5, TimeUnit.SECONDS));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertTrue(first == second, "the same terminal error instance is rethrown");
        assertTrue(elapsedMillis < 1000,
                "second read must fail at once, not after the timeout: " + elapsedMillis + "ms");
    }
}
