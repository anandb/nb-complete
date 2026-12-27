package github.anandb.netbeans.ui.components.messagebubble;


import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** In-place compaction replacement: the whole body re-renders, even when it shrinks. */
@ExtendWith(EdtTestMethodExtension.class)
class MessageBubbleCompactionTest {

    @Test
    void replacingWithAShorterBodyRerendersTheWholeValue() {
        MessageBubble bubble = new MessageBubble(MessageType.compaction_update,
                "a considerably longer accumulated body", "compaction:c1",
                "Compacting context", MessageBubble.AvatarPosition.NONE);

        bubble.replaceCompaction("Context compacted", "short");

        assertEquals("short", bubble.getRawText());
        assertEquals("short", bubble.childPanes().get(0).getContentToCopy().strip(),
                "the rendered body must be the replacement, not the stale longer text");
    }

    @Test
    void clearingTheBodyEmptiesTheRenderedPane() {
        MessageBubble bubble = new MessageBubble(MessageType.compaction_update,
                "draft summary", "compaction:c1",
                "Compacting context", MessageBubble.AvatarPosition.NONE);

        bubble.replaceCompaction("Compacting context", "");

        assertEquals("", bubble.getRawText());
        assertEquals("", bubble.childPanes().get(0).getContentToCopy().strip());
    }
}
