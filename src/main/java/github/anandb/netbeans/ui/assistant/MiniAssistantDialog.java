package github.anandb.netbeans.ui.assistant;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.prefs.PreferenceChangeListener;
import java.util.stream.Collectors;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.RequestProcessor;
import org.openide.util.Utilities;
import com.fasterxml.jackson.databind.JsonNode;
import org.openide.windows.Mode;
import org.openide.windows.WindowManager;

import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ShortcutUtils;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.ui.chat.MessageBubble;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.ui.composer.AttachmentButton;
import github.anandb.netbeans.ui.composer.AttachmentManager;
import github.anandb.netbeans.ui.composer.AutocompleteManager;
import github.anandb.netbeans.ui.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.composer.PasteCallback;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.components.RoundedPanel;
import github.anandb.netbeans.ui.platform.PlatformBridge;

public class MiniAssistantDialog extends JDialog {

    private static MiniAssistantDialog instance;

    /** Attachment file reads; keeps the common pool free. */
    private static final RequestProcessor ATTACH_RP = new RequestProcessor("ACP-MiniAttach", 2);
    private PlaceholderTextArea inputArea;

    /** Scroll pane plus the attachment row; its preferred height sizes the input area. */
    private JPanel inputWrapper;
    private JPanel responsePane;
    private JScrollPane responseScrollPane;
    private JSplitPane splitPane;
    private final MiniAssistantProgressHeader progressHeader;

    /** Applies chat scroll-speed changes to the open mini assistant without a reload. */
    private final PreferenceChangeListener scrollSpeedListener = evt -> {
        if (PreferenceKeys.CHAT_SCROLL_SPEED.equals(evt.getKey())) {
            SwingUtilities.invokeLater(this::applyScrollSpeed);
        }
    };
    private KeyEventDispatcher keyDispatcher;

    private static final Set<String> DISALLOWED_MINI_COMMANDS = Set.of(
        "/model", "/models", "/level", "/sessions", "/agents"
    );

    private AutocompleteManager autocompleteManager;
    private AttachmentManager attachmentManager;
    private AttachmentButton attachmentButton;

    /** For {@link MiniAssistantKeyDispatcher}. */
    PlaceholderTextArea inputArea() {
        return inputArea;
    }

    /** For {@link MiniAssistantKeyDispatcher}. */
    AutocompleteManager autocompleteManager() {
        return autocompleteManager;
    }

    private final MiniAssistantInteractionStrip interactionStrip;

    // Navigation state
    private int currentBubbleIndex = -1;
    private boolean isAutoTrackingLatest = true;
    private String lastSentText;
    private boolean isProcessing;
    private String displayedMessageId;
    private String displayedText;


    /** Hosts the bubble shown in the response pane so a sent prompt can grey the old answer. */
    private final MiniAssistantResponseHost responseHost = new MiniAssistantResponseHost();

    /** Sidebar bubble the mini view was mirroring when the user sent; it stays dimmed. */
    private MessageBubble displayedSource;
    private MessageBubble dimmedSource;

    /** Local streaming mirror of {@link #displayedSource}; null after finalization. */
    private MessageBubble miniBubble;

    public static synchronized MiniAssistantDialog getInstance() {
        if (instance == null) {
            instance = new MiniAssistantDialog();
        }
        return instance;
    }

    /**
     * The open mini assistant, or {@code null} when the user never opened it. Callers that
     * only want to update an existing window use this instead of {@link #getInstance()},
     * which constructs a dialog (and fails in headless test runs).
     */
    public static synchronized MiniAssistantDialog getInstanceIfCreated() {
        return instance;
    }

    public static void closeIfVisible() {
        if (instance != null && instance.isVisible()) {
            if (SwingUtilities.isEventDispatchThread()) {
                instance.setVisible(false);
            } else {
                SwingUtilities.invokeLater(() -> {
                    if (instance != null && instance.isVisible()) {
                        instance.setVisible(false);
                    }
                });
            }
        }
    }

    private MiniAssistantDialog() {
        // Owner must be a SHOWING window (the main IDE frame). With a null owner
        // Java assigns a private hidden frame; the AWT focus spec then marks the
        // dialog non-focusable on X11 (WM_HINTS InputHint=False), so i3wm can
        // never give it keyboard focus, and without a real transient_for i3
        // tiles it instead of floating it — clicking any other window takes the
        // container focus and the dialog drops out of view. With a showing owner
        // the dialog is focusable AND transient, so i3 floats it above tiles.
        super(WindowManager.getDefault().getMainWindow(), false);
        // Keep _NET_WM_STATE_ABOVE for WMs that honour it (i3 ignores it).
        setAlwaysOnTop(true);
        MiniAssistantGeometry.restoreBounds(this);

        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                saveBounds();
            }

            @Override
            public void componentMoved(ComponentEvent e) {
                saveBounds();
            }
        });

        setLayout(new BorderLayout());

        responsePane = new JPanel(new BorderLayout());
        inputArea = new PlaceholderTextArea("");
        inputArea.setLineWrap(true);
        inputArea.setWrapStyleWord(true);

        Set<String> miniExcluded = DISALLOWED_MINI_COMMANDS.stream()
                .map(command -> command.substring(1))
                .collect(Collectors.toUnmodifiableSet());
        autocompleteManager = new AutocompleteManager(inputArea, this::sendMessage, miniExcluded);

        inputArea.addKeyListener(new KeyAdapter() {
            @Override
            public void keyReleased(KeyEvent e) {
                if (autocompleteManager != null) {
                    autocompleteManager.handleKeyReleased(e);
                }
            }
        });

        keyDispatcher = new MiniAssistantKeyDispatcher(this);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);

        attachmentManager = new AttachmentManager();
        attachmentButton = new AttachmentButton(attachmentManager, miniAttachmentBridge(), this);
        attachmentButton.setupPasteOn(inputArea);

        JScrollPane inputScrollPane = new JScrollPane(inputArea);
        inputScrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        inputScrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        inputScrollPane.setBorder(null);
        // Paperclip sits on its own slim row under the input; the input pane keeps
        // its scroll policies so the wrapper is layout-transparent.
        JPanel clipRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        clipRow.setOpaque(false);
        clipRow.add(attachmentButton.getButton());
        inputWrapper = new JPanel(new BorderLayout());
        inputWrapper.setOpaque(false);
        inputWrapper.add(inputScrollPane, BorderLayout.CENTER);
        inputWrapper.add(clipRow, BorderLayout.SOUTH);
        splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, null, inputWrapper);
        splitPane.setResizeWeight(1.0); // resize changes only the response pane; the input keeps its height
        splitPane.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> saveBounds());
        splitPane.addComponentListener(new ComponentAdapter() {
            private boolean dividerRestored = false;
            @Override
            public void componentResized(ComponentEvent e) {
                if (!dividerRestored && splitPane.getHeight() > 50) {
                    dividerRestored = true;
                    restoreDividerLocation();
                }
            }
        });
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
        PlatformBridge.prefStoreSafe().addChangeListener(scrollSpeedListener);

        progressHeader = new MiniAssistantProgressHeader(this::stopCurrentMessage);

        // Wrapper so header floats above the scroll pane
        JPanel responseWrapper = new JPanel(new BorderLayout());
        responseWrapper.setOpaque(false);
        responseWrapper.add(responseScrollPane, BorderLayout.CENTER);
        responseWrapper.add(progressHeader, BorderLayout.NORTH);

        splitPane.setTopComponent(responseWrapper);
        splitPane.setDividerSize(2);

        updateOverlayText(true);
        addWindowFocusListener(new WindowAdapter() {
            @Override
            public void windowGainedFocus(WindowEvent e) {
                updateOverlayText(true);
            }

            @Override
            public void windowLostFocus(WindowEvent e) {
                updateOverlayText(false);
            }
        });

        interactionStrip = new MiniAssistantInteractionStrip(
                () -> getContentPane().getHeight() > 0 ? getContentPane().getHeight() : getHeight(),
                () -> {
                    revalidate();
                    repaint();
                });

        add(splitPane, BorderLayout.CENTER);
        add(interactionStrip.component(), BorderLayout.SOUTH);

        applyTheme();
    }

    private void updateOverlayText(boolean isFocused) {
        boolean isMac = Utilities.isMac();
        String toggleAction = ShortcutUtils.resolveShortcut("github.anandb.netbeans.ui.ToggleAssistantAction");
        if (toggleAction == null || toggleAction.isEmpty()) toggleAction = isMac ? "Cmd+L" : "Ctrl+L";

        String miniToggleAction = ShortcutUtils.resolveShortcut("github.anandb.netbeans.ui.ToggleMiniAssistantAction");
        if (miniToggleAction == null || miniToggleAction.isEmpty()) miniToggleAction = isMac ? "Cmd+Alt+L" : "Ctrl+Alt+L";

        String scrollAction = isMac ? "Cmd+Left/Right: Prev/Next Message" : "PgUp/PgDn: Prev/Next Message";
        String copyAction = isMac ? "Cmd+C: Copy" : "Ctrl+C: Copy";

        String focusText = isFocused ? "Focus Editor" : "Focus Assistant";

        inputArea.setOverlayText("Esc: Close | " + toggleAction + ": Main Assistant Panel | " + miniToggleAction + ": " + focusText + " | "
            + scrollAction + " | " + copyAction + " | Enter: Send");
        inputArea.repaint();
    }

    public PlaceholderTextArea getInputArea() {
        return inputArea;
    }

    public void toggleVisibility() {
        if (isVisible()) {
            Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            boolean hasFocus = inputArea.isFocusOwner() || isAncestorOf(focusOwner);
            if (hasFocus) {
                Mode editorMode = WindowManager.getDefault().findMode("editor");
                if (editorMode != null && editorMode.getSelectedTopComponent() != null) {
                    editorMode.getSelectedTopComponent().requestActive();
                }
            } else {
                SwingUtilities.invokeLater(() -> {
                    toFront();
                    requestFocus();
                    inputArea.requestFocus();
                });
            }
        } else {
            updateResponsePane();
            setVisible(true);
            inputArea.requestFocusInWindow();
        }
    }

    /**
     * Attaches an external (outside-project) file as an embedded attachment.
     * The bytes are read on a background thread; on cap rejection or read
     * failure the file's path is inserted into the input instead (the old
     * send-as-path behavior) so the action never does nothing silently.
     */
    public void attachExternalFile(FileObject fo) {
        updateResponsePane();
        setVisible(true);
        File f = FileUtil.toFile(fo);
        if (f == null) {
            // Non-local file (remote or virtual FS): no bytes to embed, keep the path text.
            showWithText(fo.getPath());
            return;
        }
        final File file = f;
        CompletableFuture.runAsync(() -> {
            try {
                AttachedFile attached = AttachedFile.readEmbedded(file, AttachmentManager.maxAttachmentSize());
                SwingUtilities.invokeLater(() -> {
                    if (attachmentButton.attachFile(attached)) {
                        inputArea.requestFocusInWindow();
                    } else {
                        showWithText(file.getPath());
                    }
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> showWithText(file.getPath()));
            }
        }, ATTACH_RP);
    }

    /** Shows the dialog and pre-fills the input area. Callable from any thread
     * (used by the IDE Inspector's "Send to Assistant" action via reflection). */
    public void showWithText(String text) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showWithText(text));
            return;
        }
        updateResponsePane();
        setVisible(true);
        String current = inputArea.getText();
        inputArea.setText((current == null || current.isEmpty()) ? text : current + "\n" + text);
        inputArea.requestFocusInWindow();
    }

    void sendMessage() {
        String sessionId = PlatformBridge.sessionControl().getCurrentSessionId();
        if (sessionId == null) {
            return;
        }

        String text = inputArea.getText();
        if (text.trim().isEmpty()) return;

        // Block the send while a permission request awaits a decision: sending a new
        // message would supersede the pending request and hang the server. Keep the
        // typed text in the mini input and buzz the panel to draw attention instead.
        AssistantTopComponent pendingTc = AssistantTopComponent.findInstance();
        if (pendingTc != null && pendingTc.isPermissionPending()) {
            // Bring the (possibly missed) pending permission dialog back to the
            // front so the user can answer it, rather than only buzzing. Without
            // this the server stays blocked until an idle timeout.
            pendingTc.resurfacePendingPermission();
            return;
        }

        String trimmed = text.trim();
        int spaceIdx = trimmed.indexOf(' ');
        String firstWord = spaceIdx > 0 ? trimmed.substring(0, spaceIdx).toLowerCase() : trimmed.toLowerCase();
        if (DISALLOWED_MINI_COMMANDS.contains(firstWord)) {
            inputArea.setText("");
            return;
        }

        var pc = PlatformBridge.processControl();
        var interceptor = pc != null ? pc.getSlashCommandInterceptor() : null;
        if (interceptor != null && trimmed.startsWith("/")) {
            String cmd = spaceIdx > 0 ? trimmed.substring(0, spaceIdx) : trimmed;
            if (interceptor.getCommands().containsKey(cmd)) {
                CompletableFuture<Boolean> handled = interceptor.intercept(trimmed, Lookup.getDefault());
                // Local commands return true (consumed). Passthrough commands
                // like /compact return false — forward them to the server.
                if (handled != null && handled.isDone() && !handled.isCompletedExceptionally()
                        && Boolean.TRUE.equals(handled.join())) {
                    inputArea.setText("");
                    return;
                }
            }
        }

        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            lastSentText = text;
            inputArea.setText("");

            tc.setInputText(text);
            // Hand the mini attachments to the composer list (which the send pipeline
            // reads); files that did not fit the composer caps stay here.
            List<AttachedFile> leftover = tc.sendMessageWithAttachments(attachmentManager.getAttachments());
            attachmentManager.getAttachments().stream()
                    .filter(file -> !leftover.contains(file))
                    .forEach(attachmentManager::remove);
            attachmentButton.updateTooltip();

            showSpinner();
        }
    }

    /** Attachment outcome sink for the Mini: the button reflects state itself
     *  (badge tooltip, popup list); the Mini has no status bar, so outcome
     *  notifications are intentionally inert for now. */
    private PasteCallback miniAttachmentBridge() {
        return new PasteCallback() {
            @Override
            public boolean canAddAttachment() {
                return true; // AttachmentButton owns the cap check before notifying
            }

            @Override
            public void onAttachmentAdded(AttachedFile file) {
                progressHeader.flashStatus("STATUS_Attached", file.filename());
            }

            @Override
            public void onError(String message) {
                progressHeader.showStatus(message);
            }

            @Override
            public void onAttachmentLimitReached() {
                progressHeader.flashStatus("STATUS_MaxFiles", AttachmentManager.MAX_ATTACHMENTS);
            }

            @Override
            public void onReferenceLimitReached() {
                progressHeader.flashStatus("STATUS_MaxReferences", AttachmentManager.MAX_REFERENCES);
            }

            @Override
            public void onAttachmentTooLarge() {
                progressHeader.flashStatus("STATUS_FileTooLarge");
            }
        };
    }

    private void showSpinner() {
        isAutoTrackingLatest = true;
        currentBubbleIndex = -1;
        // A turn is starting (Enter/send here, or a message sent from the main panel): the
        // answer on screen belongs to the previous turn, so grey it out until a new one
        // arrives. It is un-greyed by displayBubble once the sidebar produces the next bubble.
        dimmedSource = displayedSource;
        responseHost.setDimmed(dimmedSource != null);
        progressHeader.startTurn(isProcessing);
    }

    /** Stops the currently processing message via ProcessControl. */
    private void stopCurrentMessage() {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            tc.stopMessage();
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

    public void onProcessingChanged(boolean processing) {
        SwingUtilities.invokeLater(() -> {
            // updateButtonState(true) fires the processing listener once per
            // streamed message; a repeated state is not a new turn. Resetting
            // the token counter and the elapsed clock here again would wipe
            // the running progress read after every chunk.
            if (processing == this.isProcessing) {
                return;
            }
            this.isProcessing = processing;
            if (processing) {
                displayedMessageId = null;
                displayedText = null;
                showSpinner();
            } else {
                progressHeader.stopTurn();
                // The turn is over: nothing supersedes the old answer any more, so un-grey it
                // (a response that did arrive has already replaced it undimmed).
                dimmedSource = null;
                responseHost.setDimmed(false);
                if (isVisible()) {
                    if (miniBubble != null && miniBubble.isStreaming()) {
                        miniBubble.finalizeStreaming(false);
                    } else {
                        syncLatestBubble();
                    }
                }
            }
        });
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


    public void onStreamUpdate(ProcessedMessage msg) {
        if (msg != null && msg.messageType() == MessageType.error_response) {
            if (lastSentText != null && !lastSentText.isBlank()) {
                final String textToRestore = lastSentText;
                lastSentText = null;
                SwingUtilities.invokeLater(() -> {
                    if (inputArea.getText().isEmpty()) {
                        inputArea.setText(textToRestore);
                    }
                });
            }
        }
        SwingUtilities.invokeLater(() -> {
            progressHeader.addToken(msg);
            if (isAutoTrackingLatest && isVisible()) {
                syncLatestBubble();
            }
        });
    }

    /** Wheel step for the response pane; kept in sync with the Chat Behavior preference. */
    private void applyScrollSpeed() {
        if (responseScrollPane != null) {
            responseScrollPane.getVerticalScrollBar()
                    .setUnitIncrement(PluginSettings.getChatScrollSpeed());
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
        if (inputArea.getSelectedText() != null) {
            inputArea.copy();
            return;
        }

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

    private void updateResponsePane() {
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

    private void restoreDividerLocation() {
        MiniAssistantGeometry.restoreDividerLocation(splitPane, inputPreferredHeight());
    }

    private int inputPreferredHeight() {
        if (inputWrapper != null) {
            return inputWrapper.getPreferredSize().height;
        }
        return inputArea != null ? inputArea.getPreferredSize().height : 0;
    }

    private void saveBounds() {
        MiniAssistantGeometry.saveBounds(this, splitPane);
    }

    @Override
    public void setVisible(boolean b) {
        if (!b && isVisible()) {
            saveBounds();
        }
        // A hidden dialog gets no pointer events, so a paused wobble would stay paused (and its
        // timers would keep ticking) until it is shown again — re-arm it on show.
        interactionStrip.stopWobble();
        super.setVisible(b);
        if (b) {
            interactionStrip.scheduleWobbleIfVisible();
            SwingUtilities.invokeLater(this::restoreDividerLocation);
        }
    }

    @Override
    public void dispose() {
        if (isVisible()) {
            saveBounds();
        }
        progressHeader.stopTimers();
        // Release the permission strip's animation timers explicitly; disposal removes the
        // component tree, but the timers hold this dialog's panel through their listeners.
        interactionStrip.stopWobble();
        if (keyDispatcher != null) {
            KeyboardFocusManager.getCurrentKeyboardFocusManager()
                    .removeKeyEventDispatcher(keyDispatcher);
            keyDispatcher = null;
        }
        PlatformBridge.prefStoreSafe().removeChangeListener(scrollSpeedListener);
        super.dispose();
        instance = null;
    }

    private void applyTheme() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        getContentPane().setBackground(theme.background());
        responsePane.setBackground(theme.background());
        if (responsePane.getParent() instanceof JViewport vp) {
            vp.setBackground(theme.background());
            vp.setOpaque(true);
            if (vp.getParent() instanceof JScrollPane sp) {
                sp.setBackground(theme.background());
                sp.setOpaque(true);
            }
        }
        if (inputArea.getParent() instanceof JViewport vp) {
            vp.setBackground(theme.background());
            vp.setOpaque(true);
            if (vp.getParent() instanceof JScrollPane sp) {
                sp.setBackground(theme.background());
                sp.setOpaque(true);
            }
        }
        inputArea.setBackground(theme.background());
        inputArea.setForeground(theme.foreground());
        inputArea.setCaretColor(theme.foreground());
        inputArea.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, theme.isDark() ? new Color(60, 60, 60) : new Color(200, 200, 200)),
                BorderFactory.createEmptyBorder(6, 6, 6, 6)
            ),
            inputArea.getBorder()
        ));

        interactionStrip.applyTheme();

        Font f = ThemeManager.getFont();
        inputArea.setFont(f);
        progressHeader.applyTheme(isProcessing);

        SwingUtilities.updateComponentTreeUI(this);
    }

    public void showPermissionRequest(
            String prompt, JsonNode options, CompletableFuture<String> responseFuture, JsonNode toolCall,
            List<FileChange> fileChanges) {
        interactionStrip.showPermissionRequest(prompt, options, responseFuture, toolCall, fileChanges);
    }

    public void hidePermissionRequest() {
        interactionStrip.hidePermissionRequest();
    }

    public void showElicitation(ElicitationRequest request,
            CompletableFuture<ElicitationOutcome> responseFuture) {
        interactionStrip.showElicitation(request, responseFuture);
    }

    public void hideElicitation() {
        interactionStrip.hideElicitation();
    }

    public void refreshPermissionDiffButton(List<FileChange> fileChanges) {
        interactionStrip.refreshPermissionDiffButton(fileChanges);
    }
}