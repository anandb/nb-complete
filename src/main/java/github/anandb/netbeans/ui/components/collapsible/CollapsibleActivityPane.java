package github.anandb.netbeans.ui.components.collapsible;


import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JTextArea;

import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * A collapsible pane for displaying AI activity (tool calls, thoughts, etc.)
 * using a {@link JTextArea} with word wrapping instead of a complex HTML
 * renderer. Provides reliable text wrapping for streamed tool/thought
 * content in the activity pane.
 * <p>
 * Usage: a single text block via
 * {@link #CollapsibleActivityPane(String, String, boolean)} or
 * {@link #setContent(String)}; combined activity bubbles adopt this pane
 * directly instead of re-rendering it.
 */
// DSL-LEAF: keep imperative, wrap via UI.of(...) — extends BaseCollapsiblePane;
// activity/thought sub-pane (multi-content card layout). Migration target: ActivityPaneSpec.
public class CollapsibleActivityPane extends BaseCollapsiblePane {

    private static final long serialVersionUID = 1L;

    /** Backing store for streamed tool/thought content. Avoids O(n^2) String
     *  concatenation on long streams. Materialized to a String lazily in
     *  {@link #getContentToCopy()}. */
    private final StringBuilder combinedPlainTextBuilder = new StringBuilder();

    public CollapsibleActivityPane(String title, String content, boolean expandedAtStart) {
        this(title, content, ThemeManager.getCurrentTheme().activityAccent(), expandedAtStart);
    }

    protected CollapsibleActivityPane(String title, String content, Color accent, boolean expandedAtStart) {
        this(title, content, accent, expandedAtStart, true);
    }

    protected CollapsibleActivityPane(String title, String content, Color accent,
            boolean expandedAtStart, boolean applyAppearance) {
        super(12, title, accent, expandedAtStart, true);

        String initial = content != null ? content : "";
        combinedPlainTextBuilder.append(initial);
        if (expandedAtStart) {
            ensureTextArea();
        }

        if (applyAppearance) {
            applyActivityAppearance();
        }
        setAlignmentX(Component.LEFT_ALIGNMENT);
    }

    public CollapsibleActivityPane(String title, boolean expandedAtStart) {
        this(title, "", expandedAtStart);
    }

    @Override
    public void setContent(String content) {
        combinedPlainTextBuilder.setLength(0);
        combinedPlainTextBuilder.append(content != null ? content : "");

        if (contentPanel.getComponentCount() > 0
                && contentPanel.getComponent(0) instanceof JTextArea existing) {
            existing.setText(combinedPlainTextBuilder.toString());
            return;
        }
        if (!expanded) {
            return;
        }
        ensureTextArea();
        contentPanel.revalidate();
        contentPanel.repaint();
    }

    @Override
    public void appendContent(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        combinedPlainTextBuilder.append(text);
        if (contentPanel.getComponentCount() > 0
                && contentPanel.getComponent(0) instanceof JTextArea existing) {
            // JTextArea.append already invalidates itself — no need to
            // revalidate/repaint the wrapping panel on every streaming chunk.
            existing.append(text);
            return;
        }
        if (!expanded) {
            return;
        }
        ensureTextArea();
        contentPanel.revalidate();
        contentPanel.repaint();
    }

    @Override
    protected void onToggle(boolean expanded) {
        if (expanded) {
            ensureTextArea();
        }
        super.onToggle(expanded);
    }

    /** Materializes the body JTextArea on demand so collapsed panes pay no text-layout cost. */
    private void ensureTextArea() {
        if (contentPanel.getComponentCount() > 0
                && contentPanel.getComponent(0) instanceof JTextArea) {
            return;
        }
        contentPanel.removeAll();
        JTextArea textArea = createActivityTextArea(combinedPlainTextBuilder.toString());
        contentPanel.add(textArea, BorderLayout.CENTER);
    }

    @Override
    protected void updateAppearance() {
        applyActivityAppearance();
    }

    private void applyActivityAppearance() {
        super.updateBaseAppearance();
        ColorTheme theme = ThemeManager.getCurrentTheme();
        if (expanded) {
            Color accentColor = getAccordionGroup() != null ? theme.base1() : defaultAccent;
            header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 4, 0, 0, accentColor),
                BorderFactory.createEmptyBorder(5, 4, 5, 10)));
        } else {
            header.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 10));
        }
    }

    @Override
    protected Color getHeaderForeground(ColorTheme theme) {
        return expanded ? theme.foreground() : theme.secondary2();
    }

    @Override
    protected Color getDefaultHeaderBackground() {
        return expanded
                ? ThemeManager.getCurrentTheme().base2()
                : ThemeManager.getCurrentTheme().sunkenBackground();
    }

    @Override
    protected Icon getDefaultIcon() {
        return ThemeManager.getIcon("go.svg", 24);
    }

    @Override
    public String getContentToCopy() {
        return combinedPlainTextBuilder.toString();
    }
}
