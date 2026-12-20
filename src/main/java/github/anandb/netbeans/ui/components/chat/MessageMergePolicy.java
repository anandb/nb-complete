package github.anandb.netbeans.ui.components.chat;

/**
 * Pure merge and placeholder rules for streamed message bubbles.
 */
final class MessageMergePolicy {

    private MessageMergePolicy() {
    }

    /**
     * True when the whole text is nothing but dots — the empty-message
     * placeholder some harnesses/models emit between tool calls ("."), which
     * must never become its own bubble. A dot continuing real text is not a
     * placeholder: that bubble already exists and is merged instead.
     */
    static boolean isDotPlaceholder(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) != '.') {
                return false;
            }
        }
        return true;
    }

    static boolean canMergeMessages(String messageId, String existingMessageId) {
        if (messageId == null || existingMessageId == null) {
            return (messageId == null && existingMessageId == null);
        }
        if (messageId.equals(existingMessageId)) {
            return true;
        }
        // Handle streaming suffix IDs like "msg1_0"/"msg1_1" or "msg1-0"/"msg1-1".
        // If one is a strict prefix of the other followed by a separator, merge.
        return messageId.startsWith(existingMessageId + "-") || existingMessageId.startsWith(messageId + "-")
            || messageId.startsWith(existingMessageId + "_") || existingMessageId.startsWith(messageId + "_");
    }
}
