package github.anandb.netbeans.ui.components.chat;




/**
 * Adapts panel state for {@link MessageEntryRenderer}.
 */
final class RenderHost implements MessageEntryRenderer.Host {

    private final ChatThreadPanel panel;

    RenderHost(ChatThreadPanel panel) {
        this.panel = panel;
    }

    @Override
    public boolean isBatchMode() {
        return panel.isBatchMode();
    }

    @Override
    public boolean isAllBlocksExpanded() {
        return panel.isAllBlocksExpanded();
    }

    @Override
    public String ensureCurrentSessionId() {
        return panel.ensureCurrentSessionId();
    }

    @Override
    public void recordSeen(String sessionId, String messageId) {
        panel.recordSeen(sessionId, messageId);
    }

    @Override
    public void trimMessages() {
        panel.trimMessages();
    }
}
