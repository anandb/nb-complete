package github.anandb.netbeans.ui.components.miniassistant;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.prefs.PreferenceChangeListener;

import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;

import org.openide.filesystems.FileObject;
import com.fasterxml.jackson.databind.JsonNode;
import org.openide.windows.Mode;
import org.openide.windows.WindowManager;

import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.ui.components.assistant.AssistantTopComponent;
import github.anandb.netbeans.ui.components.composer.AutocompleteManager;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.platform.PlatformBridge;

public class MiniAssistantDialog extends JDialog {

    private static MiniAssistantDialog instance;

    private JSplitPane splitPane;
    private final MiniAssistantProgressHeader progressHeader;
    private final MiniAssistantResponseView responseView;
    private final MiniAssistantInputController inputController;
    private final MiniAssistantInteractionStrip interactionStrip;

    /** Applies chat scroll-speed changes to the open mini assistant without a reload. */
    private final PreferenceChangeListener scrollSpeedListener = evt -> {
        if (PreferenceKeys.CHAT_SCROLL_SPEED.equals(evt.getKey())) {
            SwingUtilities.invokeLater(this::applyScrollSpeed);
        }
    };
    private KeyEventDispatcher keyDispatcher;
    private boolean isProcessing;

    /** For {@link MiniAssistantKeyDispatcher}. */
    PlaceholderTextArea inputArea() {
        return inputController.inputArea();
    }

    /** For {@link MiniAssistantKeyDispatcher}. */
    AutocompleteManager autocompleteManager() {
        return inputController.autocompleteManager();
    }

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

        progressHeader = new MiniAssistantProgressHeader(this::stopCurrentMessage);
        inputController = new MiniAssistantInputController(this, progressHeader, this::showSpinner);
        keyDispatcher = new MiniAssistantKeyDispatcher(this);
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);

        splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, null, inputController.component());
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
        responseView = new MiniAssistantResponseView();
        PlatformBridge.prefStoreSafe().addChangeListener(scrollSpeedListener);

        // Wrapper so header floats above the scroll pane
        JPanel responseWrapper = new JPanel(new BorderLayout());
        responseWrapper.setOpaque(false);
        responseWrapper.add(responseView.component(), BorderLayout.CENTER);
        responseWrapper.add(progressHeader, BorderLayout.NORTH);

        splitPane.setTopComponent(responseWrapper);
        splitPane.setDividerSize(2);

        inputController.updateOverlayText(true);
        addWindowFocusListener(new WindowAdapter() {
            @Override
            public void windowGainedFocus(WindowEvent e) {
                inputController.updateOverlayText(true);
            }

            @Override
            public void windowLostFocus(WindowEvent e) {
                inputController.updateOverlayText(false);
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

    public PlaceholderTextArea getInputArea() {
        return inputController.inputArea();
    }

    public void toggleVisibility() {
        if (isVisible()) {
            PlaceholderTextArea input = inputController.inputArea();
            Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            boolean hasFocus = input.isFocusOwner() || isAncestorOf(focusOwner);
            if (hasFocus) {
                Mode editorMode = WindowManager.getDefault().findMode("editor");
                if (editorMode != null && editorMode.getSelectedTopComponent() != null) {
                    editorMode.getSelectedTopComponent().requestActive();
                }
            } else {
                SwingUtilities.invokeLater(() -> {
                    toFront();
                    requestFocus();
                    input.requestFocus();
                });
            }
        } else {
            responseView.updateResponsePane();
            setVisible(true);
            inputController.inputArea().requestFocusInWindow();
        }
    }

    /**
     * Attaches an external (outside-project) file as an embedded attachment.
     * The bytes are read on a background thread; on cap rejection or read
     * failure the file's path is inserted into the input instead (the old
     * send-as-path behavior) so the action never does nothing silently.
     */
    public void attachExternalFile(FileObject fo) {
        responseView.updateResponsePane();
        setVisible(true);
        inputController.attachExternalFile(fo, this::showWithText);
    }

    /** Shows the dialog and pre-fills the input area. Callable from any thread
     * (used by the IDE Inspector's "Send to Assistant" action via reflection). */
    public void showWithText(String text) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> showWithText(text));
            return;
        }
        responseView.updateResponsePane();
        setVisible(true);
        inputController.appendText(text);
    }

    void sendMessage() {
        inputController.sendMessage();
    }

    private void showSpinner() {
        responseView.beginTurn();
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
        responseView.navigateAssistantBubble(direction);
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
                responseView.resetDisplayedMessage();
                showSpinner();
            } else {
                progressHeader.stopTurn();
                responseView.finishTurn(isVisible());
            }
        });
    }

    public void onStreamUpdate(ProcessedMessage msg) {
        inputController.restoreLastSentOnError(msg);
        SwingUtilities.invokeLater(() -> {
            progressHeader.addToken(msg);
            responseView.syncLatestIfTracking(isVisible());
        });
    }

    /** Wheel step for the response pane; kept in sync with the Chat Behavior preference. */
    private void applyScrollSpeed() {
        responseView.applyScrollSpeed();
    }

    void copyContent() {
        if (inputController.copySelection()) {
            return;
        }
        responseView.copyContent();
    }

    private void restoreDividerLocation() {
        MiniAssistantGeometry.restoreDividerLocation(splitPane, inputPreferredHeight());
    }

    private int inputPreferredHeight() {
        return inputController.preferredHeight();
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
        responseView.applyTheme(theme);
        inputController.applyTheme(theme);
        interactionStrip.applyTheme();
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