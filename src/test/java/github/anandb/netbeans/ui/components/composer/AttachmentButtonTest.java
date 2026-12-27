package github.anandb.netbeans.ui.components.composer;




import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(EdtTestMethodExtension.class)
class AttachmentButtonTest {

    @TempDir
    private Path tempDir;

    /** Records which outcome notifications the button fired. */
    private static final class RecordingCallback implements PasteCallback {
        final List<String> events = new ArrayList<>();

        @Override
        public boolean canAddAttachment() {
            return true; // AttachmentButton owns the cap check before notifying
        }

        @Override
        public void onAttachmentAdded(AttachedFile file) {
            events.add("added:" + file.filename());
        }

        @Override
        public void onError(String message) {
            events.add("error");
        }

        @Override
        public void onAttachmentLimitReached() {
            events.add("limit");
        }

        @Override
        public void onReferenceLimitReached() {
            events.add("refLimit");
        }

        @Override
        public void onFilesAttached(List<AttachedFile> added) {
            events.add("filesAttached:" + added.size());
        }

        @Override
        public void onAttachmentTooLarge() {
            events.add("tooLarge");
        }
    }

    private static AttachedFile file(String name, long size) {
        return new AttachedFile(name, "text/plain", new byte[0], size, "file:///" + name);
    }

    @Test
    void attachFileAddsAndNotifies() {
        RecordingCallback callback = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, callback, null);

        assertTrue(button.attachFile(file("a.txt", 10)));
        assertEquals(1, manager.size());
        assertEquals(List.of("filesAttached:1"), callback.events);
    }

    @Test
    void attachFileRejectsOversizeWithTooLargeNotification() {
        RecordingCallback callback = new RecordingCallback();
        AttachmentButton button = new AttachmentButton(new AttachmentManager(), callback, null);

        assertFalse(button.attachFile(file("big.txt", Long.MAX_VALUE)));
        assertEquals(List.of("tooLarge"), callback.events);
    }

    @Test
    void attachFileHonorsCountCap() {
        RecordingCallback callback = new RecordingCallback();
        AttachmentButton button = new AttachmentButton(new AttachmentManager(), callback, null);

        assertTrue(button.attachFile(file("a.txt", 1)));
        assertTrue(button.attachFile(file("b.txt", 1)));
        assertFalse(button.attachFile(file("c.txt", 1)));
        assertEquals("limit", callback.events.get(callback.events.size() - 1));
    }

    @Test
    void attachFilesReturnsAddedCountAndSkipsOversize() throws IOException {
        RecordingCallback callback = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, callback, null);

        Path small = Files.writeString(tempDir.resolve("small.txt"), "hello");
        Path big = tempDir.resolve("big.bin");
        try (RandomAccessFile raf = new RandomAccessFile(big.toFile(), "rw")) {
            raf.setLength(AttachmentManager.MAX_ATTACHMENT_SIZE + 1);
        }
        Path small2 = Files.writeString(tempDir.resolve("small2.txt"), "world");

        int added = button.attachFiles(new File[] {
                small.toFile(), big.toFile(), small2.toFile()});
        assertEquals(2, added);
        assertEquals(2, manager.size());
        assertEquals(List.of("filesAttached:2"), callback.events);
    }

    @Test
    void referenceAttachmentBypassesSizeCapAndLinksResource() {        RecordingCallback callback = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, callback, null);

        AttachedFile ref = new AttachedFile(
                "huge.log", "text/plain", new byte[0],
                AttachmentManager.MAX_ATTACHMENT_SIZE + 1, "file:///huge.log", true);
        assertTrue(manager.add(ref));
        assertEquals(1, manager.size());

        List<Map<String, Object>> blocks = manager.buildFileBlocks(true, true, false);
        assertEquals(1, blocks.size());
        assertEquals("resource_link", blocks.get(0).get("type"));
        assertEquals("file:///huge.log", blocks.get(0).get("uri"));
    }

    @Test
    void attachFileAcceptsOversizeReference() {
        RecordingCallback callback = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AttachmentButton button = new AttachmentButton(manager, callback, null);

        AttachedFile ref = new AttachedFile(
                "huge.log", "text/plain", new byte[0],
                AttachmentManager.MAX_ATTACHMENT_SIZE + 1, "file:///huge.log", true);
        assertTrue(button.attachFile(ref));
        // Re-attaching the same reference URI succeeds without adding a duplicate.
        assertTrue(button.attachFile(ref));
        assertEquals(1, manager.size());
        assertEquals(List.of("filesAttached:1"), callback.events);
    }

    @Test
    void referenceCapIsTwenty() {
        AttachmentManager manager = new AttachmentManager();
        for (int i = 0; i < AttachmentManager.MAX_REFERENCES; i++) {
            assertTrue(manager.add(new AttachedFile(
                    "f" + i + ".txt", "text/plain", new byte[0], 1,
                    "file:///f" + i + ".txt", true)), "reference " + i + " should fit");
        }
        assertFalse(manager.add(new AttachedFile(
                "over.txt", "text/plain", new byte[0], 1, "file:///over.txt", true)));
        // Embedded files still cap at MAX_ATTACHMENTS even with reference slots free
        assertFalse(manager.add(new AttachedFile("big.bin", "application/octet-stream",
                new byte[0], AttachmentManager.MAX_ATTACHMENT_SIZE + 1, "file:///big.bin")));
    }

    @Test
    void selectProjectFilesBridgeAddsDeduplicatesAndRemovesAcrossSearches() throws IOException {
        Path first = Files.writeString(tempDir.resolve("ChatThreadPanel.java"), "class ChatThreadPanel {}");
        Path second = Files.writeString(tempDir.resolve("pom.xml"), "<project/>");
        FileObject fo1 = FileUtil.toFileObject(FileUtil.normalizeFile(first.toFile()));
        FileObject fo2 = FileUtil.toFileObject(FileUtil.normalizeFile(second.toFile()));

        RecordingCallback callback = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        AtomicInteger openCalls = new AtomicInteger();
        AttachmentButton button = new AttachmentButton(manager, callback, null,
                (owner, bridge) -> {
                    openCalls.incrementAndGet();
                    assertFalse(bridge.isSelected(fo1));
                    assertTrue(bridge.select(fo1));
                    assertTrue(bridge.isSelected(fo1));
                    assertEquals(1, bridge.selectedCount());

                    // Duplicate select is a no-op that still reports selected.
                    assertTrue(bridge.select(fo1));
                    assertEquals(1, bridge.selectedCount());

                    // Adding a file from a subsequent search accumulates.
                    assertTrue(bridge.select(fo2));
                    assertEquals(2, bridge.selectedCount());

                    // Clicking again deselects only that file.
                    assertTrue(bridge.deselect(fo1));
                    assertFalse(bridge.isSelected(fo1));
                    assertTrue(bridge.isSelected(fo2));
                    assertEquals(1, bridge.selectedCount());
                });

        button.selectProjectFiles();

        assertEquals(1, openCalls.get());
        assertEquals(1, manager.size());
        assertTrue(manager.getAttachments().get(0).reference());
        assertEquals("pom.xml", manager.getAttachments().get(0).filename());
        assertEquals(List.of("filesAttached:1", "filesAttached:1"), callback.events);
    }

    @Test
    void selectProjectFilesBridgeOpensAtCapToAllowDeselectAndRejectsExtraAdds() throws IOException {
        Path extra = Files.writeString(tempDir.resolve("Extra.java"), "class Extra {}");
        FileObject extraFo = FileUtil.toFileObject(FileUtil.normalizeFile(extra.toFile()));
        Path existing = Files.writeString(tempDir.resolve("Existing.java"), "class Existing {}");
        FileObject existingFo = FileUtil.toFileObject(FileUtil.normalizeFile(existing.toFile()));

        RecordingCallback callback = new RecordingCallback();
        AttachmentManager manager = new AttachmentManager();
        manager.add(AttachedFile.reference(existing.toFile()));
        for (int i = 1; i < AttachmentManager.MAX_REFERENCES; i++) {
            manager.add(new AttachedFile("f" + i + ".java", "text/plain",
                    new byte[0], 1, "file:///f" + i + ".java", true));
        }

        AttachmentButton button = new AttachmentButton(manager, callback, null,
                (owner, bridge) -> {
                    assertEquals(AttachmentManager.MAX_REFERENCES, bridge.selectedCount());
                    assertFalse(bridge.select(extraFo));
                    assertTrue(bridge.deselect(existingFo));
                    assertTrue(bridge.select(extraFo));
                });

        button.selectProjectFiles();

        assertEquals(AttachmentManager.MAX_REFERENCES, manager.size());
        assertEquals(List.of("refLimit", "filesAttached:1"), callback.events);
    }
}
