package github.anandb.netbeans.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.RepaintManager;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EdtViolationRepaintManagerTest {

    @Test
    void mutationsOnEdtSucceedInStrictMode() throws Exception {
        RepaintManager previous = RepaintManager.currentManager(null);
        try {
            EdtViolationRepaintManager.installStrict();
            SwingUtilities.invokeAndWait(() -> {
                JPanel panel = new JPanel();
                JLabel label = new JLabel("initial");
                panel.add(label);
                label.setText("updated");
                panel.revalidate();
            });
            assertTrue(EdtViolationRepaintManager.active().drainViolations().isEmpty());
        } finally {
            EdtViolationRepaintManager.restore(previous);
        }
    }

    @Test
    void backgroundThreadMutationThrowsInBackgroundGuardMode() throws Exception {
        AtomicReference<JLabel> labelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = new JPanel();
            JLabel label = new JLabel("initial");
            panel.add(label);
            labelRef.set(label);
        });
        JLabel label = labelRef.get();

        AtomicReference<RuntimeException> thrown = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                label.setText("mutated-off-edt");
            } catch (RuntimeException ex) {
                thrown.set(ex);
            } finally {
                done.countDown();
            }
        }, "edt-violation-test-worker");
        worker.start();

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertInstanceOf(EdtViolationRepaintManager.EdtViolationException.class, thrown.get());
        EdtViolationRepaintManager.active().drainViolations();
    }

    @Test
    void threadSafeRepaintFromBackgroundThreadIsAllowed() throws Exception {
        AtomicReference<JPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(new JPanel()));
        JPanel panel = panelRef.get();
        AtomicReference<RuntimeException> thrown = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                panel.repaint();
            } catch (RuntimeException ex) {
                thrown.set(ex);
            } finally {
                done.countDown();
            }
        }, "edt-repaint-test-worker");
        worker.start();

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertNull(thrown.get());
        assertTrue(EdtViolationRepaintManager.active().drainViolations().isEmpty());
    }

    @Test
    void strictModeRejectsNonEdtMutationFromTestRunnerThread() throws Exception {
        RepaintManager previous = RepaintManager.currentManager(null);
        AtomicReference<JLabel> labelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> labelRef.set(new JLabel("initial")));
        JLabel label = labelRef.get();
        try {
            EdtViolationRepaintManager.installStrict();
            assertThrows(EdtViolationRepaintManager.EdtViolationException.class,
                    () -> label.setText("mutated-on-main"));
            assertThrows(EdtViolationRepaintManager.EdtViolationException.class, JPanel::new);
            EdtViolationRepaintManager.active().drainViolations();
        } finally {
            EdtViolationRepaintManager.restore(previous);
        }
    }

    @Test
    void concurrentMutationsDrainExactlyOnceEach() throws Exception {
        AtomicReference<JLabel> labelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> labelRef.set(new JLabel("initial")));
        JLabel label = labelRef.get();

        int workers = 8;
        CountDownLatch done = new CountDownLatch(workers);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < workers; i++) {
            String text = "mutated-" + i;
            Thread worker = new Thread(() -> {
                try {
                    label.setText(text);
                } catch (RuntimeException ignored) {
                    // Recorded by the guard; counted via drain below.
                } finally {
                    done.countDown();
                }
            }, "edt-drain-test-worker-" + i);
            threads.add(worker);
            worker.start();
        }
        assertTrue(done.await(5, TimeUnit.SECONDS));

        List<EdtViolationRepaintManager.EdtViolationException> drained =
                EdtViolationRepaintManager.active().drainViolations();
        assertEquals(workers, drained.size(), "no concurrent violation may be lost or duplicated");
        assertTrue(EdtViolationRepaintManager.active().drainViolations().isEmpty());
    }

    @Test
    void beforeEachFailsOnLeftoverViolations() throws Exception {
        recordOneViolation();
        EdtViolationTestExtension extension = new EdtViolationTestExtension();
        ExtensionContext context = mock(ExtensionContext.class);

        AssertionError error = assertThrows(AssertionError.class, () -> extension.beforeEach(context));
        assertEquals(1, error.getSuppressed().length);
        assertInstanceOf(EdtViolationRepaintManager.EdtViolationException.class, error.getSuppressed()[0]);
    }

    @Test
    void afterEachAttachesViolationsAsSuppressedToExistingFailure() throws Exception {
        recordOneViolation();
        RuntimeException failure = new RuntimeException("test already failed");
        ExtensionContext context = mock(ExtensionContext.class);
        when(context.getExecutionException()).thenReturn(Optional.of(failure));

        new EdtViolationTestExtension().afterEach(context);

        assertEquals(1, failure.getSuppressed().length);
        assertInstanceOf(EdtViolationRepaintManager.EdtViolationException.class, failure.getSuppressed()[0]);
        assertTrue(EdtViolationRepaintManager.active().drainViolations().isEmpty());
    }

    private static void recordOneViolation() throws Exception {
        AtomicReference<JLabel> labelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> labelRef.set(new JLabel("initial")));
        JLabel label = labelRef.get();
        CountDownLatch done = new CountDownLatch(1);
        new Thread(() -> {
            try {
                label.setText("mutated-off-edt");
            } catch (RuntimeException ignored) {
                // Recorded by the guard.
            } finally {
                done.countDown();
            }
        }, "edt-record-worker").start();
        assertTrue(done.await(5, TimeUnit.SECONDS));
    }
}
