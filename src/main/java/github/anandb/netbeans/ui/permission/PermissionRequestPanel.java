package github.anandb.netbeans.ui.permission;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Taskbar;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.Rectangle;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import com.fasterxml.jackson.databind.JsonNode;

import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.ToolCallDiffParser;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.support.ToolContextExtractor;
import github.anandb.netbeans.support.WobbleAnimator;
import github.anandb.netbeans.support.XmlUtils;
import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;
import org.openide.windows.WindowManager;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.FitEditorPane;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.assistant.AssistantTopComponent;
import github.anandb.netbeans.ui.components.ButtonRowLayout;
import github.anandb.netbeans.ui.components.StartTruncatingLabel;
import github.anandb.netbeans.ui.components.ButtonMnemonics;
import github.anandb.netbeans.ui.editor.StashDiffAction;
import github.anandb.netbeans.ui.platform.PlatformBridge;

// DSL-LEAF: fixed permission request panel below session dropdown, slides open/closed.
public final class PermissionRequestPanel extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = Logger.from(PermissionRequestPanel.class);

    /** File-change preparation (reads every changed file); keeps the common pool free. */
    private static final RequestProcessor DIFF_RP = new RequestProcessor("ACP-PermissionDiff", 2);

    private static final int SLIDE_STEPS = 8;
    private static final int SLIDE_INTERVAL_MS = 20;

    /** Max prompt lines shown before truncating with a "Show more" toggle. */
    private static final int MAX_PROMPT_LINES = 5;

    private final FitEditorPane promptLabel;
    private final JPanel buttonPanel;
    private final JPanel contentBlocks;
    private final JScrollPane contentScroll;
    private final JPanel content;
    private CompletableFuture<String> pendingResponse;
    private CompletableFuture<ElicitationOutcome> pendingElicitation;
    private ElicitationRequest elicitationRequest;
    private List<FileChange> currentFileChanges;
    private CompletableFuture<List<FileChange>> fileChangesFuture;
    private Runnable allowAction;
    private boolean requestActive = false;

    /** Full, untruncated prompt text for the active request. */
    private String promptFullText = "";
    /** True when the truncated prompt has been expanded via the toggle. */
    private boolean promptExpanded;
    /** "Show more"/"Show less" toggle, present only when the prompt was clamped. */
    private JButton promptToggle;

    /** Active slide animation timer. Stored so {@link #slideOpen()} and
     *  {@link #slideClose()} can stop any running animation before starting a
     *  new one, preventing two timers from fighting over the panel height.
     *  EDT-only: every mutation must happen on the Event Dispatch Thread. */
    private Timer slideTimer;

    /** True while {@link #slideClose()} animation is running. Guards against
     *  the redundant second close call (button handler + response.whenComplete)
     *  restarting the close animation from a partially-collapsed height. */
    private boolean slideClosing;

    // Wobble animation state
    private final WobbleAnimator wobbleAnimator = new WobbleAnimator(this);

    /** Receives a finished permission decision: the text to show, the allow flag, and the
     *  machine-readable option id (null for a legacy request with no options). The id is what
     *  display decisions must use: option names are prose the harness chooses per language. */
    @FunctionalInterface
    public interface ResultListener {
        void onResult(String statusText, boolean allowed, String optionId);
    }

    /** Called when a permission result is ready. */
    private ResultListener onResult;

    public PermissionRequestPanel() {
        setLayout(new BorderLayout());
        setVisible(false);

        ColorTheme theme = ThemeManager.getCurrentTheme();
        content = new JPanel(new BorderLayout(0, 6));
        content.setOpaque(true);
        content.setBackground(theme.permissionBg());
        content.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 3, 0, 0, theme.permissionAccent()),
            BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.isDark()
                        ? new Color(0x2E3646) : new Color(0xE2E8F0), 1),
                BorderFactory.createEmptyBorder(8, 12, 8, 12)
            )
        ));

        // Row 1: icon + prompt message (full width, no truncation)
        JPanel messageRow = new JPanel(new BorderLayout(8, 0)) {
            @Override
            public Dimension getMinimumSize() {
                return getPreferredSize();
            }
        };
        messageRow.setOpaque(false);
        JLabel iconLabel = new JLabel(ThemeManager.getIcon("shield.svg", 18));
        iconLabel.setAlignmentY(TOP_ALIGNMENT);
        messageRow.add(iconLabel, BorderLayout.WEST);

        promptLabel = FitEditorPane.createHtmlPane(" ", null, "system", false);
        promptLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        promptLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
        promptLabel.setForeground(theme.permissionTitle());
        promptLabel.setAlignmentY(TOP_ALIGNMENT);

        JPanel promptWrapper = new JPanel();
        promptWrapper.setLayout(new BoxLayout(promptWrapper, BoxLayout.Y_AXIS));
        promptWrapper.setOpaque(false);
        promptWrapper.add(promptLabel);
        messageRow.add(promptWrapper, BorderLayout.CENTER);
        content.add(messageRow, BorderLayout.NORTH);

        // Row 1b: code/diff content blocks (shown when toolCall has diff data)
        contentBlocks = new ScrollableBlocksPanel();
        contentBlocks.setLayout(new BoxLayout(contentBlocks, BoxLayout.Y_AXIS));
        contentBlocks.setOpaque(false);
        contentScroll = new JScrollPane(contentBlocks);
        contentScroll.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        contentScroll.setOpaque(false);
        contentScroll.getViewport().setOpaque(false);
        contentScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        contentScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        content.add(contentScroll, BorderLayout.CENTER);

        // Row 2: buttons right-aligned, pinned to the bottom so they never scroll away.
        // A harness can send six options (Devin); ButtonRowLayout wraps them onto as
        // many rows as the width needs and reports that height, so none is clipped.
        buttonPanel = new JPanel(new ButtonRowLayout(8, 4));
        buttonPanel.setOpaque(false);
        content.add(buttonPanel, BorderLayout.SOUTH);

        add(content, BorderLayout.CENTER);

        // NOTE: No Escape-to-reject key binding here. A WHEN_IN_FOCUSED_WINDOW
        // Escape binding fires for ANY Escape press anywhere in the window
        // (input box, editor tab, diff view — same top-level window), silently
        // rejecting a pending tool permission the user never intended to deny.
        // triggerReject() is kept for programmatic use only.
    }

    /**
     * Caps the panel at half the sidebar height. The prompt stays at the top and
     * the Allow/Deny buttons stay pinned at the bottom (BorderLayout NORTH/SOUTH);
     * only the content body in the center scrolls, so the decision controls are
     * always visible even for very large diffs.
     */
    @Override
    public Dimension getPreferredSize() {
        Dimension d = super.getPreferredSize();
        int cap = maxPermissionHeight();
        if (cap > 0 && d.height > cap) {
            d.height = cap;
        }
        return d;
    }

    /** Half the height of the enclosing sidebar, or 0 when it is not yet laid out. */
    private int maxPermissionHeight() {
        for (Container c = getParent(); c != null; c = c.getParent()) {
            if (c instanceof AssistantTopComponent && c.getHeight() > 0) {
                return c.getHeight() / 2;
            }
        }
        Container parent = getParent();
        return parent != null && parent.getHeight() > 0 ? parent.getHeight() / 2 : 0;
    }

    public void setOnResult(ResultListener onResult) {
        this.onResult = onResult;
    }

    /**
     * Sets the prompt text, truncating it to {@link #MAX_PROMPT_LINES} lines with a
     * "Show more" toggle when the message is longer. Keeps a verbose agent prompt
     * from crowding out the body and the decision buttons.
     */
    private void setPrompt(String text) {
        promptFullText = text == null ? "" : text;
        promptExpanded = false;
        removePromptToggle();
        if (countPromptLines(promptFullText) > MAX_PROMPT_LINES) {
            setPromptHtml(clampedPromptText());
            addPromptToggle();
        } else {
            setPromptHtml(promptFullText);
        }
    }

    private static int countPromptLines(String text) {
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    /** First {@link #MAX_PROMPT_LINES} source lines with a trailing ellipsis. */
    private String clampedPromptText() {
        StringBuilder sb = new StringBuilder();
        int line = 0;
        for (int i = 0; i < promptFullText.length() && line < MAX_PROMPT_LINES; i++) {
            char c = promptFullText.charAt(i);
            sb.append(c);
            if (c == '\n') {
                line++;
            }
        }
        return sb.toString().stripTrailing() + " \u2026";
    }

    private void setPromptHtml(String plainText) {
        promptLabel.setText("<html>" + plainText.replace("\n", "<br>") + "</html>");
    }

    private void addPromptToggle() {
        promptToggle = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowMorePrompt"));
        promptToggle.setBorder(BorderFactory.createEmptyBorder(2, 0, 4, 0));
        promptToggle.setContentAreaFilled(false);
        promptToggle.setBorderPainted(false);
        promptToggle.setFocusPainted(false);
        promptToggle.setOpaque(false);
        promptToggle.setForeground(ThemeManager.getCurrentTheme().permissionAccent());
        promptToggle.setFont(promptLabel.getFont().deriveFont(Font.PLAIN));
        promptToggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        promptToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        promptToggle.addActionListener(e -> togglePromptExpanded());
        JPanel wrapper = (JPanel) promptLabel.getParent();
        wrapper.add(promptToggle, 1);
    }

    private void removePromptToggle() {
        if (promptToggle != null) {
            Container parent = promptToggle.getParent();
            if (parent != null) {
                parent.remove(promptToggle);
            }
            promptToggle = null;
        }
    }

    private void togglePromptExpanded() {
        promptExpanded = !promptExpanded;
        if (promptExpanded) {
            setPromptHtml(promptFullText);
            promptToggle.setText(NbBundle.getMessage(UIBundle.class, "BTN_ShowLessPrompt"));
        } else {
            setPromptHtml(clampedPromptText());
            promptToggle.setText(NbBundle.getMessage(UIBundle.class, "BTN_ShowMorePrompt"));
        }
        Container wrapper = promptLabel.getParent();
        if (wrapper != null) {
            wrapper.revalidate();
            wrapper.repaint();
        }
    }

    List<FileChange> getCurrentFileChanges() {
        return currentFileChanges;
    }

    /** Returns the async future that computes the file changes, if one is in flight. */
    CompletableFuture<List<FileChange>> getFileChangesFuture() {
        return fileChangesFuture;
    }

    void showRequest(String prompt, JsonNode options, CompletableFuture<String> responseFuture) {
        showRequest(prompt, options, responseFuture, null);
    }

    void showRequest(String prompt, JsonNode options, CompletableFuture<String> responseFuture, JsonNode toolCall) {
        this.pendingResponse = responseFuture;
        this.pendingElicitation = null;
        this.elicitationRequest = null;
        this.requestActive = true;

        JPanel promptWrapper = (JPanel) promptLabel.getParent();
        while (promptWrapper.getComponentCount() > 1) {
            promptWrapper.remove(1); // remove old context label
        }

        String context = toolCall != null ?
            ToolContextExtractor.extractToolContext(toolCall, Integer.MAX_VALUE) : null;
        String contextLabelText = NbBundle.getMessage(UIBundle.class, "LBL_ContextLabel");
        String splitToken = "\n<b>" + contextLabelText
                + ":</b> <font face=\"monospace\" color=\"#F44336\"></font>\n";

        if (context != null && !context.isEmpty() && prompt.contains(splitToken)) {
            // Split the prompt to inject the context label
            String[] parts = prompt.split(Pattern.quote(splitToken));
            setPrompt(parts[0]);

            JPanel contextRow = new JPanel(new BorderLayout(4, 0));
            contextRow.setOpaque(false);
            contextRow.setAlignmentX(Component.LEFT_ALIGNMENT);

            JLabel prefixLabel = new JLabel("<html><b>" + contextLabelText + ":</b> </html>");
            prefixLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
            prefixLabel.setForeground(ThemeManager.getCurrentTheme().permissionTitle());
            contextRow.add(prefixLabel, BorderLayout.WEST);

            StartTruncatingLabel contextLabel = new StartTruncatingLabel(context);
            contextLabel.setFont(ThemeManager.getPermissionMonospaceFont().deriveFont(Font.PLAIN));
            contextLabel.setForeground(new Color(0xF44336));
            contextRow.add(contextLabel, BorderLayout.CENTER);

            promptWrapper.add(contextRow);

            if (parts.length > 1) {
                String suffixHtml = "<html>" + parts[1].replace("\n", "<br>") + "</html>";
                FitEditorPane suffixLabel = FitEditorPane.createHtmlPane(suffixHtml, null, "system", false);
                suffixLabel.setBorder(BorderFactory.createEmptyBorder(8, 0, 8, 0));
                suffixLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
                suffixLabel.setForeground(ThemeManager.getCurrentTheme().permissionTitle());
                promptWrapper.add(suffixLabel);
            }
        } else {
            setPrompt(prompt);
        }

        contentBlocks.removeAll();
        currentFileChanges = null;
        fileChangesFuture = null;

        // Build buttons without Show Diff initially — file changes load async
        buttonPanel.removeAll();
        buildButtons(options, responseFuture);
        buttonPanel.revalidate();
        buttonPanel.repaint();

        // Show the panel immediately so the user sees the prompt + buttons
        slideOpen();
        wobbleAnimator.scheduleStart();

        // Load content blocks asynchronously to avoid blocking EDT with file I/O
        if (toolCall != null) {
            boolean isExecute = toolCall.has("kind") && "execute".equals(toolCall.get("kind").asText());
            if (isExecute) {
                // No file I/O needed — safe to build on EDT
                buildExecuteContext(toolCall);
                contentScroll.revalidate();
            } else {
                loadContentBlocksAsync(toolCall, options, responseFuture);
            }
        }
    }

    /**
     * Shows an {@code elicitation/create} form in the same slide-in panel used for tool
     * permissions. A one-property required single choice is rendered as primary option
     * buttons (the 1-click fast path); everything else renders a validated form with an
     * explicit Submit.
     */
    void showElicitation(ElicitationRequest request, CompletableFuture<ElicitationOutcome> responseFuture) {
        this.pendingResponse = null;
        this.pendingElicitation = responseFuture;
        this.elicitationRequest = request;
        this.allowAction = null;
        this.requestActive = true;

        String prompt = request.message();
        if (prompt == null || prompt.isBlank()) {
            prompt = request.schema() != null && request.schema().title() != null
                    ? request.schema().title() : NbBundle.getMessage(UIBundle.class, "MSG_ElicitationRequested");
        }
        setPrompt(prompt);

        contentBlocks.removeAll();
        currentFileChanges = null;
        fileChangesFuture = null;

        ElicitationFormBuilder builder = new ElicitationFormBuilder(request);
        boolean fastPath = builder.isSingleChoiceFastPath();
        if (!fastPath) {
            contentBlocks.add(builder.build());
        }

        ColorTheme theme = ThemeManager.getCurrentTheme();
        buttonPanel.removeAll();
        if (fastPath) {
            ElicitationProperty only = builder.singleProperty();
            for (EnumOption option : builder.fastPathOptions()) {
                String label = option.title() != null && !option.title().isBlank()
                        ? option.title() : option.value();
                JButton button = createButton(label, theme.permissionGrantFg(),
                        theme.permissionGrantBg(), theme.permissionGrantBorder());
                if (option.description() != null) {
                    button.setToolTipText(option.description());
                }
                button.addActionListener(event -> completeElicitation(
                        ElicitationOutcome.accept(Map.of(only.key(), option.value()))));
                buttonPanel.add(button);
            }
            JButton decline = createButton(NbBundle.getMessage(UIBundle.class, "BTN_Decline"),
                    theme.permissionDenyFg(), theme.permissionDenyBg(), theme.permissionDenyBorder());
            decline.addActionListener(event -> completeElicitation(ElicitationOutcome.decline()));
            buttonPanel.add(decline);
        } else {
            JButton decline = createButton(NbBundle.getMessage(UIBundle.class, "BTN_Decline"),
                    theme.permissionDenyFg(), theme.permissionDenyBg(), theme.permissionDenyBorder());
            decline.addActionListener(event -> completeElicitation(ElicitationOutcome.decline()));

            JButton submit = createButton(NbBundle.getMessage(UIBundle.class, "BTN_Submit"),
                    theme.permissionGrantFg(), theme.permissionGrantBg(), theme.permissionGrantBorder());
            submit.addActionListener(event -> {
                Map<String, Object> values = builder.validatedValues();
                if (values != null) {
                    completeElicitation(ElicitationOutcome.accept(values));
                }
            });
            submit.setEnabled(builder.isValid());
            builder.addValidationListener(() -> submit.setEnabled(builder.isValid()));
            builder.setSubmitAction(submit::doClick);

            buttonPanel.add(decline);
            buttonPanel.add(submit);
        }

        buttonPanel.revalidate();
        buttonPanel.repaint();
        contentScroll.revalidate();
        contentScroll.repaint();

        slideOpen();
        wobbleAnimator.scheduleStart();
    }

    /**
     * Completes the active elicitation, closes the panel and records a compact result in the
     * thread. A cancel (Stop, dismissal, session switch) closes silently.
     */
    private void completeElicitation(ElicitationOutcome outcome) {
        CompletableFuture<ElicitationOutcome> future = pendingElicitation;
        if (!requestActive || future == null) {
            return;
        }
        String summary = elicitationSummary(outcome);
        pendingElicitation = null;
        requestActive = false;
        slideClose();
        if (!future.isDone()) {
            future.complete(outcome);
        }
        if (outcome.action() == Action.ACCEPT) {
            fireResult(NbBundle.getMessage(UIBundle.class, "MSG_ElicitationAnswered", summary),
                    true, null);
        } else if (outcome.action() == Action.DECLINE) {
            fireResult(NbBundle.getMessage(UIBundle.class, "MSG_ElicitationDeclined"), false, null);
        }
        elicitationRequest = null;
    }

    /** Human-readable form of the accepted content, preferring option titles. */
    private String elicitationSummary(ElicitationOutcome outcome) {
        List<String> parts = new ArrayList<>();
        ElicitationRequest request = elicitationRequest;
        Map<String, Object> content = outcome.content() != null ? outcome.content() : Map.of();
        for (Map.Entry<String, Object> entry : content.entrySet()) {
            ElicitationProperty property = request != null && request.schema() != null
                    ? request.schema().properties().get(entry.getKey()) : null;
            String display = String.valueOf(entry.getValue());
            if (property != null) {
                for (EnumOption option : property.options()) {
                    if (option.value().equals(display)) {
                        display = option.title() != null && !option.title().isBlank()
                                ? option.title() : option.value();
                        break;
                    }
                }
            }
            parts.add(display);
        }
        String joined = String.join(", ", parts);
        return joined.length() > 80 ? joined.substring(0, 77) + "\u2026" : joined;
    }

    /**
     * Loads file-change content blocks on a background thread (file I/O),
     * then populates the UI on EDT. This prevents blocking the EDT when the
     * permission request involves many or large file diffs.
     */
    private void loadContentBlocksAsync(JsonNode toolCall, JsonNode options,
            CompletableFuture<String> responseFuture) {
        CompletableFuture<List<FileChange>> prepareFuture =
            CompletableFuture.supplyAsync(() -> prepareFileChanges(toolCall), DIFF_RP);
        fileChangesFuture = prepareFuture;
        prepareFuture.thenAcceptAsync(expanded -> {
                // Still this request, and still a permission: the load runs on DIFF_RP, so the
                // next queued item (a permission or an elicitation form) may own the panel by the
                // time this callback lands. Rebuilding buttons for the old request would replace
                // the new request's controls with ones wired to an already-completed future.
                if (!requestActive || pendingResponse != responseFuture) return;
                currentFileChanges = expanded;
                if (!expanded.isEmpty()) {
                    populateFileListUI(expanded);
                }
                // Rebuild buttons to show/hide Show Diff button now that
                // currentFileChanges is populated
                buttonPanel.removeAll();
                buildButtons(options, responseFuture);
                buttonPanel.revalidate();
                buttonPanel.repaint();
                contentScroll.revalidate();
                contentScroll.repaint();
            }, SwingUtilities::invokeLater)
            .exceptionally(ex -> {
                LOG.warn("Failed to load content blocks for diff viewer", ex);
                SwingUtilities.invokeLater(() -> {
                    if (!requestActive || pendingResponse != responseFuture) return;
                    showUnparseableDiffMessage();
                    contentScroll.revalidate();
                });
                return null;
            });
    }

    /**
     * Rejects the pending permission request, closes the panel, and re-enables input.
     * Called externally (e.g. from Stop button) to dismiss a stuck permission request.
     */
    void rejectRequest() {
        if (requestActive && pendingElicitation != null && !pendingElicitation.isDone()) {
            completeElicitation(ElicitationOutcome.cancel());
            return;
        }
        if (requestActive && pendingResponse != null && !pendingResponse.isDone()) {
            pendingResponse.complete("reject");
            slideClose();
            fireResult(NbBundle.getMessage(UIBundle.class, "MSG_PermissionDenied"), false, "reject");
        }
    }

    /**
     * Answers the active request without a click, for break mode: completes its future with
     * {@code optionId} and closes the panel. No result is fired here — the caller records the
     * break-mode chat line, so an auto-answer reads like a request answered on arrival.
     */
    void answerActive(String optionId) {
        if (!requestActive || pendingResponse == null) {
            return;
        }
        requestActive = false;
        slideClose();
        if (!pendingResponse.isDone()) {
            pendingResponse.complete(optionId);
        }
    }

    /**
     * Force-dismisses the panel (permission or config-confirm) and re-enables the
     * chat input regardless of state. Used to recover from a server crash so the
     * input text area is never left disabled with a stuck modal panel.
     */
    public void dismissActiveRequest() {
        if (pendingElicitation != null && !pendingElicitation.isDone()) {
            pendingElicitation.complete(ElicitationOutcome.cancel());
        }
        if (requestActive && pendingResponse != null && !pendingResponse.isDone()) {
            pendingResponse.complete("reject");
        }
        pendingElicitation = null;
        elicitationRequest = null;
        requestActive = false;
        stopWobble();
        slideClose();
    }

    private void buildButtons(JsonNode options, CompletableFuture<String> responseFuture) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        allowAction = null;

        // Show Diff button — secondary style, does not dismiss the prompt
        if (currentFileChanges != null && !currentFileChanges.isEmpty()) {
            JButton showDiffBtn = createButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff"), null, null, null);
            ButtonMnemonics.apply(showDiffBtn, 'D');
            showDiffBtn.addActionListener(e -> {
                stopWobble();
                openDiffView(currentFileChanges);
            });
            buttonPanel.add(showDiffBtn);
        }

        if (options != null && options.isArray() && !options.isEmpty()) {
            for (PermissionOption.Choice choice : PermissionOption.choices(options)) {
                PermissionOption po = choice.option();
                char mnemonic = choice.mnemonic();

                JButton btn;
                if (po.kind().contains("allow")) {
                    btn = createButton(po.name(), theme.permissionGrantFg(),
                            theme.permissionGrantBg(), theme.permissionGrantBorder());
                    applyMnemonic(btn, mnemonic);
                    if (po.name().toLowerCase(Locale.ROOT).contains("always")) {
                        btn.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_AlwaysAllow"));
                    }
                    // Ctrl+Alt+A is labelled "Allow Once", so it must answer the first
                    // allow option (the plain/once one). Taking the last would turn the
                    // shortcut into a permanent policy change — Devin's last allow
                    // option is "Yes, switch to bypass mode".
                    if (allowAction == null) {
                        allowAction = () -> {
                            pendingResponse.complete(po.id());
                            slideClose();
                            fireResult(po.name(), true, po.id());
                        };
                    }
                } else if (po.kind().contains("reject") || po.kind().contains("deny")) {
                    btn = createButton(po.name(), theme.permissionDenyFg(),
                            theme.permissionDenyBg(), theme.permissionDenyBorder());
                    applyMnemonic(btn, mnemonic);
                } else {
                    btn = createButton(po.name(), null, null, null);
                }
                btn.addActionListener(e -> {
                    pendingResponse.complete(po.id());
                    boolean allowed = po.kind().contains("allow");
                    String statusText = po.name();
                    slideClose();
                    fireResult(statusText, allowed, po.id());
                });
                buttonPanel.add(btn);
            }
        } else {
            JButton denyBtn = createButton(
                    NbBundle.getMessage(UIBundle.class, "BTN_Deny"),
                    theme.permissionDenyFg(), theme.permissionDenyBg(),
                    theme.permissionDenyBorder());
            ButtonMnemonics.apply(denyBtn, 'R');
            JButton allowBtn = createButton(
                    NbBundle.getMessage(UIBundle.class, "BTN_Allow"),
                    theme.permissionGrantFg(), theme.permissionGrantBg(),
                    theme.permissionGrantBorder());
            ButtonMnemonics.apply(allowBtn, 'A');
            allowAction = () -> {
                pendingResponse.complete("allow");
                slideClose();
                fireResult(NbBundle.getMessage(UIBundle.class, "MSG_PermissionGranted"), true, "allow");
            };

            allowBtn.addActionListener(e -> allowAction.run());

            denyBtn.addActionListener(e -> {
                pendingResponse.complete("reject");
                slideClose();
                fireResult(NbBundle.getMessage(UIBundle.class, "MSG_PermissionDenied"), false, "reject");
            });

            buttonPanel.add(denyBtn);
            buttonPanel.add(allowBtn);
        }
    }

    /** Applies a row mnemonic; options with an unknown kind get none. */
    private static void applyMnemonic(JButton btn, char mnemonic) {
        ButtonMnemonics.apply(btn, mnemonic);
    }

    /** Creates a styled button. Pass null for any color to use defaults. */
    private static JButton createButton(String text, Color fg, Color bg, Color border) {
        JButton btn = new JButton(text);
        btn.setFocusPainted(false);
        if (fg != null) btn.setForeground(fg);
        if (bg != null) btn.setBackground(bg);
        if (border != null) btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(border, 1),
                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
        return btn;
    }

    /**
     * Runs on a background thread. Parses diff data from the tool call,
     * reads files from disk to expand fragments into full-file diffs,
     * and deduplicates. No Swing components are created here.
     */
    private List<FileChange> prepareFileChanges(JsonNode toolCall) {
        List<FileChange> fragmentChanges = ToolCallDiffParser.parse(toolCall);
        if (fragmentChanges.isEmpty()) {
            return List.of();
        }

        // Expand each fragment individually (read full file, apply just this
        // fragment's change) without merging. A file with 3 edits produces 3
        // entries, each showing full-file diff with that one hunk applied.
        String cwd = getSessionDirectory();
        List<FileChange> expanded = new ArrayList<>();
        for (FileChange fc : fragmentChanges) {
            if (fc.status() == 'M' && !"unknown".equals(fc.filePath())
                    && !fc.oldContent().isEmpty()) {
                File f = resolveFilePath(fc.filePath(), cwd);
                if (f != null && f.isFile()) {
                    try {
                        String fullContent = Files.readString(f.toPath());
                        if (fullContent.contains(fc.oldContent())) {
                            String modified = fullContent.replace(fc.oldContent(), fc.newContent());
                            expanded.add(new FileChange(fc.filePath(), fullContent, modified, 'M'));
                            continue;
                        }
                    } catch (IOException e) {
                        // fall through to add fragment as-is
                    }
                }
            }
            expanded.add(fc);
        }

        // Dedup again after expansion — rawInput.diff and content[] can both
        // describe the same change and produce identical expanded files.
        // Ignore trailing newlines when comparing to handle diff parser variations.
        List<FileChange> dedupedExpanded = new ArrayList<>();
        for (FileChange fc : expanded) {
            boolean duplicate = false;
            for (FileChange ex : dedupedExpanded) {
                if (ex.filePath().equals(fc.filePath()) &&
                    ex.status() == fc.status() &&
                    trimSafe(ex.oldContent()).equals(trimSafe(fc.oldContent())) &&
                    trimSafe(ex.newContent()).equals(trimSafe(fc.newContent()))) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                dedupedExpanded.add(fc);
            }
        }
        return dedupedExpanded;
    }

    /**
     * Runs on EDT. Builds the file-list UI rows from the pre-computed
     * FileChange list produced by {@link #prepareFileChanges}.
     */
    private void populateFileListUI(List<FileChange> expanded) {
        // Count occurrences per file path to detect duplicates
        Map<String, Integer> pathCount = new HashMap<>();
        for (FileChange fc : expanded) {
            pathCount.merge(fc.filePath(), 1, Integer::sum);
        }

        ColorTheme theme = ThemeManager.getCurrentTheme();
        Font monoFont = ThemeManager.getPermissionMonospaceFont();

        // Track per-file hunk index
        Map<String, Integer> hunkIndex = new HashMap<>();

        for (int i = 0; i < expanded.size(); i++) {
            FileChange fc = expanded.get(i);
            if (i > 0) contentBlocks.add(Box.createVerticalStrut(4));

            JPanel row = new JPanel(new BorderLayout(4, 0));
            row.setBorder(BorderFactory.createEmptyBorder(0, 0, 2, 0));
            row.setOpaque(false);

            String dispPath = displayPath(fc.filePath());
            String name = new File(fc.filePath()).getName();
            int count = pathCount.getOrDefault(fc.filePath(), 1);
            if (count > 1) {
                int n = hunkIndex.merge(fc.filePath(), 1, Integer::sum);
                name = name + " (H" + n + ")";
            }

            // Show filename prominently, parent path greyed out
            JLabel nameLabel = new JLabel();
            nameLabel.setIcon(ThemeManager.getIcon("file.svg", 14));
            nameLabel.setIconTextGap(6);
            nameLabel.setToolTipText(fc.filePath());

            String parent = dispPath.substring(0, Math.max(0, dispPath.length() - new File(fc.filePath()).getName().length()));
            String fnameHex = Integer.toHexString(theme.permissionFilename().getRGB() & 0xFFFFFF);
            String pathHex = Integer.toHexString(theme.permissionPath().getRGB() & 0xFFFFFF);
            if (!parent.isEmpty() && !parent.equals(new File(fc.filePath()).getName())) {
                nameLabel.setText("<html><font color='#" + fnameHex
                        + "'><b>" + XmlUtils.escapeHtml(name) + "</b></font> <font color='#"
                        + pathHex + "'>" + XmlUtils.escapeHtml(parent) + "</font></html>");
            } else {
                nameLabel.setText("<html><font color='#" + fnameHex
                        + "'><b>" + XmlUtils.escapeHtml(name) + "</b></font></html>");
            }

            String statusStr = "(" + fc.status() + ")";
            JLabel statusLabel = new JLabel(statusStr);
            statusLabel.setFont(monoFont);
            statusLabel.setForeground(statusColor(fc.status()));

            row.add(nameLabel, BorderLayout.CENTER);
            row.add(statusLabel, BorderLayout.EAST);
            contentBlocks.add(row);
        }
    }

    private void showUnparseableDiffMessage() {
        JLabel msgLabel = new JLabel(
                NbBundle.getMessage(UIBundle.class, "MSG_UnparseableDiffPreview"));
        msgLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        row.setOpaque(false);
        row.add(msgLabel);
        contentBlocks.add(row);
    }



    /** Builds context for execute (bash) tool calls: shows command + workdir. */
    private void buildExecuteContext(JsonNode toolCall) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Font monoFont = ThemeManager.getPermissionMonospaceFont();
        String command = null;
        String workdir = null;

        // Extract from rawInput (ACP permission format)
        if (toolCall.has("rawInput") && toolCall.get("rawInput").isObject()) {
            JsonNode rawInput = toolCall.get("rawInput");
            if (rawInput.has("command")) command = rawInput.get("command").asText();
            if (rawInput.has("workdir")) workdir = rawInput.get("workdir").asText();
        }
        // Fallback to args
        if (command == null && (toolCall.has("args") || toolCall.has("arguments"))) {
            JsonNode args = toolCall.has("args") ? toolCall.get("args") : toolCall.get("arguments");
            if (args.has("command")) command = args.get("command").asText();
            if (args.has("workdir")) workdir = args.get("workdir").asText();
        }

        if (command == null) return;

        // Command row
        JPanel cmdRow = new JPanel(new BorderLayout(4, 0));
        cmdRow.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        cmdRow.setOpaque(false);
        JLabel cmdIcon = new JLabel(ThemeManager.getIcon("tool.svg", 14));
        cmdIcon.setVerticalAlignment(SwingConstants.TOP);

        JTextArea cmdText = new JTextArea(command);
        cmdText.setEditable(false);
        cmdText.setLineWrap(true);
        cmdText.setWrapStyleWord(true);
        cmdText.setFont(monoFont);
        cmdText.setForeground(theme.permissionFilename());
        cmdText.setOpaque(false);
        cmdText.setBackground(new Color(0, 0, 0, 0));
        cmdText.setBorder(null);
        cmdText.setToolTipText(command);

        cmdRow.add(cmdIcon, BorderLayout.WEST);
        cmdRow.add(cmdText, BorderLayout.CENTER);
        contentBlocks.add(cmdRow);

        // Workdir row (if available)
        if (workdir != null && !workdir.isEmpty()) {
            JPanel wdRow = new JPanel(new BorderLayout(4, 0));
            wdRow.setOpaque(false);
            // Indent with empty label of icon width
            JLabel wdIcon = new JLabel(ThemeManager.getIcon("file.svg", 14));
            wdIcon.setVerticalAlignment(SwingConstants.TOP);

            String dispWd = displayPath(workdir);
            JTextArea wdText = new JTextArea(dispWd);
            wdText.setEditable(false);
            wdText.setLineWrap(true);
            wdText.setWrapStyleWord(true);
            wdText.setFont(monoFont);
            wdText.setForeground(theme.permissionPath());
            wdText.setOpaque(false);
            wdText.setBackground(new Color(0, 0, 0, 0));
            wdText.setBorder(null);
            wdText.setToolTipText(workdir);

            wdRow.add(wdIcon, BorderLayout.WEST);
            wdRow.add(wdText, BorderLayout.CENTER);
            contentBlocks.add(wdRow);
        }
    }

    /** Strips the session working directory prefix from a file path for display. */
    static String displayPath(String filePath) {
        String cwd = getSessionDirectory();
        if (cwd != null && filePath.startsWith(cwd + "/")) {
            return filePath.substring(cwd.length() + 1);
        }
        return new File(filePath).getName();
    }

    /** Returns the current session's working directory, or null. */
    private static String getSessionDirectory() {
        SessionQuery sq = PlatformBridge.serviceSafe(SessionQuery.class);
        return sq != null ? sq.getCurrentSessionDirectory() : null;
    }

    /** Resolves a possibly-relative file path against the session directory. */
    private static File resolveFilePath(String path, String cwd) {
        if (path.startsWith("/")) return new File(path);
        if (cwd != null) return new File(cwd, path);
        return new File(path);
    }

    private static String trimSafe(String s) {
        if (s == null) return "";
        return s.trim();
    }

    /** Flashes the OS taskbar to draw attention to the permission request. */
    private static void flashTaskbar() {
        try {
            if (!Taskbar.isTaskbarSupported()) return;
            Window w = WindowManager.getDefault().getMainWindow();
            if (w == null) return;
            Taskbar tb = Taskbar.getTaskbar();
            // requestWindowUserAttention (Java 20+) or requestWindowFocus (Java 9-17)
            try {
                tb.getClass().getMethod("requestWindowUserAttention", Window.class)
                        .invoke(tb, w);
            } catch (NoSuchMethodException e) {
                try {
                    tb.getClass().getMethod("requestWindowFocus", Window.class)
                            .invoke(tb, w);
                } catch (NoSuchMethodException e2) {
                    // Neither method available — skip
                }
            }
        } catch (Exception ex) {
            // Silently ignore — taskbar flash is best-effort
        }
    }

    private static Color statusColor(char status) {
        return switch (status) {
            case 'A' -> new Color(0x28a745);
            case 'D' -> new Color(0xd73a49);
            default -> new Color(0x0366d6);
        };
    }

    /** Opens a TopComponent with file list + side-by-side diff (delegates to StashDiffAction). */
    public static void openDiffView(List<FileChange> changes) {
        StashDiffAction.openPermissionDiffView(changes);
    }

    private void fireResult(String statusText, boolean allowed, String optionId) {
        requestActive = false;
        if (onResult != null) {
            onResult.onResult(statusText, allowed, optionId);
        }
    }

    private void slideOpen() {
        assert SwingUtilities.isEventDispatchThread();
        stopSlideTimer();
        slideClosing = false;
        setVisible(true);
        // Clear any stale preferred-size override from previous slideClose()
        // so getPreferredSize() returns the natural layout height.
        setPreferredSize(null);

        int expectedWidth = getParent() != null ? getParent().getWidth() : 400;
        if (expectedWidth > 0) {
            setSize(new Dimension(expectedWidth, Short.MAX_VALUE));
            doLayout();
        }

        revalidate();
        int targetHeight = getPreferredSize().height;
        setPreferredSize(new Dimension(expectedWidth, 0));
        revalidate();

        flashTaskbar();

        slideTimer = new Timer(SLIDE_INTERVAL_MS, null);
        final int[] step = {0};
        slideTimer.addActionListener(e -> {
            step[0]++;
            int h = targetHeight * step[0] / SLIDE_STEPS;
            setPreferredSize(new Dimension(getParent() != null ? getParent().getWidth() : 400, h));
            setSize(new Dimension(getWidth(), h));
            revalidate();
            if (step[0] >= SLIDE_STEPS) {
                slideTimer.stop();
                slideTimer = null;
                // Release preferred-size override so layout uses natural height
                setPreferredSize(null);
                revalidate();
            }
        });
        slideTimer.start();
    }

    void slideClose() {
        assert SwingUtilities.isEventDispatchThread();
        if (!isVisible()) return;
        if (slideClosing) return; // close animation already running
        stopSlideTimer();
        slideClosing = true;
        stopWobble();
        int startHeight = getHeight();
        slideTimer = new Timer(SLIDE_INTERVAL_MS, null);
        final int[] step = {SLIDE_STEPS};
        slideTimer.addActionListener(e -> {
            step[0]--;
            int h = startHeight * step[0] / SLIDE_STEPS;
            setPreferredSize(new Dimension(getParent() != null ? getParent().getWidth() : 400, h));
            revalidate();
            if (step[0] <= 0) {
                slideTimer.stop();
                slideTimer = null;
                slideClosing = false;
                setVisible(false);
                setPreferredSize(new Dimension(0, 0));
                revalidate();
            }
        });
        slideTimer.start();
    }

    /** Stops the running slide animation, if any. EDT-only. */
    private void stopSlideTimer() {
        if (slideTimer != null) {
            slideTimer.stop();
            slideTimer = null;
        }
    }

    /**
     * Shows a config-confirmation prompt with a single Continue button.
     * The future is completed when the user clicks Continue. No permission
     * result is fired (no chat message added), making this suitable for
     * the pre-preamble config flow.
     */
    public void showConfigConfirm(String prompt, CompletableFuture<String> onContinue) {
        this.pendingResponse = onContinue;
        this.pendingElicitation = null;
        this.elicitationRequest = null;
        this.requestActive = true;

        setPrompt(prompt);

        buttonPanel.removeAll();
        JButton continueBtn = new JButton(NbBundle.getMessage(UIBundle.class, "BTN_Continue"));
        continueBtn.setFocusPainted(false);
        continueBtn.addActionListener(e -> {
            pendingResponse.complete("continue");
            requestActive = false;
            slideClose();
        });
        buttonPanel.add(continueBtn);
        buttonPanel.revalidate();
        buttonPanel.repaint();

        slideOpen();
        wobbleAnimator.scheduleStart();
    }

    @Override
    public void paint(Graphics g) {
        if (wobbleAnimator.x() != 0 || wobbleAnimator.y() != 0) {
            Graphics2D g2d = (Graphics2D) g.create();
            g2d.translate(wobbleAnimator.x(), wobbleAnimator.y());
            super.paint(g2d);
            g2d.dispose();
        } else {
            super.paint(g);
        }
    }

    @Override
    public void removeNotify() {
        stopSlideTimer();
        slideClosing = false;
        wobbleAnimator.stop();
        super.removeNotify();
    }

    /** Stops the wobble animation and its repeat cycle. */
    private void stopWobble() {
        wobbleAnimator.stop();
    }

    /** Triggers the "allow" action, e.g. from a global keyboard shortcut. */
    void triggerAllow() {
        if (requestActive && isVisible() && allowAction != null) {
            allowAction.run();
        }
    }

    /** Triggers the "reject" action, e.g. from Escape key. */
    void triggerReject() {
        if (requestActive && isVisible() && pendingResponse != null) {
            LOG.info("Permission rejected via Escape key binding");
            pendingResponse.complete("reject");
            slideClose();
            fireResult(NbBundle.getMessage(UIBundle.class, "MSG_PermissionDenied"), false, "reject");
        }
    }

    boolean isRequestActive() {
        return requestActive;
    }

    /**
     * Re-shows a pending permission request whose panel was dismissed without
     * being answered (e.g. the assistant window lost focus or the panel was
     * closed). Re-runs the slide-open animation over the still-active request.
     * No-op when no request is active. This is the recovery path that lets the
     * user get back a missed permission dialog instead of leaving the server
     * blocked indefinitely — the connection watchdog is suspended while a
     * permission is pending, so nothing else will ever release it.
     */
    void resurface() {
        if (!requestActive) return;
        // Already fully shown (non-zero height) — nothing to recover.
        if (isVisible() && getHeight() > 0) return;
        slideOpen();
        wobbleAnimator.scheduleStart();
    }

    /** Immediately buzzes the panel to draw attention to the pending permission request
     *  (e.g. when the user tries to send a new message while a request is showing).
     *  Triggers a rapid wobble burst and an audible beep (when not headless). */
    void buzz() {
        wobbleAnimator.buzz();
        if (!GraphicsEnvironment.isHeadless()) {
            Toolkit.getDefaultToolkit().beep();
        }
    }

    private static class ScrollableBlocksPanel extends JPanel implements Scrollable {
        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }
        @Override
        public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) {
            return 16;
        }
        @Override
        public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) {
            return 16;
        }
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }
        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
