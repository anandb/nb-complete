package github.anandb.netbeans.ui.components.chat;



import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;

import github.anandb.netbeans.contract.PinnedMessageControl;
import github.anandb.netbeans.model.Message;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.ui.components.welcome.StartupInfoBubble;
import github.anandb.netbeans.ui.platform.PlatformBridge;

/**
 * Adapts panel state and rendering for {@link SessionReplayCoordinator}.
 */
final class ReplayHost implements SessionReplayCoordinator.Host {

    private final ChatThreadPanel panel;
    private final MessageEntryRenderer renderer;

    ReplayHost(ChatThreadPanel panel, MessageEntryRenderer renderer) {
        this.panel = panel;
        this.renderer = renderer;
    }

    @Override
    public String ensureCurrentSessionId() {
        return panel.ensureCurrentSessionId();
    }

    @Override
    public String currentSessionId() {
        return panel.getCurrentSessionId();
    }

    @Override
    public SessionLoadBuffer createLoadBuffer(String sessionId, Consumer<String> onSeen) {
        int cap = panel.isKeepOlderMessages() ? 0 : panel.currentMaxMessages();
        PinnedMessageControl pinStore = PlatformBridge.serviceSafe(PinnedMessageControl.class);
        return new SessionLoadBuffer(
                sessionId,
                cap,
                renderer.ignoresMessageIdForStreaming(),
                renderer.separateBubblesPerReplayChunk(),
                id -> pinStore != null && pinStore.isPinned(sessionId, id),
                onSeen);
    }

    @Override
    public List<Message> tailWithPinned(List<Message> messages) {
        return panel.tailWithPinned(messages, Message::id, Message::type);
    }

    @Override
    public void setBatchMode(boolean batch) {
        panel.setBatchMode(batch);
    }

    @Override
    public void resetCacheRestore() {
        panel.resetCacheRestore();
    }

    @Override
    public void stopFlushTimer() {
        panel.stopFlushTimer();
    }

    @Override
    public void restartFlushTimer() {
        panel.restartFlushTimer();
    }

    @Override
    public StartupInfoBubble currentStartupCard() {
        return renderer.currentStartupCard();
    }

    @Override
    public void addStartupInfoBubble(String text, boolean wasAtBottom) {
        renderer.addStartupInfoBubble(text, wasAtBottom);
    }

    @Override
    public void renderCompactionEntry(ProcessedMessage pm) {
        renderer.renderCompactionEntry(pm);
    }

    @Override
    public void processMessageSections(ProcessedMessage pm, String text, String role,
            boolean wasAtBottom, boolean replayRender) {
        renderer.processMessageSections(pm, text, role, wasAtBottom, replayRender);
    }

    @Override
    public void addSingleBubble(MessageType type, String text, String messageId, String toolTitle,
            boolean streaming, boolean wasAtBottom, Level severity) {
        renderer.addSingleBubble(type, text, messageId, toolTitle, streaming, wasAtBottom, severity);
    }

    @Override
    public void trimMessages() {
        panel.trimMessages();
    }

    @Override
    public void removeBlankBubbles(int recentTurns, boolean wasAtBottom) {
        renderer.removeBlankBubbles(recentTurns, wasAtBottom);
    }

    @Override
    public void assignMissingMessageIds() {
        renderer.assignMissingMessageIds();
    }

    @Override
    public void drainMessageQueueIfIdle() {
        panel.drainMessageQueueIfIdle();
    }

    @Override
    public void stopStreaming() {
        renderer.stopStreaming();
    }

    @Override
    public void cleanupStreaming() {
        panel.cleanupStreaming();
    }

    @Override
    public void resetLastUserTimestamp() {
        renderer.resetLastUserTimestamp();
    }
}
