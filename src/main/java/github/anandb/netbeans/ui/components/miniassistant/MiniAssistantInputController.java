package github.anandb.netbeans.ui.components.miniassistant;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;

import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.RequestProcessor;
import org.openide.util.Utilities;

import github.anandb.netbeans.model.AttachedFile;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.ShortcutUtils;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;
import github.anandb.netbeans.ui.components.composer.AttachmentButton;
import github.anandb.netbeans.ui.components.composer.AttachmentManager;
import github.anandb.netbeans.ui.components.composer.AutocompleteManager;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.components.composer.PasteCallback;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Input pane, attachments and send pipeline for the mini assistant. */
final class MiniAssistantInputController {

    /** Attachment file reads; keeps the common pool free. */
    private static final RequestProcessor ATTACH_RP = new RequestProcessor("ACP-MiniAttach", 2);
    private static final Set<String> DISALLOWED_MINI_COMMANDS = Set.of(
        "/model", "/models", "/level", "/sessions", "/agents"
    );

    private final MiniAssistantProgressHeader progressHeader;
    private final Runnable onTurnStarted;
    private final PlaceholderTextArea inputArea;
    private final AutocompleteManager autocompleteManager;
    private final AttachmentManager attachmentManager;
    private final AttachmentButton attachmentButton;
    private final JPanel inputWrapper;
    private String lastSentText;

    MiniAssistantInputController(Component parentWindow, MiniAssistantProgressHeader progressHeader,
            Runnable onTurnStarted) {
        this.progressHeader = progressHeader;
        this.onTurnStarted = onTurnStarted;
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

        attachmentManager = new AttachmentManager();
        attachmentButton = new AttachmentButton(attachmentManager, miniAttachmentBridge(), parentWindow);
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
    }

    JPanel component() {
        return inputWrapper;
    }

    PlaceholderTextArea inputArea() {
        return inputArea;
    }

    AutocompleteManager autocompleteManager() {
        return autocompleteManager;
    }

    int preferredHeight() {
        return inputWrapper != null
                ? inputWrapper.getPreferredSize().height
                : inputArea != null ? inputArea.getPreferredSize().height : 0;
    }

    void updateOverlayText(boolean isFocused) {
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

    void appendText(String text) {
        String current = inputArea.getText();
        inputArea.setText((current == null || current.isEmpty()) ? text : current + "\n" + text);
        inputArea.requestFocusInWindow();
    }

    void attachExternalFile(FileObject fo, Consumer<String> fallback) {
        File f = FileUtil.toFile(fo);
        if (f == null) {
            // Non-local file (remote or virtual FS): no bytes to embed, keep the path text.
            fallback.accept(fo.getPath());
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
                        fallback.accept(file.getPath());
                    }
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> fallback.accept(file.getPath()));
            }
        }, ATTACH_RP);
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

            onTurnStarted.run();
        }
    }

    void restoreLastSentOnError(ProcessedMessage msg) {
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
    }

    boolean copySelection() {
        if (inputArea.getSelectedText() != null) {
            inputArea.copy();
            return true;
        }
        return false;
    }

    void applyTheme(ColorTheme theme) {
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
        inputArea.setFont(ThemeManager.getFont());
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
}
