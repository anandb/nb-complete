package github.anandb.netbeans.ui;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.RepaintManager;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
