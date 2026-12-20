package github.anandb.netbeans.ui.components.chat;

import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import java.awt.Component;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.swing.JPanel;

/**
 * Tracks queued user messages and applies the queued indicator to their bubbles.
 */
final class QueuedMessageTracker {

    private final JPanel messagesContainer;

    /** Message IDs that are queued (not yet posted to the server). */
    private final Set<String> queuedMessageIds = ConcurrentHashMap.newKeySet();

    /** Queued user bubbles, keyed by message ID, for updating the indicator. */
    private final Map<String, MessageBubble> queuedBubbles = new ConcurrentHashMap<>();

    QueuedMessageTracker(JPanel messagesContainer) {
        this.messagesContainer = messagesContainer;
    }

    /**
     * Applies or clears the queued indicator on a message, whether the bubble is already drawn
     * or arrives later.
     */
    void setQueued(String messageId, boolean queued) {
        if (messageId == null) {
            return;
        }
        if (!queued) {
            remove(messageId);
            return;
        }
        queuedMessageIds.add(messageId);
        for (Component child : messagesContainer.getComponents()) {
            if (child instanceof MessageBubble bubble && messageId.equals(bubble.getMessageId())) {
                bubble.setQueued(true);
                queuedBubbles.put(messageId, bubble);
            }
        }
    }

    void remove(String messageId) {
        if (messageId != null) {
            queuedMessageIds.remove(messageId);
            MessageBubble b = queuedBubbles.remove(messageId);
            if (b != null) {
                b.setQueued(false);
            }
        }
    }

    void clear() {
        for (MessageBubble bubble : queuedBubbles.values()) {
            bubble.setQueued(false);
        }
        queuedBubbles.clear();
        queuedMessageIds.clear();
    }

    /** Drops bookkeeping for a removed bubble without touching the detached component. */
    void forget(String messageId) {
        if (messageId != null) {
            queuedBubbles.remove(messageId);
            queuedMessageIds.remove(messageId);
        }
    }

    boolean isQueued(String messageId) {
        return messageId != null && queuedMessageIds.contains(messageId);
    }

    void track(String messageId, MessageBubble bubble) {
        queuedBubbles.put(messageId, bubble);
    }

    boolean isEmpty() {
        return queuedMessageIds.isEmpty() && queuedBubbles.isEmpty();
    }

    void discard() {
        queuedMessageIds.clear();
        queuedBubbles.clear();
    }
}
