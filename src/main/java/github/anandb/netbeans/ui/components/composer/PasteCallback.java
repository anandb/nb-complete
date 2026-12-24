package github.anandb.netbeans.ui.components.composer;

import github.anandb.netbeans.model.AttachedFile;
import java.util.List;
import java.util.Set;

/**
 * Callback interface for paste/attachment operations. Implementations handle
 * the lifecycle of adding file attachments to the active chat session.
 */
public interface PasteCallback {

    /** Returns true if the session can accept another embedded attachment. */
    boolean canAddAttachment();

    /** Returns true if the session can accept another reference-only attachment. */
    default boolean canAddReference() {
        return canAddAttachment();
    }

    /** Remaining embedded attachment slots (snapshotted on the EDT before async I/O). */
    default int remainingEmbeddedSlots() {
        return canAddAttachment() ? AttachmentManager.MAX_ATTACHMENTS : 0;
    }

    /** Remaining reference-only attachment slots (snapshotted on the EDT before async I/O). */
    default int remainingReferenceSlots() {
        return canAddReference() ? AttachmentManager.MAX_REFERENCES : 0;
    }

    /** Snapshot of reference URIs already attached to the composer. */
    default Set<String> existingReferenceUris() {
        return Set.of();
    }

    /** Monotonic composer epoch; incremented when attachments are cleared or sent. */
    default long attachmentEpoch() {
        return 0L;
    }

    /** Called when a single attachment has been successfully added. */
    void onAttachmentAdded(AttachedFile file);

    /**
     * Called on the EDT when a batch of dropped or sent files finishes background
     * preparation. Implementations add eligible files once, refresh the toolbar
     * badge once, and emit at most one status notification.
     */
    default void onBatchPrepared(
            List<AttachedFile> prepared,
            boolean refCapExceeded,
            boolean embeddedCapExceeded,
            boolean oversizeSeen,
            String firstError) {
        for (AttachedFile file : prepared) {
            onAttachmentAdded(file);
        }
        if (oversizeSeen) {
            onAttachmentTooLarge();
        } else if (refCapExceeded) {
            onReferenceLimitReached();
        } else if (embeddedCapExceeded) {
            onAttachmentLimitReached();
        } else if (firstError != null) {
            onError(firstError);
        }
    }

    /** Called when the attachment operation fails with the given error message. */
    void onError(String message);

    /** Called when the session's attachment limit has been reached. */
    void onAttachmentLimitReached();

    /**
     * Called after one or more files were added programmatically or via the
     * file chooser (paste uses {@link #onAttachmentAdded} instead). The files
     * are already in the manager; implementations only react (status, tooltip).
     */
    default void onFilesAttached(List<AttachedFile> added) {
    }

    /** Called when a paste-provided file was rejected by the size cap. */
    default void onAttachmentTooLarge() {
    }

    /** Called when the reference-only attachment cap is reached; the default
     *  falls back to the generic limit notification. */
    default void onReferenceLimitReached() {
        onAttachmentLimitReached();
    }
}
