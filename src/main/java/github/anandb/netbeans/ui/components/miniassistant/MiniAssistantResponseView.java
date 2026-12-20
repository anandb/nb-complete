package github.anandb.netbeans.ui.components.miniassistant;


import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import javax.swing.BorderFactory;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;
import github.anandb.netbeans.ui.components.messagebubble.MessageBubble;
import github.anandb.netbeans.ui.common.RoundedPanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Response pane content, bubble rendering and navigation for the mini assistant. */
final class MiniAssistantResponseView {

    private final JPanel responsePane;
    private final JScrollPane responseScrollPane;

    /** Hosts the bubble shown in the response pane so a sent prompt can grey the old answer. */
    private final MiniAssistantResponseHost responseHost = new MiniAssistantResponseHost();
    private int currentBubbleIndex = -1;
    private boolean isAutoTrackingLatest = true;
    private String displayedMessageId;
    private String displayedText;

    /** Sidebar bubble the mini view was mirroring when the user sent; it stays dimmed. */
    private MessageBubble displayedSource;
    private MessageBubble dimmedSource;

    /** Local streaming mirror of {@link #displayedSource}; null after finalization. */
    private MessageBubble miniBubble;

    MiniAssistantResponseView() {
        responsePane = new MiniAssistantScrollablePanel(new BorderLayout());
        responsePane.setOpaque(true);
        responsePane.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        responsePane.add(responseHost, BorderLayout.CENTER);

        responseScrollPane = new JScrollPane(responsePane);
        responseScrollPane.setBorder(BorderFactory.createEmptyBorder());
        responseScrollPane.setOpaque(false);
        responseScrollPane.getViewport().setOpaque(false);
        applyScrollSpeed();
        responseScrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    }

    JScrollPane component() {
        return responseScrollPane;
    }

    /** Wheel step for the response pane; kept in sync with the Chat Behavior preference. */
    void applyScrollSpeed() {
        responseScrollPane.getVerticalScrollBar()
                .setUnitIncrement(PluginSettings.getChatScrollSpeed());
    }

    void applyTheme(ColorTheme theme) {
        responsePane.setBackground(theme.background());
        if (responsePane.getParent() instanceof JViewport vp) {
            vp.setBackground(theme.background());
            vp.setOpaque(true);
            if (vp.getParent() instanceof JScrollPane sp) {
                sp.setBackground(theme.background());
                sp.setOpaque(true);
            }
        }
    }

    void beginTurn() {
        isAutoTrackingLatest = true;
        currentBubbleIndex = -1;
        // A turn is starting (Enter/send here, or a message sent from the main panel): the
        // answer on screen belongs to the previous turn, so grey it out until a new one
        // arrives. It is un-greyed by displayBubble once the sidebar produces the next bubble.
        dimmedSource = displayedSource;
        responseHost.setDimmed(dimmedSource != null);
    }

    void resetDisplayedMessage() {
        displayedMessageId = null;
        displayedText = null;
    }

    void finishTurn(boolean dialogVisible) {
        // The turn is over: nothing supersedes the old answer any more, so un-grey it
        // (a response that did arrive has already replaced it undimmed).
        dimmedSource = null;
        responseHost.setDimmed(false);
        if (dialogVisible) {
            if (miniBubble != null && miniBubble.isStreaming()) {
                miniBubble.finalizeStreaming(false);
            } else {
                syncLatestBubble();
            }
        }
    }

    void navigateAssistantBubble(int direction) {
        List<MessageBubble> bubbles = getAssistantBubbles();
        if (bubbles.isEmpty()) return;

        if (currentBubbleIndex == -1) {
            currentBubbleIndex = bubbles.size() - 1;
        }

        currentBubbleIndex += direction;
        currentBubbleIndex = Math.max(0, Math.min(bubbles.size() - 1, currentBubbleIndex));
        isAutoTrackingLatest = (currentBubbleIndex == bubbles.size() - 1);

        displayBubble(bubbles.get(currentBubbleIndex));
    }

    private List<MessageBubble> getAssistantBubbles() {
        return responseBubbles(mb -> "assistant".equals(mb.getRole()));
    }

    private List<MessageBubble> responseBubbles(Predicate<MessageBubble> filter) {
        if (!SwingUtilities.isEventDispatchThread()) {
            try {
                List<MessageBubble>[] result = new List[]{List.of()};
                SwingUtilities.invokeAndWait(() -> result[0] = responseBubbles(filter));
                return result[0];
            } catch (InterruptedException | InvocationTargetException ex) {
                return List.of();
            }
        }
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc == null || tc.getChatThreadPanel() == null) return List.of();

        List<MessageBubble> bubbles = new ArrayList<>();
        Component[] comps = tc.getChatThreadPanel().getMessagesContainer().getComponents();
        for (Component c : comps) {
            if (c instanceof MessageBubble mb && filter.test(mb)) {
                bubbles.add(mb);
            }
        }
        return bubbles;
    }

    private void displayBubble(MessageBubble realBubble) {
        responseHost.removeAll();

        // Mirror the source bubble's own streaming state. Gating this on the dialog's
        // isProcessing flag re-rendered the full HTML per chunk whenever that flag
        // lagged (it is only flipped on processing events), which paid FitEditorPane
        // parsing for every chunk. The JTextArea streams; HTML renders once.
        boolean streaming = realBubble.isStreaming();
        MessageBubble localBubble = new MessageBubble(MessageType.agent_message_chunk,
            realBubble.getRawText(), realBubble.getMessageId(), null,
            MessageBubble.AvatarPosition.NONE, streaming, null);

        styleAsMiniBubble(localBubble);
        reduceFontSize(localBubble);
        responseHost.add(localBubble, BorderLayout.CENTER);

        localBubble.setFontSizeOverride(Math.max(9, ThemeManager.getFont().getSize() - 2));
        if (!streaming) {
            // Complete messages render immediately; only a live streaming turn
            // keeps the JTextArea and finalizes in onProcessingChanged(false).
            localBubble.finalizeStreaming(false);
        }
        miniBubble = streaming ? localBubble : null;

        displayedSource = realBubble;
        // A new answer un-dims itself; the one that was showing when the user sent stays grey
        // until the sidebar produces the next bubble.
        responseHost.setDimmed(realBubble == dimmedSource);

        responseHost.revalidate();
        responseHost.repaint();
    }

    private void reduceFontSize(Component comp) {
        if (comp.getFont() != null) {
            Font f = comp.getFont();
            comp.setFont(f.deriveFont(Math.max(10f, f.getSize() - 1f)));
        }
        if (comp instanceof JEditorPane) {
            JEditorPane pane = (JEditorPane) comp;
            pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        }
        if (comp instanceof Container) {
            for (Component c : ((Container) comp).getComponents()) {
                reduceFontSize(c);
            }
        }
    }

    private void syncLatestBubble() {
        List<MessageBubble> bubbles = getAssistantBubbles();
        if (bubbles.isEmpty()) return;

        if (isAutoTrackingLatest) {
            currentBubbleIndex = bubbles.size() - 1;
        }
        MessageBubble latest = bubbles.get(currentBubbleIndex);
        String id = latest.getMessageId() != null ? latest.getMessageId() : "";
        String text = latest.getRawText() != null ? latest.getRawText() : "";

        if (id.equals(displayedMessageId) && text.equals(displayedText)) {
            return;
        }

        if (miniBubble != null && displayedSource == latest && miniBubble.isStreaming()) {
            String previous = miniBubble.getRawText();
            if (text.startsWith(previous)) {
                miniBubble.appendText(text.substring(previous.length()));
                miniBubble.flushUpdate(true);
                responseHost.revalidate();
                responseHost.repaint();
                displayedMessageId = id;
                displayedText = text;
                return;
            }
        }

        displayedMessageId = id;
        displayedText = text;
        displayBubble(latest);
    }

    void syncLatestIfTracking(boolean dialogVisible) {
        if (isAutoTrackingLatest && dialogVisible) {
            syncLatestBubble();
        }
    }

    private void styleAsMiniBubble(MessageBubble mb) {
        mb.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        mb.setOpaque(false); // Let responsePane background show through margins
        if (mb.getLayout() instanceof GridBagLayout gb) {
            for (Component c : mb.getComponents()) {
                GridBagConstraints gbc = gb.getConstraints(c);
                gbc.insets = new Insets(0, 0, 0, 0);
                gbc.weightx = 1.0;
                gbc.weighty = 1.0;
                gbc.fill = GridBagConstraints.BOTH;
                gb.setConstraints(c, gbc);
                if (c instanceof RoundedPanel rp) {
                    rp.setDropShadow(false); // compact mini view, no bubble shadow
                    rp.setBorder(BorderFactory.createEmptyBorder());
                }
            }
        }
    }

    void copyContent() {
        Component[] comps = responseHost.getComponents();
        if (comps.length > 0 && comps[0] instanceof MessageBubble) {
            MessageBubble bubble = (MessageBubble) comps[0];
            String text = bubble.getRawText();
            int start = text.indexOf("```");
            if (start != -1) {
                int firstNewline = text.indexOf('\n', start);
                if (firstNewline != -1) {
                    int end = text.indexOf("```", firstNewline);
                    if (end != -1) {
                        String code = text.substring(firstNewline + 1, end).trim();
                        StringSelection selection = new StringSelection(code);
                        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
                        return;
                    }
                }
            }
            StringSelection selection = new StringSelection(text);
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
        }
    }

    void updateResponsePane() {
        String sessionId = PlatformBridge.sessionControl().getCurrentSessionId();

        List<MessageBubble> bubbles = getAssistantBubbles();
        if (!bubbles.isEmpty()) {
            currentBubbleIndex = bubbles.size() - 1;
            displayBubble(bubbles.get(currentBubbleIndex));
        } else {
            currentBubbleIndex = -1;
            responseHost.removeAll();

            String msg = (sessionId == null) ? "Start a chat from the main sidebar to begin." : "Ready to help.";

            MessageBubble bubble = new MessageBubble(MessageType.agent_message_chunk,
                msg, "mini_0", null,
                MessageBubble.AvatarPosition.NONE, false, null);

            styleAsMiniBubble(bubble);
            reduceFontSize(bubble);

            responseHost.add(bubble, BorderLayout.CENTER);

            bubble.setFontSizeOverride(Math.max(9, ThemeManager.getFont().getSize() - 2));
            bubble.finalizeStreaming(false);
            displayedSource = null;
            responseHost.setDimmed(false);

            responseHost.revalidate();
            responseHost.repaint();
        }
    }
}
