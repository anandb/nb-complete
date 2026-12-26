package github.anandb.netbeans.ui.components.session;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import github.anandb.netbeans.model.AttachedFile;

/**
 * The prompt pieces assembled before the RPC. {@code attachedFiles} is kept so a failed
 * send can put the files back in the composer — the payload cleared them.
 */
record PromptPayload(List<Map<String, Object>> fileBlocks,
        String clientMessageId, List<AttachedFile> attachedFiles, Consumer<String> onError) {
    PromptPayload(List<Map<String, Object>> fileBlocks,
            String clientMessageId, List<AttachedFile> attachedFiles) {
        this(fileBlocks, clientMessageId, attachedFiles, null);
    }
}
