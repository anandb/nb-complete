package github.anandb.netbeans.ui.assistant;
import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.LayoutManager;
import java.awt.Rectangle;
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
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JViewport;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.apache.commons.lang3.StringUtils;
import github.anandb.netbeans.support.TurnTokenCounter;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;
import org.openide.util.Utilities;
import com.fasterxml.jackson.databind.JsonNode;
import org.openide.windows.Mode;
import org.openide.windows.WindowManager;

import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ShortcutUtils;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.support.ToolContextExtractor;
import github.anandb.netbeans.ui.chat.MessageBubble;
import github.anandb.netbeans.ui.chat.BubbleThemeApplier;
import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.ui.composer.AttachmentButton;
import github.anandb.netbeans.ui.composer.AttachmentManager;
import github.anandb.netbeans.ui.composer.AutocompleteManager;
import github.anandb.netbeans.ui.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.composer.PasteCallback;
import github.anandb.netbeans.ui.permission.ElicitationCard;
import github.anandb.netbeans.ui.permission.PermissionOption;
import github.anandb.netbeans.ui.permission.PermissionRequestPanel;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.WobblePanel;
import github.anandb.netbeans.ui.components.ButtonRowLayout;
import github.anandb.netbeans.ui.components.RoundedPanel;
import github.anandb.netbeans.ui.components.ButtonMnemonics;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.PrefStore;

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

    /** Applies chat scroll-speed changes to the open mini assistant without a reload. */
    private final PreferenceChangeListener scrollSpeedListener = evt -> {
        if (PreferenceKeys.CHAT_SCROLL_SPEED.equals(evt.getKey())) {
            SwingUtilities.invokeLater(this::applyScrollSpeed);
        }
    };
    private final JLabel tokenOverlay;
    private final JProgressBar spinnerBar;
    private Timer tokenTimer;

    /** Transient attachment feedback ("attached", "too large", "max files") shown
     *  in the token row's free center space; auto-hides after 1.5s. */
    private JLabel miniStatusLabel;
    private Timer statusResetTimer;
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

    // Permission panel components
    private final WobblePanel miniPermissionPanel;
    private final JLabel miniPermissionLabel;
    private final JTextArea miniContextLabel;
    private final JPanel miniPermissionButtons;
    private CompletableFuture<String> activePermissionFuture;
    private String miniPermissionBaseContext;
    private boolean miniPermissionParseFailed;

    /** Elicitation form fields, shown in the same strip between the prompt and the buttons. */
    private final JPanel miniElicitationBody;
    private CompletableFuture<ElicitationOutcome> activeElicitationFuture;
    private ElicitationRequest activeElicitationRequest;

    // Navigation state
    private int currentBubbleIndex = -1;
    private boolean isAutoTrackingLatest = true;
    private String lastSentText;
    private boolean isProcessing;
    private final TurnTokenCounter tokenCounter = new TurnTokenCounter();
    private int maxTokenCountThisTurn;
    private String displayedMessageId;
    private String displayedText;


    /** Hosts the bubble shown in the response pane so a sent prompt can grey the old answer. */
    private final ResponseHost responseHost = new ResponseHost();

    /** Sidebar bubble the mini view was mirroring when the user sent; it stays dimmed. */
    private MessageBubble displayedSource;
    private MessageBubble dimmedSource;

    /** Local streaming mirror of {@link #displayedSource}; null after finalization. */
    private MessageBubble miniBubble;

    // Processing status components (elapsed time + spinner + stop button)
    private final JLabel elapsedLabel;
    private final JLabel spinnerLabel;
    private final JButton stopBtn;
    private Timer elapsedTimer;
    private long processingStartTime;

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
        restoreBounds();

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
        responsePane = new ScrollablePanel(new BorderLayout());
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

        // Progress bar right at the top of the dialog
        spinnerBar = new JProgressBar();
        spinnerBar.setIndeterminate(true);
        spinnerBar.setPreferredSize(new Dimension(Integer.MAX_VALUE, 3));
        spinnerBar.setBorderPainted(false);
        spinnerBar.setVisible(false);

        // Token count overlay — permanently reserved top-right header space
        tokenOverlay = new JLabel();
        tokenOverlay.setOpaque(false);
        tokenOverlay.setFont(ThemeManager.getMonospaceFont().deriveFont(10f));
        tokenOverlay.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        tokenOverlay.setVisible(true);
        tokenOverlay.setHorizontalAlignment(SwingConstants.RIGHT);

        // Elapsed time label (e.g. "(23s)")
        elapsedLabel = new JLabel();
        elapsedLabel.setOpaque(false);
        elapsedLabel.setFont(ThemeManager.getMonospaceFont().deriveFont(10f));
        elapsedLabel.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 2));
        elapsedLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        elapsedLabel.setVisible(false);
        elapsedLabel.setHorizontalAlignment(SwingConstants.RIGHT);

        // Spinner icon label
        spinnerLabel = new JLabel();
        spinnerLabel.setOpaque(false);
        spinnerLabel.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        spinnerLabel.setVisible(false);

        // Stop button
        stopBtn = new JButton();
        stopBtn.setOpaque(false);
        stopBtn.setBorderPainted(false);
        stopBtn.setContentAreaFilled(false);
        stopBtn.setFocusPainted(false);
        stopBtn.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 4));
        stopBtn.setCursor(new Cursor(Cursor.HAND_CURSOR));
        stopBtn.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_Stop"));
        stopBtn.setIcon(ThemeManager.getIcon("stop.svg", 16));
        stopBtn.setVisible(false);
        stopBtn.addActionListener(e -> stopCurrentMessage());

        // Status panel: spinner + elapsed + stop (right-aligned, next to tokens)
        JPanel statusPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        statusPanel.setOpaque(false);
        statusPanel.add(spinnerLabel);
        statusPanel.add(elapsedLabel);
        statusPanel.add(stopBtn);

        // Attachment status label lives in the token row's free center space.
        miniStatusLabel = new JLabel();
        miniStatusLabel.setOpaque(false);
        miniStatusLabel.setFont(ThemeManager.getMonospaceFont().deriveFont(10f));
        miniStatusLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 2));
        miniStatusLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        miniStatusLabel.setHorizontalAlignment(SwingConstants.LEFT);
        miniStatusLabel.setVisible(false);
        statusResetTimer = new Timer(1500, e -> miniStatusLabel.setVisible(false));
        statusResetTimer.setRepeats(false);

        JPanel tokenRow = new JPanel(new BorderLayout());
        tokenRow.setOpaque(false);
        tokenRow.add(tokenOverlay, BorderLayout.WEST);
        tokenRow.add(miniStatusLabel, BorderLayout.CENTER);
        tokenRow.add(statusPanel, BorderLayout.EAST);

        JPanel topHeader = new JPanel(new BorderLayout());
        topHeader.setOpaque(false);
        topHeader.add(spinnerBar, BorderLayout.NORTH);
        topHeader.add(tokenRow, BorderLayout.SOUTH);

        // Wrapper so header floats above the scroll pane
        JPanel responseWrapper = new JPanel(new BorderLayout());
        responseWrapper.setOpaque(false);
        responseWrapper.add(responseScrollPane, BorderLayout.CENTER);
        responseWrapper.add(topHeader, BorderLayout.NORTH);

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

        miniPermissionPanel = new WobblePanel();
        miniPermissionPanel.setLayout(new BoxLayout(miniPermissionPanel, BoxLayout.Y_AXIS));
        miniPermissionPanel.setVisible(false);
        miniPermissionPanel.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(0, 0, 0, 0))); // updated in theme

        JPanel labelRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        labelRow.setOpaque(false);
        labelRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        miniPermissionLabel = new JLabel();
        labelRow.add(miniPermissionLabel);

        // Two-line-capped context/filename display: word-wraps and truncates
        // (clips) anything beyond two lines instead of growing the panel.
        miniContextLabel = new JTextArea() {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                int maxHeight = getFontMetrics(getFont()).getHeight() * 2;
                if (size.height > maxHeight) {
                    size.height = maxHeight;
                }
                return size;
            }
        };
        miniContextLabel.setEditable(false);
        miniContextLabel.setFocusable(false);
        miniContextLabel.setOpaque(false);
        miniContextLabel.setLineWrap(true);
        miniContextLabel.setWrapStyleWord(true);
        miniContextLabel.setRows(2);
        miniContextLabel.setBorder(BorderFactory.createEmptyBorder());
        miniContextLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        miniContextLabel.setFont(ThemeManager.getPermissionMonospaceFont());
        miniContextLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        FontMetrics fm = miniContextLabel.getFontMetrics(miniContextLabel.getFont());
        miniContextLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, fm.getHeight() * 2));

        miniPermissionButtons = new JPanel(new ButtonRowLayout(8, 4));
        miniPermissionButtons.setOpaque(false);
        miniPermissionButtons.setAlignmentX(Component.LEFT_ALIGNMENT);

        miniElicitationBody = new JPanel();
        miniElicitationBody.setLayout(new BoxLayout(miniElicitationBody, BoxLayout.Y_AXIS));
        miniElicitationBody.setOpaque(false);
        miniElicitationBody.setVisible(false);

        miniPermissionPanel.add(labelRow);
        miniPermissionPanel.add(miniContextLabel);
        miniPermissionPanel.add(miniElicitationBody);
        miniPermissionPanel.add(miniPermissionButtons);

        add(splitPane, BorderLayout.CENTER);
        add(miniPermissionPanel, BorderLayout.SOUTH);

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
                flashMiniStatus("STATUS_Attached", file.filename());
            }

            @Override
            public void onError(String message) {
                miniStatusLabel.setText(message);
                miniStatusLabel.setVisible(true);
                statusResetTimer.restart();
            }

            @Override
            public void onAttachmentLimitReached() {
                flashMiniStatus("STATUS_MaxFiles", AttachmentManager.MAX_ATTACHMENTS);
            }

            @Override
            public void onReferenceLimitReached() {
                flashMiniStatus("STATUS_MaxReferences", AttachmentManager.MAX_REFERENCES);
            }

            @Override
            public void onAttachmentTooLarge() {
                flashMiniStatus("STATUS_FileTooLarge");
            }
        };
    }

    /** Shows a transient attachment message in the token row; auto-hides. */
    private void flashMiniStatus(String key, Object... args) {
        miniStatusLabel.setText(NbBundle.getMessage(UIBundle.class, key, args));
        miniStatusLabel.setVisible(true);
        statusResetTimer.restart();
    }

    private void showSpinner() {
        isAutoTrackingLatest = true;
        currentBubbleIndex = -1;
        tokenCounter.reset();
        maxTokenCountThisTurn = 0;
        // A turn is starting (Enter/send here, or a message sent from the main panel): the
        // answer on screen belongs to the previous turn, so grey it out until a new one
        // arrives. It is un-greyed by displayBubble once the sidebar produces the next bubble.
        dimmedSource = displayedSource;
        responseHost.setDimmed(dimmedSource != null);
        if (spinnerBar != null) {
            spinnerBar.setVisible(true);
        }
        updateTokenOverlay();
        startTokenPolling();
        startElapsedTimer();
    }

    /** Stops the currently processing message via ProcessControl. */
    private void stopCurrentMessage() {
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc != null) {
            tc.stopMessage();
        }
    }

    /** Starts the elapsed-time timer and shows spinner + stop button. */
    private void startElapsedTimer() {
        processingStartTime = System.currentTimeMillis();
        spinnerLabel.setIcon(ThemeManager.getIcon("spinner.svg", 16));
        spinnerLabel.setVisible(true);
        elapsedLabel.setText("(0s)");
        elapsedLabel.setVisible(true);
        stopBtn.setVisible(true);
        if (elapsedTimer != null) {
            elapsedTimer.stop();
        }
        elapsedTimer = new Timer(1000, e -> {
            long elapsed = System.currentTimeMillis() - processingStartTime;
            elapsedLabel.setText("(" + BubbleThemeApplier.formatElapsed(elapsed) + ")");
        });
        elapsedTimer.start();
    }

    /** Stops the elapsed-time timer and hides spinner + stop button. */
    private void stopElapsedTimer() {
        if (elapsedTimer != null) {
            elapsedTimer.stop();
            elapsedTimer = null;
        }
        spinnerLabel.setVisible(false);
        spinnerLabel.setIcon(null);
        elapsedLabel.setVisible(false);
        stopBtn.setVisible(false);
    }

    private void setTokenOverlayVisible(boolean active, String text) {
        if (active && text != null && !text.isEmpty()) {
            if (!text.equals(tokenOverlay.getText())) {
                tokenOverlay.setText(text);
            }
            applyTokenOverlayColors(true);
        } else {
            tokenOverlay.setText("");
            applyTokenOverlayColors(false);
        }
    }

    private void applyTokenOverlayColors(boolean active) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        if (!active) {
            tokenOverlay.setOpaque(false);
            tokenOverlay.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            return;
        }
        tokenOverlay.setOpaque(true);
        tokenOverlay.setBackground(theme.sunkenBackground());
        tokenOverlay.setForeground(theme.foreground());
        tokenOverlay.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(theme.bubbleBorder()),
            BorderFactory.createEmptyBorder(2, 6, 2, 6)
        ));
    }

    private void updateTokenOverlay() {
        int count = tokenCounter.count();
        if (count > maxTokenCountThisTurn) {
            maxTokenCountThisTurn = count;
        }
        int displayCount = Math.max(count, maxTokenCountThisTurn);
        if (displayCount > 0) {
            setTokenOverlayVisible(true, displayCount + " tokens received");
        } else if (!isProcessing) {
            setTokenOverlayVisible(false, null);
        }
    }

    private void startTokenPolling() {
        stopTokenPolling();
        tokenTimer = new Timer(500, e -> updateTokenOverlay());
        tokenTimer.start();
    }

    private void stopTokenPolling() {
        if (tokenTimer != null) {
            tokenTimer.stop();
            tokenTimer = null;
        }
        maxTokenCountThisTurn = 0;
        setTokenOverlayVisible(false, null);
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
                tokenCounter.reset();
                maxTokenCountThisTurn = 0;
                displayedMessageId = null;
                displayedText = null;
                showSpinner();
            } else {
                stopTokenPolling();
                stopElapsedTimer();
                if (spinnerBar != null) {
                    spinnerBar.setVisible(false);
                }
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
            tokenCounter.add(msg);
            updateTokenOverlay();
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

    private void restoreBounds() {
        PrefStore prefs = PlatformBridge.prefStoreSafe();
        int w = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_WIDTH, 500);
        int h = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_HEIGHT, 300);
        int x = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_X, Integer.MIN_VALUE);
        int y = prefs.getInt(PreferenceKeys.MINI_ASSISTANT_Y, Integer.MIN_VALUE);

        w = Math.max(250, w);
        h = Math.max(150, h);
        setSize(w, h);

        if (x != Integer.MIN_VALUE && y != Integer.MIN_VALUE && isPositionOnScreen(x, y, w, h)) {
            setLocation(x, y);
        } else {
            setLocationRelativeTo(getParent());
        }
    }

    private boolean isPositionOnScreen(int x, int y, int w, int h) {
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        GraphicsDevice[] screens = ge.getScreenDevices();
        Rectangle dialogRect = new Rectangle(x, y, w, h);
        for (GraphicsDevice screen : screens) {
            Rectangle screenBounds = screen.getDefaultConfiguration().getBounds();
            if (screenBounds.intersects(dialogRect)) {
                return true;
            }
        }
        return false;
    }

    private void restoreDividerLocation() {
        if (splitPane == null || splitPane.getHeight() <= 50) {
            return;
        }
        int savedInputHeight = PlatformBridge.prefStoreSafe()
                .getInt(PreferenceKeys.MINI_ASSISTANT_INPUT_HEIGHT, -1);
        int inputHeight = inputHeightFor(savedInputHeight, inputPreferredHeight());
        int targetDiv = splitPane.getHeight() - inputHeight - splitPane.getDividerSize();
        splitPane.setDividerLocation(Math.max(30, targetDiv));
    }

    /**
     * The input keeps at least the height that shows its overlay hint. Without the floor a
     * tiny persisted value (saved while the dialog was laid out small) reopened the dialog
     * with an input strip a few pixels tall, and a missing value left the divider wherever
     * the first layout put it.
     */
    static int inputHeightFor(int savedInputHeight, int preferredInputHeight) {
        int minimum = Math.max(30, preferredInputHeight);
        return savedInputHeight > 0 ? Math.max(savedInputHeight, minimum) : minimum;
    }

    private int inputPreferredHeight() {
        if (inputWrapper != null) {
            return inputWrapper.getPreferredSize().height;
        }
        return inputArea != null ? inputArea.getPreferredSize().height : 0;
    }

    private void saveBounds() {
        if (!isVisible()) return;
        Rectangle bounds = getBounds();
        if (bounds.width > 0 && bounds.height > 0) {
            PrefStore prefs = PlatformBridge.prefStoreSafe();
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_X, bounds.x);
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_Y, bounds.y);
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_WIDTH, bounds.width);
            prefs.putInt(PreferenceKeys.MINI_ASSISTANT_HEIGHT, bounds.height);
            if (splitPane != null && splitPane.getHeight() > 50 && splitPane.getDividerLocation() > 0) {
                int inputHeight = splitPane.getHeight() - splitPane.getDividerLocation() - splitPane.getDividerSize();
                if (inputHeight > 20) {
                    prefs.putInt(PreferenceKeys.MINI_ASSISTANT_INPUT_HEIGHT, inputHeight);
                }
            }
        }
    }

    @Override
    public void setVisible(boolean b) {
        if (!b && isVisible()) {
            saveBounds();
        }
        // A hidden dialog gets no pointer events, so a paused wobble would stay paused (and its
        // timers would keep ticking) until it is shown again — re-arm it on show.
        miniPermissionPanel.stopWobble();
        super.setVisible(b);
        if (b) {
            if (miniPermissionPanel.isVisible()) {
                miniPermissionPanel.scheduleWobble();
            }
            SwingUtilities.invokeLater(this::restoreDividerLocation);
        }
    }

    @Override
    public void dispose() {
        if (isVisible()) {
            saveBounds();
        }
        stopElapsedTimer();
        stopTokenPolling();
        if (statusResetTimer != null) {
            statusResetTimer.stop();
        }
        // Release the permission strip's animation timers explicitly; disposal removes the
        // component tree, but the timers hold this dialog's panel through their listeners.
        miniPermissionPanel.stopWobble();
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

        if (miniPermissionPanel != null) {
            miniPermissionPanel.setBackground(theme.permissionBg());
            miniPermissionPanel.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, theme.permissionAccent()));
            miniPermissionLabel.setForeground(theme.permissionTitle());
            miniPermissionLabel.setFont(ThemeManager.getFont().deriveFont(Font.BOLD));
        }

        Font f = ThemeManager.getFont();
        inputArea.setFont(f);

        applyTokenOverlayColors(isProcessing && maxTokenCountThisTurn > 0);

        // Update elapsed label color for current theme
        if (elapsedLabel != null) {
            elapsedLabel.setForeground(theme.mutedForeground());
        }
        if (miniStatusLabel != null) {
            miniStatusLabel.setForeground(theme.mutedForeground());
        }
        // Update stop button icon for dark/light theme
        if (stopBtn != null && stopBtn.isVisible()) {
            stopBtn.setIcon(ThemeManager.getIcon("stop.svg", 16));
        }
        // Update spinner icon for dark/light theme
        if (spinnerLabel != null && spinnerLabel.isVisible()) {
            spinnerLabel.setIcon(ThemeManager.getIcon("spinner.svg", 16));
        }

        SwingUtilities.updateComponentTreeUI(this);
    }

    public void showPermissionRequest(
            String prompt, JsonNode options, CompletableFuture<String> responseFuture, JsonNode toolCall,
            List<FileChange> fileChanges) {
        SwingUtilities.invokeLater(() -> {
            this.activePermissionFuture = responseFuture;

            String toolName = "tool";
            if (toolCall != null) {
                if (toolCall.has("kind") && !toolCall.get("kind").asText().isEmpty()) {
                    toolName = toolCall.get("kind").asText();
                } else if (toolCall.has("title")) {
                    toolName = toolCall.get("title").asText();
                } else if (toolCall.has("name")) {
                    toolName = toolCall.get("name").asText();
                }
            }

            miniPermissionLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_PermissionRequired")
                    + ": " + toolName);
            miniPermissionLabel.setIcon(ThemeManager.getIcon("shield.svg", 16));

            String contextStr = toolCall != null ? ToolContextExtractor.extractToolContext(toolCall, 64) : null;
            if (contextStr == null) contextStr = "";
            miniPermissionBaseContext = contextStr;
            miniPermissionParseFailed = false;

            boolean requiresDiff = "edit".equals(toolName)
                    || "replace_file_content".equals(toolName)
                    || "multi_replace_file_content".equals(toolName);
            if (requiresDiff && (fileChanges == null || fileChanges.isEmpty())) {
                miniPermissionParseFailed = true;
                if (!contextStr.isEmpty()) contextStr += " - ";
                contextStr += NbBundle.getMessage(UIBundle.class, "MSG_UnparseableDiffPreview");
            }

            if (!contextStr.isEmpty()) {
                // Keep the leading/trailing parts (e.g. filename) and abbreviate the
                // middle so it stays within the two-line cap.
                miniContextLabel.setText(StringUtils.abbreviateMiddle(contextStr, "...", 130));
                miniContextLabel.setVisible(true);
            } else {
                miniContextLabel.setVisible(false);
            }

            miniPermissionButtons.removeAll();
            ColorTheme theme = ThemeManager.getCurrentTheme();

            if (fileChanges != null && !fileChanges.isEmpty()) {
                JButton showDiffBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff"));
                showDiffBtn.setFocusPainted(false);
                showDiffBtn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.bubbleBorder(), 1),
                        BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                ButtonMnemonics.apply(showDiffBtn, 'D');
                showDiffBtn.addActionListener(e -> {
                    PermissionRequestPanel.openDiffView(fileChanges);
                });
                miniPermissionButtons.add(showDiffBtn);
            }

            if (options != null && options.isArray() && !options.isEmpty()) {
                for (PermissionOption.Choice choice : PermissionOption.choices(options)) {
                    PermissionOption po = choice.option();
                    char mnemonic = choice.mnemonic();

                    JButton btn = new JButton(po.name());
                    btn.setFocusPainted(false);
                    ButtonMnemonics.apply(btn, mnemonic);
                    if (po.kind().contains("allow")) {
                        btn.setForeground(theme.permissionGrantFg());
                        btn.setBackground(theme.permissionGrantBg());
                        btn.setBorder(BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(theme.permissionGrantBorder(), 1),
                                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                    } else if (po.kind().contains("reject") || po.kind().contains("deny")) {
                        btn.setForeground(theme.permissionDenyFg());
                        btn.setBackground(theme.permissionDenyBg());
                        btn.setBorder(BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(theme.permissionDenyBorder(), 1),
                                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                    } else {
                        btn.setBorder(BorderFactory.createCompoundBorder(
                                BorderFactory.createLineBorder(theme.bubbleBorder(), 1),
                                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                    }

                    btn.addActionListener(e -> {
                        if (activePermissionFuture != null) {
                            activePermissionFuture.complete(po.id());
                            AssistantTopComponent tc = AssistantTopComponent.findInstance();
                            if (tc != null) {
                                tc.getChatThreadPanel().addPermissionResult(
                                        po.name(), po.kind().contains("allow"), po.id());
                            }
                        }
                    });
                    miniPermissionButtons.add(btn);
                }
            } else {
                JButton denyBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Deny"));
                denyBtn.setFocusPainted(false);
                ButtonMnemonics.apply(denyBtn, 'R');
                denyBtn.setForeground(theme.permissionDenyFg());
                denyBtn.setBackground(theme.permissionDenyBg());
                denyBtn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.permissionDenyBorder(), 1),
                        BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                denyBtn.addActionListener(e -> {
                    if (activePermissionFuture != null) {
                        activePermissionFuture.complete("reject");
                        AssistantTopComponent tc = AssistantTopComponent.findInstance();
                        if (tc != null) {
                            tc.getChatThreadPanel().addPermissionResult(
                                    NbBundle.getMessage(UIBundle.class, "MSG_PermissionDenied"),
                                    false, "reject");
                        }
                    }
                });

                JButton allowBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Allow"));
                allowBtn.setFocusPainted(false);
                ButtonMnemonics.apply(allowBtn, 'A');
                allowBtn.setForeground(theme.permissionGrantFg());
                allowBtn.setBackground(theme.permissionGrantBg());
                allowBtn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.permissionGrantBorder(), 1),
                        BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                allowBtn.addActionListener(e -> {
                    if (activePermissionFuture != null) {
                        activePermissionFuture.complete("allow");
                        AssistantTopComponent tc = AssistantTopComponent.findInstance();
                        if (tc != null) {
                            tc.getChatThreadPanel().addPermissionResult(
                                    NbBundle.getMessage(UIBundle.class, "MSG_PermissionGranted"),
                                    true, "allow");
                        }
                    }
                });

                miniPermissionButtons.add(denyBtn);
                miniPermissionButtons.add(allowBtn);
            }

            miniPermissionPanel.setVisible(true);
            miniPermissionPanel.scheduleWobble();
            revalidate();
            repaint();
        });
    }

    public void hidePermissionRequest() {
        SwingUtilities.invokeLater(() -> {
            activePermissionFuture = null;
            miniPermissionPanel.stopWobble();
            miniPermissionPanel.setVisible(false);
            revalidate();
            repaint();
        });
    }

    /**
     * Shows an {@code elicitation/create} form in the strip that permissions use: the same
     * {@link ElicitationCard} the sidebar renders, so both surfaces ask and validate
     * identically. The fields scroll inside a height cap; the dialog itself does not grow.
     */
    public void showElicitation(ElicitationRequest request,
            CompletableFuture<ElicitationOutcome> responseFuture) {
        SwingUtilities.invokeLater(() -> {
            if (request == null || responseFuture == null) {
                return;
            }
            activeElicitationRequest = request;
            activeElicitationFuture = responseFuture;

            ElicitationCard card = new ElicitationCard(request);
            card.setOutcomeHandler(this::settleElicitation);

            miniPermissionLabel.setText(
                    NbBundle.getMessage(UIBundle.class, "MSG_ElicitationRequested"));
            miniPermissionLabel.setIcon(ThemeManager.getIcon("help.svg", 16));

            String prompt = request.message();
            if (prompt == null || prompt.isBlank()) {
                prompt = request.schema() != null && request.schema().title() != null
                        ? request.schema().title() : "";
            }
            if (prompt.isBlank()) {
                miniContextLabel.setVisible(false);
            } else {
                miniContextLabel.setText(prompt);
                miniContextLabel.setVisible(true);
            }

            miniPermissionButtons.removeAll();
            for (JButton button : card.buttons()) {
                miniPermissionButtons.add(button);
            }

            miniElicitationBody.removeAll();
            JComponent form = card.form();
            if (form != null) {
                JScrollPane formScroll = new JScrollPane(form);
                formScroll.setBorder(null);
                formScroll.setOpaque(false);
                formScroll.getViewport().setOpaque(false);
                formScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
                int hostHeight = getContentPane().getHeight() > 0
                        ? getContentPane().getHeight() : getHeight();
                int chrome = miniPermissionLabel.getParent().getPreferredSize().height
                        + (miniContextLabel.isVisible()
                                ? miniContextLabel.getPreferredSize().height : 0)
                        + miniPermissionButtons.getPreferredSize().height
                        + miniPermissionPanel.getInsets().top
                        + miniPermissionPanel.getInsets().bottom;
                int stripCap = Math.max(120, hostHeight / 2);
                int formCap = Math.max(48, stripCap - chrome);
                int height = Math.min(form.getPreferredSize().height + 8, formCap);
                formScroll.setPreferredSize(new Dimension(0, height));
                formScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
                formScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
                miniElicitationBody.setAlignmentX(Component.LEFT_ALIGNMENT);
                miniElicitationBody.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
                miniElicitationBody.add(formScroll);
            }
            miniElicitationBody.setVisible(form != null);

            miniPermissionPanel.setVisible(true);
            miniPermissionPanel.scheduleWobble();
            revalidate();
            repaint();

            responseFuture.whenComplete(
                    (outcome, error) -> SwingUtilities.invokeLater(this::hideElicitation));
        });
    }

    /** Hides the elicitation parts; the strip itself is shared with permission requests. */
    public void hideElicitation() {
        SwingUtilities.invokeLater(() -> {
            activeElicitationFuture = null;
            activeElicitationRequest = null;
            miniElicitationBody.removeAll();
            miniElicitationBody.setVisible(false);
            miniPermissionButtons.removeAll();
            miniPermissionPanel.stopWobble();
            miniPermissionPanel.setVisible(false);
            revalidate();
            repaint();
        });
    }

    /**
     * Completes the open elicitation and records the same result line the sidebar posts, so
     * answering in either surface leaves one identical trace in the thread.
     */
    private void settleElicitation(ElicitationOutcome outcome) {
        CompletableFuture<ElicitationOutcome> future = activeElicitationFuture;
        if (future == null || future.isDone()) {
            return;
        }
        ElicitationRequest request = activeElicitationRequest;
        future.complete(outcome);
        AssistantTopComponent tc = AssistantTopComponent.findInstance();
        if (tc == null) {
            return;
        }
        if (outcome.action() == Action.ACCEPT) {
            tc.getChatThreadPanel().addPermissionResult(
                    NbBundle.getMessage(UIBundle.class, "MSG_ElicitationAnswered",
                            ElicitationCard.summaryOf(request, outcome)),
                    true, null);
        } else if (outcome.action() == Action.DECLINE) {
            tc.getChatThreadPanel().addPermissionResult(
                    NbBundle.getMessage(UIBundle.class, "MSG_ElicitationDeclined"), false, null);
        }
    }

    /**
     * Adds the Show Diff button once file changes become available. File changes
     * are computed asynchronously, so the permission panel is shown first without
     * the button and this method is called when they are ready.
     */
    public void refreshPermissionDiffButton(List<FileChange> fileChanges) {
        SwingUtilities.invokeLater(() -> {
            if (!miniPermissionPanel.isVisible() || activePermissionFuture == null) {
                return;
            }
            // Drop any existing Show Diff button (e.g. a stale one from a prior request).
            for (Component c : miniPermissionButtons.getComponents()) {
                if (c instanceof JButton b && NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff").equals(b.getText())) {
                    miniPermissionButtons.remove(b);
                }
            }
            if (fileChanges != null && !fileChanges.isEmpty()) {
                // The diff parsed successfully after an async load; drop the
                // stale "Unable to parse diff preview." fallback message.
                if (miniPermissionParseFailed) {
                    miniPermissionParseFailed = false;
                    if (miniPermissionBaseContext != null && !miniPermissionBaseContext.isEmpty()) {
                        miniContextLabel.setText(StringUtils.abbreviateMiddle(miniPermissionBaseContext, "...", 130));
                        miniContextLabel.setVisible(true);
                    } else {
                        miniContextLabel.setVisible(false);
                    }
                }
                ColorTheme theme = ThemeManager.getCurrentTheme();
                JButton showDiffBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff"));
                showDiffBtn.setFocusPainted(false);
                ButtonMnemonics.apply(showDiffBtn, 'D');
                showDiffBtn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(theme.bubbleBorder(), 1),
                        BorderFactory.createEmptyBorder(4, 12, 4, 12)));
                showDiffBtn.addActionListener(e -> PermissionRequestPanel.openDiffView(fileChanges));
                miniPermissionButtons.add(showDiffBtn, 0);
            }
            miniPermissionButtons.revalidate();
            miniPermissionButtons.repaint();
        });
    }

    /**
     * Single-child host for the displayed bubble. Painting the children through a translucent
     * composite greys the previous answer out while the turn that superseded it is running,
     * without touching the bubble's own text or its copy behaviour.
     */
    private static final class ResponseHost extends JPanel {
        /** Clearly inactive, still readable. */
        private static final float DIMMED_ALPHA = 0.4f;
        private boolean dimmed;

        ResponseHost() {
            super(new BorderLayout());
            setOpaque(false);
        }

        void setDimmed(boolean dimmed) {
            if (this.dimmed != dimmed) {
                this.dimmed = dimmed;
                repaint();
            }
        }

        @Override
        protected void paintChildren(Graphics g) {
            if (!dimmed) {
                super.paintChildren(g);
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, DIMMED_ALPHA));
            super.paintChildren(g2);
            g2.dispose();
        }
    }

    private static class ScrollablePanel extends JPanel implements Scrollable {
        ScrollablePanel(LayoutManager layout) { super(layout); }
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }

        @Override public int getScrollableUnitIncrement(Rectangle r, int o, int d) {
            return PluginSettings.getChatScrollSpeed();
        }

        @Override public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return 16; }

        @Override public boolean getScrollableTracksViewportWidth() { return true; }

        @Override public boolean getScrollableTracksViewportHeight() {
            if (getParent() instanceof JViewport vp) {
                return getPreferredSize().height < vp.getHeight();
            }
            return false;
        }
    }
}