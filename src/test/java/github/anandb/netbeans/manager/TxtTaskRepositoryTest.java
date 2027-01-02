package github.anandb.netbeans.manager;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.model.TaskInput;
import github.anandb.netbeans.model.TaskRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TxtTaskRepositoryTest {

    @TempDir
    private Path tempDir;

    @Test
    void addGetUpdateDeleteReflectSynchronously() {
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r1", tempDir.resolve("tasks.txt").toString(), "Test Repo");

        assertTrue(repo.repositoryIds().contains("r1"));
        assertEquals(0, repo.list("r1").size());

        TaskInput input = new TaskInput("open", "B", "Fix the bug", "urgent", "alpha",
            "2026-09-01", 3, 1);
        TaskRecord added = repo.add("r1", input);
        assertNotNull(added);
        assertEquals("Fix the bug", added.summary());

        assertEquals(1, repo.list("r1").size());
        assertEquals(added, repo.get("r1", added.id()));

        TaskRecord edited = added.withDetails("closed", "C",
            "Fixed", List.of("urgent"), List.of("alpha"), "", 3, 1);
        assertTrue(repo.update("r1", edited));
        assertEquals("Fixed", repo.get("r1", added.id()).summary());
        assertTrue(repo.get("r1", added.id()).isFinished());

        assertTrue(repo.delete("r1", added.id()));
        assertEquals(0, repo.list("r1").size());

        // Drain the queued writes before JUnit removes the temp directory.
        repo.awaitIoIdle();
    }

    @Test
    void reloadLoadsExistingTxtFromDisk() throws IOException {
        Path txt = tempDir.resolve("existing.txt");
        String content = "x (A) 2026-08-02 2026-08-01 Already there @urgent +proj id:t-1 estimate:4 consumed:2 upd:2026-08-02T10:00:00Z\n";
        Files.writeString(txt, content);

        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r1", txt.toString(), "Test");

        assertTrue(repo.reload("r1"));
        List<TaskRecord> loaded = repo.list("r1");
        assertEquals(1, loaded.size());
        assertEquals("t-1", loaded.get(0).id());
        assertEquals("Already there", loaded.get(0).summary());
        assertTrue(loaded.get(0).isFinished());
        assertEquals(List.of("urgent"), loaded.get(0).tags());
        assertEquals(List.of("proj"), loaded.get(0).projects());
        assertEquals(4, loaded.get(0).estimate());
        assertEquals(2, loaded.get(0).consumed());

        // registerRepository queues the load; drain it before temp-dir cleanup.
        repo.awaitIoIdle();
    }

    @Test
    void unregisterForgetsRepository() {
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r1", tempDir.resolve("a.txt").toString(), "A");
        repo.registerRepository("r2", tempDir.resolve("b.txt").toString(), "B");
        assertEquals(2, repo.repositoryIds().size());

        repo.unregisterRepository("r1");
        assertEquals(List.of("r2"), repo.repositoryIds());
        assertTrue(repo.list("r1").isEmpty());

        // Two registrations queued loads; drain them before temp-dir cleanup.
        repo.awaitIoIdle();
    }

    @Test
    void backgroundLoadDoesNotClobberMutationsMadeAfterRegister() throws Exception {
        TxtTaskRepository repo = new TxtTaskRepository();

        // Park the single-threaded I/O processor so the load posted by
        // registerRepository is queued until after the synchronous mutations below.
        Field ioField = TxtTaskRepository.class.getDeclaredField("io");
        ioField.setAccessible(true);
        RequestProcessor io = (RequestProcessor) ioField.get(repo);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        io.post(() -> {
            started.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS), "I/O processor did not start");

        TaskRecord added;
        try {
            repo.registerRepository("r1", tempDir.resolve("tasks.txt").toString(), "Test");
            TaskInput input = new TaskInput("open", "B", "Keep me", "", "", "", 0, 0);
            added = repo.add("r1", input);
            assertNotNull(added);
        } finally {
            // Always release the parked task and drain the queue: a failed
            // assertion must not leave an I/O thread running past the test,
            // which makes TempDir cleanup fail and surfaces as a JUnit
            // "failed to close extension context" error.
            release.countDown();
            repo.awaitIoIdle();
        }

        assertEquals(List.of(added), repo.list("r1"));
        assertTrue(repo.update("r1", added.withDetails("closed", "C", "Kept",
            List.of(), List.of(), "", 0, 0)));

        // update() schedules its own persist; drain it too, or the write can land
        // during JUnit's temp-directory cleanup (DirectoryNotEmptyException).
        repo.awaitIoIdle();
    }

    @Test
    void unknownRepositoryEveryOperationIsNeutral() {
        TxtTaskRepository repo = new TxtTaskRepository();
        TaskRecord some = new TaskRecord("t-1", "open", "", "x", List.of(), List.of(), "", 0, 0,
                "2026-01-01T00:00:00Z", "", "2026-01-01T00:00:00Z");

        assertEquals("", repo.tasksPathOf("nope"));
        assertEquals("", repo.displayNameOf("nope"));
        assertEquals(List.of(), repo.list("nope"));
        assertNull(repo.get("nope", "t-1"));
        assertNull(repo.add("nope", new TaskInput("open", "", "x", "", "", "", 0, 0)));
        assertNull(repo.addRecord("nope", some));
        assertFalse(repo.update("nope", some));
        assertFalse(repo.delete("nope", "t-1"));
        assertFalse(repo.reload("nope"));
        repo.unregisterRepository("nope");
        assertEquals(List.of(), repo.repositoryIds());
    }

    @Test
    void registerIgnoresBlankIdsAndUpdatesExistingRepository() throws Exception {
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository(null, "x", "y");
        repo.registerRepository("", "x", "y");
        assertEquals(List.of(), repo.repositoryIds());

        Path a = tempDir.resolve("a.txt");
        Path b = tempDir.resolve("b.txt");
        Files.writeString(b, "(B) 2026-08-02 Bee @tag id:t-b\n");
        repo.registerRepository("r-reg", a.toString(), "A");
        repo.awaitIoIdle();
        repo.registerRepository("r-reg", b.toString(), "B");
        repo.awaitIoIdle();

        assertEquals(b.toString(), repo.tasksPathOf("r-reg"));
        assertEquals("B", repo.displayNameOf("r-reg"));
        assertEquals(1, repo.list("r-reg").size());
        assertEquals("Bee", repo.list("r-reg").get(0).summary());
    }

    @Test
    void addRecordNullDuplicateAndUpdateDeleteMisses() {
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r-miss", tempDir.resolve("m.txt").toString(), "M");
        TaskRecord task = new TaskRecord("t-dup", "open", "", "One", List.of(), List.of(), "", 0, 0,
                "2026-01-01T00:00:00Z", "", "2026-01-01T00:00:00Z");

        assertNull(repo.addRecord("r-miss", null));
        assertFalse(repo.update("r-miss", null));
        assertEquals(task, repo.addRecord("r-miss", task));
        assertEquals(task, repo.addRecord("r-miss", task), "duplicate add returns the existing record");
        assertEquals(1, repo.list("r-miss").size());

        TaskRecord missing = new TaskRecord("t-absent", "open", "", "X", List.of(), List.of(), "", 0, 0,
                "2026-01-01T00:00:00Z", "", "2026-01-01T00:00:00Z");
        assertFalse(repo.update("r-miss", missing));
        assertFalse(repo.delete("r-miss", "t-absent"));
        assertNull(repo.get("r-miss", "t-absent"));
        repo.awaitIoIdle();
    }

    @Test
    void addWithNullInputDefaultsEveryField() {
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r-null", tempDir.resolve("n.txt").toString(), "N");

        TaskRecord added = repo.add("r-null", null);

        assertNotNull(added);
        assertEquals("", added.status());
        assertEquals("", added.summary());
        assertEquals(List.of(), added.tags());
        assertEquals(List.of(), added.projects());
        assertEquals(0, added.estimate());
        assertTrue(added.id().startsWith("t-"));
        assertEquals(10, added.id().length());
        assertNotEquals(added.id(), repo.createTaskId());
        repo.awaitIoIdle();
    }

    @Test
    void ensureDefaultRepositoryCreatesOnceThenReuses() throws Exception {
        TxtTaskRepository repo = new TxtTaskRepository();
        Path root = tempDir.resolve("proj");
        Files.createDirectories(root);

        TxtTaskRepository.DefaultRepository first = repo.ensureDefaultRepository(root.toString());
        assertTrue(first.created());
        assertTrue(Files.isRegularFile(root.resolve("beanbot_todo.txt")));
        repo.awaitIoIdle();

        TxtTaskRepository.DefaultRepository second = repo.ensureDefaultRepository(root.toString());
        assertFalse(second.created());
        assertEquals(first.repositoryId(), second.repositoryId());
        assertEquals(List.of(first.repositoryId()), repo.repositoryIds());
    }

    @Test
    void ensureDefaultRepositoryRejectsBlankMissingAndNonFilePaths() throws Exception {
        TxtTaskRepository repo = new TxtTaskRepository();
        assertThrows(IOException.class, () -> repo.ensureDefaultRepository(null));
        assertThrows(IOException.class, () -> repo.ensureDefaultRepository("  "));
        assertThrows(IOException.class, () -> repo.ensureDefaultRepository(tempDir.resolve("absent").toString()));

        Path root = tempDir.resolve("badproj");
        Files.createDirectories(root);
        Files.createDirectories(root.resolve("beanbot_todo.txt"));
        assertThrows(IOException.class, () -> repo.ensureDefaultRepository(root.toString()));
    }

    @Test
    void listenerNullIgnoredThrowingListenerDoesNotBlockOthersAndRemovalWorks() {
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r-listen", tempDir.resolve("l.txt").toString(), "L");
        // The registration loads asynchronously and fires RELOADED; settle that
        // load before attaching listeners so the recorder only sees add/delete.
        repo.awaitIoIdle();
        repo.addListener(null);
        List<String> events = new ArrayList<>();
        TxtTaskRepository.RepositoryListener recorder =
                (repoId, type, taskId) -> events.add(type.name() + ":" + taskId);
        repo.addListener((repoId, type, taskId) -> {
            throw new IllegalStateException("listener boom");
        });
        repo.addListener(recorder);

        TaskRecord added = repo.add("r-listen", new TaskInput("open", "", "Heard", "", "", "", 0, 0));
        assertNotNull(added);
        assertEquals(List.of("ADDED:" + added.id()), events, "a throwing listener must not block later listeners");

        repo.removeListener(recorder);
        assertTrue(repo.delete("r-listen", added.id()));
        assertEquals(1, events.size(), "removed listener receives nothing further");
        repo.awaitIoIdle();
    }

    @Test
    void reloadOnEdtReadsAsynchronouslyAndLoadFailureReturnsFalse() throws Exception {
        Path txt = tempDir.resolve("edt.txt");
        Files.writeString(txt, "(A) 2026-08-02 Edt loaded id:t-edt\n");
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r-edt", txt.toString(), "E");
        repo.awaitIoIdle();

        boolean[] result = new boolean[1];
        SwingUtilities.invokeAndWait(() -> result[0] = repo.reload("r-edt"));
        assertTrue(result[0]);
        repo.awaitIoIdle();
        assertEquals(1, repo.list("r-edt").size());

        Path dirAsFile = tempDir.resolve("dirfile");
        Files.createDirectories(dirAsFile);
        repo.registerRepository("r-dir", dirAsFile.toString(), "D");
        assertFalse(repo.reload("r-dir"), "reading a directory must fail loadSync cleanly");
        repo.awaitIoIdle();
    }

    @Test
    void persistCreatesMissingParentDirectories() {
        TxtTaskRepository repo = new TxtTaskRepository();
        Path nested = tempDir.resolve("deep/deeper/tasks.txt");
        repo.registerRepository("r-nested", nested.toString(), "Deep");

        repo.add("r-nested", new TaskInput("open", "", "Nested task", "", "", "", 0, 0));
        repo.awaitIoIdle();

        assertTrue(Files.isRegularFile(nested));
    }

    @Test
    void persistFailureKeepsInMemoryCache() throws Exception {
        Path blocker = tempDir.resolve("blocker");
        Files.writeString(blocker, "not a directory");
        TxtTaskRepository repo = new TxtTaskRepository();
        repo.registerRepository("r-blocked", blocker.resolve("tasks.txt").toString(), "Blocked");

        TaskRecord added = repo.add("r-blocked",
                new TaskInput("open", "", "Still here", "", "", "", 0, 0));
        repo.awaitIoIdle();

        assertNotNull(added);
        assertEquals(List.of(added), repo.list("r-blocked"), "a failed write never drops the in-memory cache");
        assertFalse(Files.isRegularFile(blocker.resolve("tasks.txt")));
    }
}
