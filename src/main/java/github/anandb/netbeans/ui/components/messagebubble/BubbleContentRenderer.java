package github.anandb.netbeans.ui.components.messagebubble;

import github.anandb.netbeans.ui.components.collapsible.CollapsibleNoticePane;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleCodePane;
import github.anandb.netbeans.ui.components.collapsible.CollapsibleActivityPane;
import github.anandb.netbeans.ui.components.collapsible.BaseCollapsiblePane;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.regex.Matcher;

import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

import org.openide.util.RequestProcessor;

import github.anandb.netbeans.pattern.CodeFencePattern;
import github.anandb.netbeans.pattern.EmbeddedImageLinkPattern;
import github.anandb.netbeans.pattern.LatexMathPattern;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.SlidingTask;

import static org.apache.commons.lang3.StringUtils.isNotBlank;
import github.anandb.netbeans.ui.rendering.TableDetector;
import github.anandb.netbeans.ui.rendering.FitEditorPane;
import github.anandb.netbeans.ui.rendering.HtmlContentPreparer;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.common.RoundedPanel;

// DSL-LEAF: not a controller — renders bubble content (segment → component).
// Migration target: BubbleContentSpec; the per-MessageType render dispatch
// stays imperative until the DSL can express it declaratively.
public class BubbleContentRenderer {

    private static final Logger LOG = Logger.from(BubbleContentRenderer.class);

    /** Coalescing window: formula completions in a burst refresh the bubble once. */
    static final int MATH_REFRESH_DELAY_MS = 100;
    private static final RequestProcessor MATH_REFRESH_RP =
            new RequestProcessor("beanbot-bubble-refresh", 1, true);
    private final JPanel segments;
    private final StringBuilder text;
    private final String role;
    private final ArrayList<CollapsibleState> codeStates;
    private final BubbleStreamer streamer;
    private final Level severity;

    /** Last text length we rendered. Used to short-circuit re-renders when text
     *  is unchanged (e.g. toggleAllBlocks calls updateContent without text delta). */
    private int lastRenderedTextLength = -1;
    private int lastRenderedTextHash = 0;

    /** Composite bubbles adopt live panes, so single-pane render paths stop. */
    private boolean composite;
    private int fontSizeOverride = -1;

    /** Last render inputs, so a finished LaTeX image can trigger the same render again. */
    private ColorTheme lastTheme;
    private boolean lastExpanded;
    private String lastToolTitle;
    private boolean pendingMathRefresh;

    /** One stable listener per bubble, so a formula's waiter set cannot grow per streaming tick. */
    private final Runnable mathRefresh = this::scheduleMathRefresh;

    /** Sliding task: a burst of finished formulas triggers one refresh after the last one. */
    private final SlidingTask mathRefreshTask =
            new SlidingTask(MATH_REFRESH_RP, MATH_REFRESH_DELAY_MS, this::queueMathRefreshOnEdt);
    public record CollapsibleState(boolean expanded) {}

    /** Text inset inside the bubble padding for rendered assistant HTML. */
    private static final EmptyBorder CHAT_TEXT_INSETS = new EmptyBorder(6, 12, 6, 12);

    /** Matches the extra vertical paragraph spacing in rendered assistant HTML. */
    private static final EmptyBorder USER_CHAT_TEXT_INSETS = new EmptyBorder(14, 12, 14, 12);

    BubbleContentRenderer(JPanel segments, StringBuilder text, String role,
                          ArrayList<CollapsibleState> codeStates, BubbleStreamer streamer) {
        this(segments, text, role, codeStates, streamer, null);
    }

    BubbleContentRenderer(JPanel segments, StringBuilder text, String role,
                          ArrayList<CollapsibleState> codeStates, BubbleStreamer streamer,
                          Level severity) {
        this.segments = segments;
        this.text = text;
        this.role = role;
        this.codeStates = codeStates;
        this.streamer = streamer;
        this.severity = severity;
    }

    void setFontSizeOverride(int size) {
        if (this.fontSizeOverride != size) {
            this.fontSizeOverride = size;
            this.lastRenderedTextHash = 0; // Force re-render on next updateContent
        }
    }

    /** Marks this bubble as a composite of adopted live panes. */
    void setComposite() {
        composite = true;
    }

    /** The first segment when it is a collapsible pane, else null. */
    private BaseCollapsiblePane firstPane() {
        if (segments.getComponentCount() == 0) {
            return null;
        }
        Component first = segments.getComponent(0);
        return first instanceof BaseCollapsiblePane pane ? pane : null;
    }

    private void handleToolThoughtContent(ColorTheme theme, boolean expanded, String toolTitle) {
        // Composite bubbles own live panes; never touch the first pane here.
        if (composite) {
            return;
        }
        String displayContent = text.toString();
        String title = toolTitle != null ? toolTitle
                : UIUtils.msg("LBL_ExecutionStepsPlain");
        BaseCollapsiblePane existing = firstPane();
        if (existing != null) {
            updatePaneContent(existing, title, displayContent, expanded);
            // No explicit segments.revalidate() — JTextArea.append() inside
            // appendContent() already invalidates the text area and all
            // ancestors via BasicTextUI.update(). The natural invalidation
            // chain is sufficient; the container layout pass (triggered by
            // scrollToBottom or the next EDT dispatch) handles layout.
            return;
        }
        if (segments.getComponentCount() > 0) {
            // Unexpected state: first component is not a collapsible pane.
            // Clear it before adding the correct pane.
            segments.removeAll();
        }
        CollapsibleActivityPane pane = new CollapsibleActivityPane(title, displayContent, expanded);
        streamer.setLastDisplayedLength(displayContent.length());
        segments.add(pane);
        // No segments.revalidate() here — JTextArea.append() inside
        // CollapsibleActivityPane constructor already invalidates the
        // component hierarchy. The container layout pass handles layout.
    }

    private void updatePaneContent(BaseCollapsiblePane pane, String title, String content, boolean expanded) {
        pane.setTitle(title);
        int lastLen = streamer.getLastDisplayedLength();
        if (content.length() > lastLen) {
            pane.appendContent(content.substring(lastLen));
        } else if (content.length() < lastLen) {
            pane.setContent(content);
        }
        streamer.setLastDisplayedLength(content.length());
        pane.setExpanded(expanded);
    }

    /**
     * Re-renders a tool/thought body as a whole-value replacement (compaction entries):
     * the pane's text is replaced even when the new value grows or starts with the old one.
     */
    void replaceToolContent(ColorTheme theme, boolean expanded, String toolTitle) {
        if (composite) {
            return;
        }
        String displayContent = text.toString();
        String title = toolTitle != null ? toolTitle
                : UIUtils.msg("LBL_ExecutionStepsPlain");
        BaseCollapsiblePane pane = firstPane();
        if (pane != null) {
            pane.setTitle(title);
            pane.setContent(displayContent);
            streamer.setLastDisplayedLength(displayContent.length());
            pane.setExpanded(expanded);
            return;
        }
        handleToolThoughtContent(theme, expanded, toolTitle);
    }

    private void handleNoticeContent(boolean expanded, String toolTitle) {
        String displayContent = text.toString();
        String title = CollapsibleNoticePane.buildHeaderTitle(toolTitle, displayContent);
        if (segments.getComponentCount() > 0) {
            Component first = segments.getComponent(0);
            if (first instanceof CollapsibleNoticePane pane) {
                pane.setTitle(title);
                pane.setContent(displayContent);
                pane.setExpanded(expanded);
                return;
            }
            segments.removeAll();
        }
        CollapsibleNoticePane pane = new CollapsibleNoticePane(title, displayContent, severity, expanded);
        segments.add(pane);
    }

    void updateContent(ColorTheme theme, boolean expanded, String toolTitle) {
        long start = System.nanoTime();
        updateContentInternal(theme, expanded, toolTitle);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        if (elapsedMs > 200) {
            LOG.info("Bubble: updateContent took {0} ms ({1} chars, role {2})",
                    elapsedMs, text.length(), role);
        }
    }

    private void updateContentInternal(ColorTheme theme, boolean expanded, String toolTitle) {
        if ("tool".equals(role) || "thought".equals(role)) {
            handleToolThoughtContent(theme, expanded, toolTitle);
            return;
        }

        if ("notice".equals(role)) {
            handleNoticeContent(expanded, toolTitle);
            return;
        }

        if ("user".equals(role)) {
            int userLen = text.length();
            int userHash = text.hashCode();
            if (userLen == lastRenderedTextLength && userHash == lastRenderedTextHash) {
                return; // no change
            }
            lastRenderedTextLength = userLen;
            lastRenderedTextHash = userHash;
            String userText = imageAttachmentMetadata(text.toString());
            if (segments.getComponentCount() > 0 && segments.getComponent(0) instanceof JTextArea ta) {
                if (!userText.equals(ta.getText())) {
                    ta.setText(userText);
                }
            } else {
                segments.removeAll();
                JTextArea pane = streamer.createWrappingTextArea(theme, userText);
                pane.setBorder(USER_CHAT_TEXT_INSETS);
                // Same size the HTML assistant bubbles get (HtmlContentPreparer):
                // the preference, or its inherited default when unset.
                int chatFontSize = PluginSettings.getChatFontSize();
                int fontSize = chatFontSize > 0 ? chatFontSize : ThemeManager.getFont().getSize() - 2;
                pane.setFont(ThemeManager.getFont().deriveFont((float) fontSize));
                segments.add(pane);
            }
            while (segments.getComponentCount() > 1) {
                segments.remove(segments.getComponentCount() - 1);
            }
            segments.revalidate();
            return;
        }

        // Use StringBuilder directly to avoid one full-text copy. Matcher works on
        // any CharSequence, and the helper methods we delegate to only need the
        // substring when actually needed.
        lastTheme = theme;
        lastExpanded = expanded;
        lastToolTitle = toolTitle;
        int currentLen = text.length();
        int currentHash = text.hashCode();
        if (currentLen == lastRenderedTextLength && currentHash == lastRenderedTextHash) {
            return; // no change
        }
        lastRenderedTextLength = currentLen;
        lastRenderedTextHash = currentHash;
        pendingMathRefresh = false;

        Matcher matcher = CodeFencePattern.matcher(text);

        int currentCompIdx = 0;

        int lastEnd = 0;
        int codeIdx = 0;
        while (matcher.find()) {
            int beforeStart = matcher.start();
            if (beforeStart > lastEnd) {
                String textBefore = text.substring(lastEnd, beforeStart);
                currentCompIdx = addTextAndTableSegments(textBefore, theme, currentCompIdx, false);
            }

            String lang = matcher.group(1);
            String code = matcher.group(2);

            boolean defaultExpanded = false;

            if (codeIdx < codeStates.size()) {
                defaultExpanded = codeStates.get(codeIdx).expanded;
            } else {
                codeStates.add(new CollapsibleState(defaultExpanded));
            }

            updateOrAddCodeSegment(lang, code, defaultExpanded, codeIdx, currentCompIdx++);

            lastEnd = matcher.end();
            codeIdx++;
        }

        if (lastEnd < currentLen) {
            String remaining = text.substring(lastEnd);
            if (!remaining.isEmpty()) {
                currentCompIdx = addTextAndTableSegments(remaining, theme, currentCompIdx, false);
            }
        }

        while (segments.getComponentCount() > currentCompIdx) {
            segments.remove(segments.getComponentCount() - 1);
        }

        segments.revalidate();
    }

    static String imageAttachmentMetadata(String content) {
        Matcher matcher = EmbeddedImageLinkPattern.matcher(content);
        if (!matcher.find()) {
            return content;
        }
        StringBuffer display = new StringBuffer(Math.min(content.length(), 256));
        do {
            String file = matcher.group(4);
            if (file != null) {
                matcher.appendReplacement(display,
                        Matcher.quoteReplacement("[Image: " + fileName(file) + "]"));
                continue;
            }
            String label = matcher.group(1).trim();
            String mimeType = matcher.group(2).toLowerCase(Locale.ROOT);
            String metadata = label.isEmpty() || "@image".equalsIgnoreCase(label)
                    ? mimeType : label + " (" + mimeType + ")";
            matcher.appendReplacement(display, Matcher.quoteReplacement("[Image: " + metadata + "]"));
        } while (matcher.find());
        matcher.appendTail(display);
        return display.toString();
    }

    private static String fileName(String fileUri) {
        int slash = fileUri.lastIndexOf('/');
        String name = slash >= 0 ? fileUri.substring(slash + 1) : fileUri;
        return name.startsWith("file:") ? name.substring("file:".length()) : name;
    }

    private void updateOrAddCodeSegment(String lang, String code, boolean expanded, int codeIdx, int compIdx) {
        if (compIdx < segments.getComponentCount()) {
            Component c = segments.getComponent(compIdx);
            if (c instanceof CollapsibleCodePane pane) {
                pane.updateContent(lang, code);
                pane.setVisible(isNotBlank(code));
                return;
            }
        }

        CollapsibleCodePane codePane = new CollapsibleCodePane(lang, code, expanded);
        codePane.setVisible(isNotBlank(code));
        if (compIdx < segments.getComponentCount()) {
            segments.remove(compIdx);
            segments.add(codePane, compIdx);
        } else {
            segments.add(codePane);
        }
    }

    private void updateOrAddTextSegment(String markdown, ColorTheme theme, int compIdx, boolean incremental) {
        String styledHtml = HtmlContentPreparer.prepareHtml(markdown, theme, role, incremental, fontSizeOverride);
        Color bg = UIUtils.getBubbleBackground(theme, role);

        if (compIdx < segments.getComponentCount()) {
            Component c = segments.getComponent(compIdx);
            if (c instanceof FitEditorPane pane) {
                pane.setOpaque(false);
                pane.setText(styledHtml);
                return;
            }
        }

        FitEditorPane pane = FitEditorPane.createHtmlPane(styledHtml, bg, role, true);
        pane.setBorder(CHAT_TEXT_INSETS);
        if (compIdx < segments.getComponentCount()) {
            segments.remove(compIdx);
            segments.add(pane, compIdx);
        } else {
            segments.add(pane);
        }
    }

    /** Single-threaded worker that parses markdown ahead of the EDT render. */
    private static final RequestProcessor WARM_RP = new RequestProcessor("beanbot-markdown-warm", 1, true);

    /**
     * Parses the markdown of {@code texts} into the HTML cache on a worker, so the EDT render that
     * follows only has to insert the result. Warms exactly the segments {@link #updateContent} will
     * ask for: the code fences are split off first, then each text run is table-detected. A warm
     * failure is harmless — the EDT render simply parses on a cache miss.
     */
    public static CompletableFuture<Void> warmAsync(Collection<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<String> copy = new ArrayList<>(texts);
        return CompletableFuture.runAsync(() -> copy.forEach(BubbleContentRenderer::warm), WARM_RP);
    }

    private static void warm(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        try {
            Matcher matcher = CodeFencePattern.matcher(text);
            int lastEnd = 0;
            while (matcher.find()) {
                if (matcher.start() > lastEnd) {
                    warmTextSegments(text.substring(lastEnd, matcher.start()));
                }
                lastEnd = matcher.end();
            }
            if (lastEnd < text.length()) {
                warmTextSegments(text.substring(lastEnd));
            }
        } catch (RuntimeException ex) {
            LOG.warn("Markdown warm-up failed; the render will parse on the EDT", ex);
        }
    }

    /** Warms the markdown around embedded images; base64 payloads are never parsed. */
    private static void warmTextSegments(String text) {
        Matcher image = EmbeddedImageLinkPattern.matcher(text);
        int lastEnd = 0;
        while (image.find()) {
            if (insideInlineCode(text, image.start())) {
                continue;
            }
            if (image.start() > lastEnd) {
                warmSegments(text.substring(lastEnd, image.start()));
            }
            lastEnd = image.end();
        }
        if (lastEnd < text.length()) {
            warmSegments(text.substring(lastEnd));
        }
    }

    private static void warmSegments(String text) {
        for (TableDetector.Segment seg : TableDetector.detectTables(text, false).segments()) {
            String markdown = seg instanceof TableDetector.TextSegment ts ? ts.text()
                    : ((TableDetector.TableSegment) seg).markdown();
            if (markdown != null && !markdown.isEmpty()) {
                HtmlContentPreparer.htmlFor(markdown);
            }
        }
    }

    /**
     * Renders one text run, splitting embedded base64 images out first so their payload
     * never reaches the markdown parser or the HTML cache.
     */
    private int addTextAndTableSegments(String text, ColorTheme theme, int compIdx, boolean incremental) {
        int currentIdx = compIdx;
        Matcher image = EmbeddedImageLinkPattern.matcher(text);
        int lastEnd = 0;
        while (image.find()) {
            // A data URL inside inline code is an example, not an image.
            if (insideInlineCode(text, image.start())) {
                continue;
            }
            if (image.start() > lastEnd) {
                currentIdx = addTableSegments(mathMarkdown(text.substring(lastEnd, image.start()),
                        theme), theme, currentIdx, incremental);
            }
            currentIdx = updateOrAddImageSegment(image.group(2), image.group(3),
                    image.group(4), currentIdx);
            lastEnd = image.end();
        }
        if (lastEnd < text.length()) {
            currentIdx = addTableSegments(mathMarkdown(text.substring(lastEnd), theme),
                    theme, currentIdx, incremental);
        }
        return currentIdx;
    }

    /**
     * Replaces each formula in a text run with an inline image when it is rendered, so the
     * equation stays inside its paragraph. Pending formulas stay as literal LaTeX and trigger
     * a re-render when ready; without TeX on PATH the text is untouched.
     */
    private String mathMarkdown(String text, ColorTheme theme) {
        if (!LatexMathRenderer.isAvailable()) {
            return text;
        }
        Matcher math = LatexMathPattern.matcher(text);
        StringBuilder out = null;
        int lastEnd = 0;
        while (math.find()) {
            // A formula inside inline code is an example, not math.
            if (insideInlineCode(text, math.start())) {
                continue;
            }
            if (out == null) {
                out = new StringBuilder(text.length() + 64);
            }
            out.append(text, lastEnd, math.start());
            String display = math.group(1);
            out.append(LatexMathRenderer.markup(display != null ? display : math.group(2),
                    display != null, mathFontSize(), theme.assistantForeground(), mathRefresh));
            lastEnd = math.end();
        }
        if (out == null) {
            return text;
        }
        out.append(text, lastEnd, text.length());
        return out.toString();
    }

    /**
     * Font size the math image uses: the same value the HTML wrapper gets, so the Chat Font
     * Size preference applies; the renderer adds the slight upscale.
     */
    private int mathFontSize() {
        if (fontSizeOverride > 0) {
            return fontSizeOverride;
        }
        int pref = PluginSettings.getChatFontSize();
        return pref > 0 ? pref : ThemeManager.getFont().getSize() - 2;
    }

    /** A formula finished rendering: reschedule the coalesced bubble refresh. */
    private void scheduleMathRefresh() {
        mathRefreshTask.schedule();
    }

    /** Runs on the sliding task's processor; the bubble must be touched on the EDT. */
    private void queueMathRefreshOnEdt() {
        SwingUtilities.invokeLater(this::refreshMathOnEdt);
    }

    void refreshMathOnEdt() {
        ColorTheme theme = lastTheme;
        if (theme == null) {
            return;
        }
        if (!segments.isDisplayable()) {
            pendingMathRefresh = true;
            return;
        }
        pendingMathRefresh = false;
        lastRenderedTextHash = 0; // bypass the unchanged-text short circuit
        updateContent(theme, lastExpanded, lastToolTitle);
    }

    /** Replays a completed LaTeX math refresh that arrived while the bubble was detached. */
    void flushPendingMathRefresh() {
        if (pendingMathRefresh) {
            refreshMathOnEdt();
        }
    }

    /**
     * True when {@code index} falls inside a CommonMark inline code span. Fenced blocks are
     * already split off; this protects examples written as {@code `![alt](data:…,AAAA)`}.
     */
    private static boolean insideInlineCode(CharSequence text, int index) {
        int i = 0;
        while (i < index) {
            if (text.charAt(i) != '`') {
                i++;
                continue;
            }
            int open = i;
            while (i < text.length() && text.charAt(i) == '`') {
                i++;
            }
            int ticks = i - open;
            int close = closingBackticks(text, i, ticks);
            if (close < 0) {
                continue; // unmatched run is literal text
            }
            if (index < close) {
                return true;
            }
            i = close + ticks;
        }
        return false;
    }

    /** Start of the next backtick run of exactly {@code ticks}, or -1 when there is none. */
    private static int closingBackticks(CharSequence text, int from, int ticks) {
        int i = from;
        while (i < text.length()) {
            if (text.charAt(i) != '`') {
                i++;
                continue;
            }
            int run = i;
            while (i < text.length() && text.charAt(i) == '`') {
                i++;
            }
            if (i - run == ticks) {
                return run;
            }
        }
        return -1;
    }

    private int addTableSegments(String text, ColorTheme theme, int compIdx, boolean incremental) {
        TableDetector.TableResult result = TableDetector.detectTables(text, incremental);
        int currentIdx = compIdx;

        for (TableDetector.Segment seg : result.segments()) {
            if (seg instanceof TableDetector.TextSegment ts) {
                updateOrAddTextSegment(ts.text(), theme, currentIdx++, false);
            } else if (seg instanceof TableDetector.TableSegment tbl) {
                updateOrAddTableSegment(tbl.markdown(), theme, currentIdx++);
            }
        }

        return currentIdx;
    }

    private int updateOrAddImageSegment(String mimeType, String data, String fileUri, int compIdx) {
        if (compIdx < segments.getComponentCount()
                && segments.getComponent(compIdx) instanceof EmbeddedImagePane pane) {
            boolean same = fileUri != null ? pane.matchesFile(fileUri) : pane.matches(mimeType, data);
            if (same) {
                return compIdx + 1;
            }
        }
        EmbeddedImagePane pane = fileUri != null
                ? new EmbeddedImagePane(fileUri)
                : new EmbeddedImagePane(mimeType, data);
        if (compIdx < segments.getComponentCount()) {
            segments.remove(compIdx);
            segments.add(pane, compIdx);
        } else {
            segments.add(pane);
        }
        return compIdx + 1;
    }

    private void updateOrAddTableSegment(String tableMarkdown, ColorTheme theme, int compIdx) {
        String styledHtml = HtmlContentPreparer.prepareHtml(tableMarkdown, theme, role, false, fontSizeOverride);

        if (compIdx < segments.getComponentCount()) {
            Component c = segments.getComponent(compIdx);
            if (c instanceof RoundedPanel rp && rp.getComponentCount() > 0 && rp.getComponent(0) instanceof FitEditorPane pane) {
                rp.setBaseColor(theme.tableBackground());
                rp.setBorderColor(theme.tableBorder());
                pane.setText(styledHtml);
                return;
            }
        }

        RoundedPanel rp = new RoundedPanel(12);
        rp.setBaseColor(theme.tableBackground());
        rp.setBorderColor(theme.tableBorder());
        rp.setLayout(new BorderLayout());
        rp.setBorder(new EmptyBorder(1, 1, 1, 1));

        FitEditorPane pane = FitEditorPane.createHtmlPane(styledHtml, theme.tableBackground(), role, false);
        pane.setOpaque(false);
        pane.setBorder(new EmptyBorder(8, 8, 8, 8));
        rp.add(pane, BorderLayout.CENTER);

        if (compIdx < segments.getComponentCount()) {
            segments.remove(compIdx);
            segments.add(rp, compIdx);
        } else {
            segments.add(rp);
        }
    }
}
