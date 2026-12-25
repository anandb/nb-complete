package github.anandb.netbeans.ui.components.plan;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import github.anandb.netbeans.model.ModelRecords.PlanEntry;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.FitEditorPane;
import github.anandb.netbeans.ui.rendering.HtmlContentPreparer;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * Live plan slideout docked above the message thread. Takes its height from
 * the thread viewport: hidden when there is no plan, a one-row header when
 * collapsed (showing the next actionable entry plus the done/total count),
 * the full entry list when expanded. Every {@code plan} session update
 * replaces the entries wholesale.
 *
 * <p>Status is rendered with SVG icons ({@code plan-*.svg}, dark variants
 * selected by {@link ThemeManager}) instead of Unicode glyphs, which render
 * as tofu boxes when the active font lacks the code points. The expanded list
 * shows at most {@value #MAX_VISIBLE_ROWS} rows; the rest scroll in the
 * embedded scroll pane.</p>
 *
 * <p>EDT-only: {@link #setEntries} and {@link #clear} must be called on the
 * Event Dispatch Thread (the session-update pipeline marshals via
 * {@code invokeLater} before reaching this panel).</p>
 */
public class PlanPanel extends JPanel {
    private static final Logger LOG = Logger.from(PlanPanel.class);
    private static final long serialVersionUID = 1L;

    /** Cap on the expanded list height in rows; the scrollpane absorbs the rest. */
    private static final int MAX_VISIBLE_ROWS = 8;

    /** Size of the status icons, in pixels. */
    private static final int ICON_SIZE = 12;

    /** Vertical + horizontal padding inside the panel. */
    private static final int PAD = 6;

    /** Trailing padding that keeps the vertical scrollbar off the row text. */
    private static final int SCROLL_INSET_PX = 8;

    /** Vertical gap between rows in the expanded list. */
    static final int ROW_GAP = 6;

    private final JLabel chevron = new JLabel();
    private final JLabel badgeIcon = new JLabel();
    private final EllipsisLabel headerLabel = new EllipsisLabel();
    private final JLabel planCountLabel = new JLabel();
    private final MiniProgressBar progressBar = new MiniProgressBar();
    private final JPanel tabStripPanel = new JPanel();
    private final JScrollPane tabStripScroll;
    private final JPanel rowsPanel = new JPanel();
    private final JScrollPane rowsScroll;

    /** Height the expanded list shows; {@code <= 0} while no plan has pinned one. */
    private int pinnedListHeight;
    private final JButton closeButton;

    /** Current entries, kept so expanding/collapsing re-renders from them. */
    private List<PlanEntry> entries = List.of();
    private static final String TAB_PLAN_KEY = "planKey";
    private static final String LEGACY_PLAN_KEY = "\u0000legacy";
    private static final int MAX_TAB_LABEL_CHARS = 24;
    private final Map<String, PlanState> plans = new LinkedHashMap<>();
    private String visiblePlanKey;
    private String renderedPlanKey;
    private boolean userSelectedPlan;
    private boolean replaying;
    private String visibleMarkdownContent;
    private String visibleMarkdownPath;
    private long planOrder;

    /**
     * Plans the user closed, keyed by session id. The value is the step signature
     * (contents and priorities, not statuses), so a reload replay or a status-only
     * update stays hidden while a genuinely new plan reopens the slideout.
     */
    private final Map<String, String> dismissedPlans = new HashMap<>();
    private String sessionId;
    private boolean expanded;

    public PlanPanel() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(true);
        setVisible(false);

        JPanel header = new JPanel();
        header.setOpaque(false);
        // BorderLayout lets the label take exactly the remaining width: its text
        // can then ellipsize without ever pushing the (n/n) bar out of the header.
        header.setLayout(new BorderLayout(4, 0));
        MouseAdapter toggle = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                expanded = !expanded;
                renderVisiblePlan();
            }
        };
        header.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        headerLabel.setOpaque(false);
        badgeIcon.setOpaque(false);
        planCountLabel.setOpaque(false);
        planCountLabel.setVisible(false);
        progressBar.setVisible(false);
        JPanel prependSlot = new JPanel();
        prependSlot.setOpaque(false);
        prependSlot.setLayout(new BoxLayout(prependSlot, BoxLayout.X_AXIS));
        prependSlot.add(chevron);
        prependSlot.add(Box.createHorizontalStrut(4));
        prependSlot.add(badgeIcon);
        header.add(prependSlot, BorderLayout.WEST);
        header.add(headerLabel, BorderLayout.CENTER);
        JPanel barSlot = new JPanel();
        barSlot.setOpaque(false);
        barSlot.setLayout(new BoxLayout(barSlot, BoxLayout.X_AXIS));
        barSlot.add(Box.createHorizontalStrut(6));
        barSlot.add(planCountLabel);
        barSlot.add(Box.createHorizontalStrut(6));
        barSlot.add(progressBar);
        header.add(barSlot, BorderLayout.EAST);
        add(header);
        // Mouse events go to the deepest component under the cursor, so the
        // header panel's own listener never sees clicks on its children
        // (label, icons, progress bar). Attach the same toggle to all of them;
        // containers are traversed recursively.
        wireToggleRecursively(header, toggle);

        // Added after the toggle wiring so a click on the close button hides the
        // slideout instead of also expanding/collapsing it.
        closeButton = UIUtils.createToolbarButton("plan-close.svg", ICON_SIZE,
                UIUtils.msg("TT_HidePlan"), e -> hidePlan());
        UIUtils.flattenButton(closeButton);
        closeButton.getAccessibleContext().setAccessibleName(
                UIUtils.msg("ACSN_HidePlan"));
        barSlot.add(Box.createHorizontalStrut(2));
        barSlot.add(closeButton);

        tabStripPanel.setOpaque(true);
        tabStripPanel.setLayout(new BoxLayout(tabStripPanel, BoxLayout.X_AXIS));
        tabStripScroll = new JScrollPane(tabStripPanel);
        tabStripScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        tabStripScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_NEVER);
        tabStripScroll.setBorder(BorderFactory.createEmptyBorder());

        rowsPanel.setOpaque(false);
        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        // leading inset: visible gap between the panel's left edge and the row text/icons;
        // trailing inset: the vertical scrollbar rides on empty space, not on glyph ink
        rowsPanel.setBorder(BorderFactory.createEmptyBorder(0, PAD, 0, SCROLL_INSET_PX));
        rowsScroll = new JScrollPane(rowsPanel) {
            // Only the height is pinned. Pinning both through setPreferredSize() makes
            // getPreferredSize() return that value forever, so the width would be read
            // back as whatever the first plan update measured.
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                if (pinnedListHeight > 0) {
                    int tabHeight = getColumnHeader() != null && getColumnHeader().getView() != null
                            ? getColumnHeader().getPreferredSize().height : 0;
                    size.height = pinnedListHeight + tabHeight;
                }
                return size;
            }
        };
        rowsScroll.setBorder(BorderFactory.createEmptyBorder());
        rowsScroll.setOpaque(false);
        rowsScroll.getVerticalScrollBar().setUnitIncrement(12);
        add(rowsScroll);
    }

    /**
     * Replaces the panel content with the given, priority-sorted entries.
     * An empty list hides the slideout. Never call revalidate() from inside a
     * sizing method — this runs from the session-update pipeline.
     */
    public void setEntries(List<PlanEntry> entries) {
        setEntries(null, entries);
    }

    /**
     * As above, with the session the plan belongs to. A plan the user closed for
     * this session stays hidden when {@code session/load} replays the same steps;
     * a changed plan (different steps or priorities) reopens the slideout.
     */
    public void setEntries(String sessionId, List<PlanEntry> entries) {
        setPlanItems(sessionId, LEGACY_PLAN_KEY, entries);
    }

    /**
     * Marks whether incoming updates belong to a session reload replay. During replay,
     * {@link #removePlan} deletes plans outright; when replay finishes, any cancelled
     * plans are pruned so reloaded sessions never show cancelled plans.
     */
    public void setReplaying(boolean replaying) {
        this.replaying = replaying;
        if (!replaying) {
            boolean removedAny = plans.values().removeIf(PlanState::isCancelled);
            if (visiblePlanKey != null && !plans.containsKey(visiblePlanKey)) {
                userSelectedPlan = false;
                visiblePlanKey = bestPlanKey();
                removedAny = true;
            } else if (visiblePlanKey != null && !userSelectedPlan) {
                PlanState current = plans.get(visiblePlanKey);
                if (current != null && !current.isInProgress()) {
                    String active = latestInProgressKey(null);
                    if (active != null && !active.equals(visiblePlanKey)) {
                        visiblePlanKey = active;
                        removedAny = true;
                    } else if (active == null) {
                        // No plan is in progress (e.g. a replay of completed
                        // plans): show the latest one, not the first replayed.
                        String latest = latestNonCancelledKey(null);
                        if (latest != null && !latest.equals(visiblePlanKey)) {
                            visiblePlanKey = latest;
                            removedAny = true;
                        }
                    }
                }
            }
            if (removedAny) {
                renderVisiblePlan();
            }
        }
    }

    /** Replaces the keyed items plan for {@code planId} (ACP plan_update type items). */
    public void setPlanItems(String sessionId, String planId, List<PlanEntry> entries) {
        beginUpdate(sessionId);
        String key = planKey(planId);
        List<PlanEntry> copy = entries == null ? List.of() : List.copyOf(entries);
        if (copy.isEmpty()) {
            plans.remove(key);
            if (key.equals(visiblePlanKey)) {
                userSelectedPlan = false;
                visiblePlanKey = bestPlanKey();
            }
            renderVisiblePlan();
            return;
        }
        PlanState updated = PlanState.items(key, copy, ++planOrder);
        plans.put(key, updated);
        selectVisiblePlanAfterUpdate(key, updated);
        renderVisiblePlan();
    }

    /** Replaces the keyed markdown plan for {@code planId} (ACP plan_update type markdown). */
    public void setPlanMarkdown(String sessionId, String planId, String content, String path) {
        beginUpdate(sessionId);
        String key = planKey(planId);
        String text = content == null ? "" : content;
        if (text.trim().isEmpty()) {
            plans.remove(key);
            if (key.equals(visiblePlanKey)) {
                userSelectedPlan = false;
                visiblePlanKey = bestPlanKey();
            }
            renderVisiblePlan();
            return;
        }
        PlanState updated = PlanState.markdown(key, text, path, ++planOrder);
        plans.put(key, updated);
        selectVisiblePlanAfterUpdate(key, updated);
        renderVisiblePlan();
    }

    /**
     * Marks a live plan as cancelled (so the user sees that it was cancelled), or removes it
     * outright while replaying a reloaded session. Unknown ids are ignored.
     */
    public void removePlan(String planId) {
        String key = planKey(planId);
        PlanState existing = plans.get(key);
        if (existing == null) {
            return;
        }
        if (replaying) {
            plans.remove(key);
            if (key.equals(visiblePlanKey)) {
                userSelectedPlan = false;
                visiblePlanKey = bestPlanKey();
            }
            renderVisiblePlan();
            return;
        }
        plans.put(key, existing.markCancelled(++planOrder));
        if (key.equals(visiblePlanKey)) {
            String replacement = latestInProgressKey(key);
            if (replacement == null) {
                replacement = latestNonCancelledKey(key);
            }
            if (replacement != null) {
                visiblePlanKey = replacement;
                userSelectedPlan = false;
            }
        }
        renderVisiblePlan();
    }

    /** Switches the visible plan to the given keyed plan (used by the plan tab strip). */
    void selectPlan(String key) {
        if (key == null || !plans.containsKey(key)) {
            return;
        }
        visiblePlanKey = key;
        userSelectedPlan = true;
        expanded = true;
        renderVisiblePlan();
    }

    private void selectVisiblePlanAfterUpdate(String key, PlanState updated) {
        if (visiblePlanKey == null || !plans.containsKey(visiblePlanKey)) {
            visiblePlanKey = key;
            userSelectedPlan = false;
            return;
        }
        if (userSelectedPlan) {
            return;
        }
        if (visiblePlanKey.equals(key)) {
            if (!updated.isInProgress()) {
                String otherActive = latestInProgressKey(key);
                if (otherActive != null) {
                    visiblePlanKey = otherActive;
                }
            }
            return;
        }
        PlanState current = plans.get(visiblePlanKey);
        if (current != null && current.isInProgress()) {
            // Both plans are in progress (or current is still active): stay on the current one.
            return;
        }
        if (updated.isInProgress() || (current != null && current.isCancelled() && !updated.isCancelled())) {
            visiblePlanKey = key;
        }
    }

    private void beginUpdate(String newSessionId) {
        if (this.sessionId != null && newSessionId != null
                && !this.sessionId.equals(newSessionId)) {
            plans.clear();
            visiblePlanKey = null;
            renderedPlanKey = null;
            userSelectedPlan = false;
        }
        this.sessionId = newSessionId;
    }

    private static String planKey(String planId) {
        return planId == null ? "" : planId;
    }

    private String bestPlanKey() {
        String active = latestInProgressKey(null);
        if (active != null) {
            return active;
        }
        String nonCancelled = latestNonCancelledKey(null);
        if (nonCancelled != null) {
            return nonCancelled;
        }
        return latestPlanKey(null);
    }

    private String latestInProgressKey(String excludeKey) {
        PlanState best = null;
        String bestKey = null;
        for (Map.Entry<String, PlanState> entry : plans.entrySet()) {
            if (entry.getKey().equals(excludeKey)) {
                continue;
            }
            PlanState state = entry.getValue();
            if (state.isInProgress() && (best == null || state.order > best.order)) {
                best = state;
                bestKey = entry.getKey();
            }
        }
        return bestKey;
    }

    private String latestNonCancelledKey(String excludeKey) {
        PlanState best = null;
        String bestKey = null;
        for (Map.Entry<String, PlanState> entry : plans.entrySet()) {
            if (entry.getKey().equals(excludeKey)) {
                continue;
            }
            PlanState state = entry.getValue();
            if (!state.isCancelled() && (best == null || state.order > best.order)) {
                best = state;
                bestKey = entry.getKey();
            }
        }
        return bestKey;
    }

    private String latestPlanKey(String excludeKey) {
        PlanState latest = null;
        String latestKey = null;
        for (Map.Entry<String, PlanState> entry : plans.entrySet()) {
            if (entry.getKey().equals(excludeKey)) {
                continue;
            }
            PlanState state = entry.getValue();
            if (latest == null || state.order > latest.order) {
                latest = state;
                latestKey = entry.getKey();
            }
        }
        return latestKey;
    }

    private void renderVisiblePlan() {
        PlanState plan = visiblePlanKey == null ? null : plans.get(visiblePlanKey);
        if (plan == null) {
            entries = List.of();
            visibleMarkdownContent = null;
            visibleMarkdownPath = null;
            renderedPlanKey = null;
            expanded = false;
            planCountLabel.setVisible(false);
            rowsScroll.setColumnHeaderView(null);
            rowsPanel.removeAll();
            rowsScroll.setVisible(false);
            setVisible(false);
            revalidate();
            repaint();
            return;
        }
        boolean samePlan = plan.key.equals(renderedPlanKey);
        List<PlanEntry> previous = samePlan ? entries : List.of();
        boolean dismissed = sessionId != null && plan.signature.equals(dismissedPlans.get(sessionId));
        if (!dismissed && sessionId != null) {
            dismissedPlans.remove(sessionId);
        }
        boolean previousAllCompleted = !previous.isEmpty()
                && previous.stream().allMatch(PlanPanel::isCompleted);
        boolean cancelled = plan.isCancelled();
        int done = 0;
        int activeIndex = -1;
        if (plan.markdown) {
            entries = List.of();
            if (cancelled) {
                if (!userSelectedPlan) {
                    expanded = false;
                }
            } else if (!samePlan) {
                expanded = true;
            }
            visibleMarkdownContent = plan.markdownContent;
            visibleMarkdownPath = plan.path;
        } else {
            entries = plan.entries;
            visibleMarkdownContent = null;
            visibleMarkdownPath = null;
            for (int i = 0; i < entries.size(); i++) {
                PlanEntry entry = entries.get(i);
                if (isCompleted(entry)) {
                    done++;
                } else if (!isCancelledEntry(entry) && activeIndex < 0) {
                    activeIndex = i;
                }
            }
            if (cancelled) {
                if (!userSelectedPlan) {
                    expanded = false;
                }
            } else if (activeIndex < 0) {
                if (!userSelectedPlan && (previous.isEmpty() || !previousAllCompleted)) {
                    expanded = false;
                }
            } else if (previous.isEmpty() || entries.size() > previous.size()) {
                expanded = true;
            }
        }
        renderedPlanKey = plan.key;
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color headerBg = theme.tableHeaderBackground();
        setBackground(headerBg);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, theme.tableBorder()),
                BorderFactory.createEmptyBorder(PAD, PAD + 4, PAD, PAD)));

        Font baseFont = ThemeManager.getFont();
        Font font = baseFont;
        chevron.setFont(font);
        headerLabel.setFont(font);
        updatePlanCountAndTabs(plan, font, theme);

        rowsPanel.removeAll();
        if (plan.markdown) {
            renderMarkdownPlan(plan, theme);
        } else {
            int rowCount = entries.size();
            for (int i = 0; i < rowCount; i++) {
                rowsPanel.add(buildRow(entries.get(i), !cancelled && i == activeIndex, font, theme));
                if (i < rowCount - 1) {
                    rowsPanel.add(Box.createVerticalStrut(ROW_GAP));
                }
            }
        }
        int tabHeaderHeight = rowsScroll.getColumnHeader() != null && rowsScroll.getColumnHeader().getView() != null
                ? rowsScroll.getColumnHeader().getPreferredSize().height : 0;
        if (plan.markdown) {
            String title = planTitle(plan.markdownContent);
            if (cancelled) {
                title = title + " (" + UIUtils.msg("LBL_PlanCancelledShort") + ")";
            }
            if (expanded) {
                setChevron("plan-chevron-down.svg", "v");
                badgeIcon.setIcon(cancelled ? ThemeManager.getIcon("plan-failed.svg", ICON_SIZE) : null);
                headerLabel.setFullText(title);
                rowsScroll.setVisible(true);
                pinnedListHeight = 0;
                rowsScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
            } else {
                setChevron("plan-chevron-right.svg", ">");
                badgeIcon.setIcon(cancelled ? ThemeManager.getIcon("plan-failed.svg", ICON_SIZE) : null);
                headerLabel.setFullText(title);
                rowsScroll.setVisible(false);
            }
            progressBar.setVisible(false);
        } else {
            int total = entries.size();
            String count = " (" + done + "/" + total + ")";
            if (expanded) {
                setChevron("plan-chevron-down.svg", "v");
                badgeIcon.setIcon(cancelled ? ThemeManager.getIcon("plan-failed.svg", ICON_SIZE) : null);
                headerLabel.setFullText((cancelled ? UIUtils.msg("LBL_PlanCancelled") : UIUtils.msg("LBL_Plan")) + count);
                rowsScroll.setVisible(true);
                // Size the viewport from the rows themselves, never from the scrollpane's
                // own preferred size: that would freeze the slideout at the height of the
                // first (often single-step) plan update. Inter-row struts count too.
                int rowHeight = rowsPanel.getComponent(0).getPreferredSize().height;
                int visibleRows = Math.min(entries.size(), MAX_VISIBLE_ROWS);
                int listHeight = rowHeight * visibleRows + ROW_GAP * Math.max(0, visibleRows - 1);
                pinnedListHeight = listHeight;
                rowsScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, listHeight + tabHeaderHeight));
            } else {
                setChevron("plan-chevron-right.svg", ">");
                if (cancelled) {
                    badgeIcon.setIcon(ThemeManager.getIcon("plan-failed.svg", ICON_SIZE));
                    headerLabel.setFullText(UIUtils.msg("LBL_PlanCancelled") + count);
                } else if (activeIndex >= 0) {
                    PlanEntry active = entries.get(activeIndex);
                    badgeIcon.setIcon(statusIcon(active));
                    headerLabel.setFullText(active.content() + count);
                } else {
                    badgeIcon.setIcon(null);
                    headerLabel.setFullText(
                            UIUtils.msg("LBL_PlanCompleted") + count);
                }
                rowsScroll.setVisible(false);
            }
            if (cancelled) {
                progressBar.setVisible(false);
            } else {
                progressBar.setFraction(done, total, theme.accent(), theme.tableBorder());
                progressBar.getAccessibleContext().setAccessibleName(
                        UIUtils.msg("ACSN_PlanProgress", done, total));
            }
        }
        headerLabel.setForeground(cancelled ? theme.mutedForeground() : theme.foreground());
        chevron.setForeground(theme.mutedForeground());
        setVisible(!dismissed);
        revalidate();
        repaint();
        LOG.fine("Plan slideout updated: {0} entries, markdown={1}, cancelled={2}, plans={3}, dismissed={4}",
                new Object[]{entries.size(), plan.markdown, cancelled, plans.size(), dismissed});
    }

    private void updatePlanCountAndTabs(PlanState activePlan, Font baseFont, ColorTheme theme) {
        if (plans.size() <= 1) {
            planCountLabel.setVisible(false);
            rowsScroll.setColumnHeaderView(null);
            return;
        }
        int position = 1;
        int idx = 1;
        for (String key : plans.keySet()) {
            if (key.equals(activePlan.key)) {
                position = idx;
                break;
            }
            idx++;
        }
        if (expanded) {
            planCountLabel.setVisible(false);
            buildTabStrip(activePlan.key, baseFont, theme);
            rowsScroll.setColumnHeaderView(tabStripScroll);
        } else {
            planCountLabel.setFont(baseFont.deriveFont(Font.PLAIN, Math.max(10f, baseFont.getSize() - 1f)));
            planCountLabel.setForeground(theme.mutedForeground());
            planCountLabel.setText(position + "/" + plans.size());
            planCountLabel.setToolTipText(UIUtils.msg("TT_PlanCount", position, plans.size()));
            planCountLabel.setVisible(true);
            rowsScroll.setColumnHeaderView(null);
        }
    }

    private void buildTabStrip(String selectedKey, Font baseFont, ColorTheme theme) {
        Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        String focusedPlanKey = focusedTabPlanKey(focusOwner, tabStripPanel);
        tabStripPanel.removeAll();
        tabStripPanel.setBackground(theme.tableHeaderBackground());
        tabStripPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, theme.tableBorder()),
                BorderFactory.createEmptyBorder(3, PAD, 4, PAD)));
        Font tabFont = baseFont.deriveFont(Font.PLAIN, Math.max(10f, baseFont.getSize() - 1f));
        int index = 0;
        for (PlanState state : plans.values()) {
            index++;
            boolean selected = state.key.equals(selectedKey);
            JButton tab = buildPlanTabButton(state, index, selected, tabFont, theme);
            if (index > 1) {
                tabStripPanel.add(Box.createHorizontalStrut(4));
            }
            tabStripPanel.add(tab);
        }
        tabStripPanel.add(Box.createHorizontalGlue());
        tabStripPanel.revalidate();
        if (focusedPlanKey != null) {
            for (Component child : tabStripPanel.getComponents()) {
                if (child instanceof JButton tab && focusedPlanKey.equals(tab.getClientProperty(TAB_PLAN_KEY))) {
                    tab.requestFocusInWindow();
                    break;
                }
            }
        }
    }

    /** Plan key of the tab holding keyboard focus, or null when focus is elsewhere. */
    static String focusedTabPlanKey(Component owner, JPanel tabStripPanel) {
        for (Component c = owner; c != null && c != tabStripPanel; c = c.getParent()) {
            if (c.getParent() == tabStripPanel && c instanceof JComponent jc) {
                Object key = jc.getClientProperty(TAB_PLAN_KEY);
                return key instanceof String s ? s : null;
            }
        }
        return null;
    }

    private JButton buildPlanTabButton(PlanState state, int index, boolean selected,
                                       Font tabFont, ColorTheme theme) {
        String fullLabel = state.displayLabel(index);
        String shortLabel = abbreviateTabLabel(fullLabel);
        String text = state.markdown ? shortLabel
                : shortLabel + " (" + state.completedCount() + "/" + state.entries.size() + ")";
        JButton tab = new JButton(text);
        tab.putClientProperty(TAB_PLAN_KEY, state.key);
        UIUtils.flattenButton(tab);
        tab.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        tab.setIconTextGap(4);
        boolean cancelled = state.isCancelled();
        if (cancelled) {
            tab.setIcon(ThemeManager.getIcon("plan-failed.svg", ICON_SIZE));
            Font base = selected ? tabFont.deriveFont(Font.BOLD) : tabFont;
            tab.setFont(base.deriveFont(Collections.<TextAttribute, Boolean>singletonMap(
                    TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON)));
            tab.setForeground(theme.mutedForeground());
        } else {
            String iconName = state.isCompleted() ? "plan-done.svg" : "plan-active.svg";
            tab.setIcon(ThemeManager.getIcon(iconName, ICON_SIZE));
            tab.setFont(selected ? tabFont.deriveFont(Font.BOLD) : tabFont);
            tab.setForeground(selected ? theme.foreground() : theme.mutedForeground());
        }
        if (selected) {
            tab.setOpaque(true);
            tab.setContentAreaFilled(true);
            tab.setBackground(theme.sunkenBackground());
            tab.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(theme.tableBorder(), 1),
                    BorderFactory.createEmptyBorder(2, 6, 2, 6)));
        } else {
            tab.setOpaque(false);
            tab.setBorder(BorderFactory.createEmptyBorder(3, 7, 3, 7));
        }
        String tooltip = fullLabel;
        if (cancelled) {
            tooltip = tooltip + " (" + UIUtils.msg("LBL_PlanCancelledShort") + ")";
        } else if (!state.markdown) {
            tooltip = tooltip + " (" + state.completedCount() + "/" + state.entries.size() + ")";
        }
        if (state.path != null && !state.path.isBlank()) {
            tooltip = tooltip + " — " + state.path;
        }
        tab.setToolTipText(tooltip);
        tab.addActionListener(e -> selectPlan(state.key));
        return tab;
    }

    private static String abbreviateTabLabel(String label) {
        if (label == null || label.length() <= MAX_TAB_LABEL_CHARS) {
            return label == null ? "" : label;
        }
        return label.substring(0, MAX_TAB_LABEL_CHARS - 1) + "\u2026";
    }

    private void renderMarkdownPlan(PlanState plan, ColorTheme theme) {
        String html = HtmlContentPreparer.prepareHtml(plan.markdownContent, theme, "assistant", false);
        FitEditorPane pane = FitEditorPane.createHtmlPane(html, theme.sunkenBackground(), "assistant", false);
        pane.setBorder(BorderFactory.createEmptyBorder(4, PAD, 4, SCROLL_INSET_PX));
        if (plan.path != null && !plan.path.isBlank()) {
            pane.setToolTipText(plan.path);
        }
        rowsPanel.add(pane);
    }

    private static String markdownHeading(String markdown) {
        if (markdown != null) {
            for (String line : markdown.lines().toList()) {
                String trimmed = line.stripLeading();
                int level = 0;
                while (level < trimmed.length() && trimmed.charAt(level) == '#') {
                    level++;
                }
                if (level >= 1 && level <= 6 && level < trimmed.length()
                        && Character.isWhitespace(trimmed.charAt(level))) {
                    String heading = trimmed.substring(level).trim();
                    if (!heading.isEmpty()) {
                        return heading;
                    }
                }
            }
        }
        return null;
    }

    private static String planTitle(String markdown) {
        String title = UIUtils.msg("LBL_Plan");
        String heading = markdownHeading(markdown);
        return heading != null ? title + ": " + heading : title;
    }

    private static String pathBasename(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String base = slash >= 0 ? path.substring(slash + 1) : path;
        return base.isBlank() ? null : base;
    }

    private static final class PlanState {
        final String key;
        final boolean markdown;
        final boolean cancelled;
        final List<PlanEntry> entries;
        final String markdownContent;
        final String path;
        final String signature;
        final long order;

        private PlanState(String key, boolean markdown, boolean cancelled, List<PlanEntry> entries,
                String markdownContent, String path, String signature, long order) {
            this.key = key;
            this.markdown = markdown;
            this.cancelled = cancelled;
            this.entries = entries;
            this.markdownContent = markdownContent;
            this.path = path;
            this.signature = signature;
            this.order = order;
        }

        static PlanState items(String key, List<PlanEntry> entries, long order) {
            String steps = planSignature(entries);
            String signature = key.equals(LEGACY_PLAN_KEY) ? steps : key + "\u0003" + steps;
            return new PlanState(key, false, false, List.copyOf(entries), null, null, signature, order);
        }

        static PlanState markdown(String key, String content, String path, long order) {
            String signature = key + "\u0003md:" + content + "\u0001" + (path == null ? "" : path);
            return new PlanState(key, true, false, List.of(), content, path, signature, order);
        }

        PlanState markCancelled(long newOrder) {
            return new PlanState(key, markdown, true, entries, markdownContent, path, signature, newOrder);
        }

        boolean isCancelled() {
            return cancelled || (!markdown && !entries.isEmpty()
                    && entries.stream().allMatch(PlanPanel::isCancelledEntry));
        }

        boolean isCompleted() {
            if (isCancelled() || markdown || entries.isEmpty()) {
                return false;
            }
            for (PlanEntry entry : entries) {
                if (!PlanPanel.isCompleted(entry) && !isCancelledEntry(entry)) {
                    return false;
                }
            }
            return true;
        }

        boolean isInProgress() {
            return !isCancelled() && !isCompleted();
        }

        int completedCount() {
            int done = 0;
            for (PlanEntry entry : entries) {
                if (PlanPanel.isCompleted(entry)) {
                    done++;
                }
            }
            return done;
        }

        String displayLabel(int fallbackIndex) {
            if (markdown) {
                String heading = markdownHeading(markdownContent);
                if (heading != null) {
                    return heading;
                }
                String base = pathBasename(path);
                if (base != null) {
                    return base;
                }
            }
            if (key != null && !key.isBlank() && !LEGACY_PLAN_KEY.equals(key)) {
                return key;
            }
            return UIUtils.msg("LBL_Plan") + " " + fallbackIndex;
        }
    }

    /**
     * Attaches the header's toggle mouse listener to every component in the
     * given container hierarchy (see the constructor call site for why).
     */
    private static void wireToggleRecursively(Component root, MouseAdapter toggle) {
        root.addMouseListener(toggle);
        if (root instanceof Container container) {
            for (int i = 0; i < container.getComponentCount(); i++) {
                wireToggleRecursively(container.getComponent(i), toggle);
            }
        }
    }

    /** Hides the slideout entirely and forgets all plans (dismissals stay remembered). */
    public void clear() {
        plans.clear();
        visiblePlanKey = null;
        renderedPlanKey = null;
        userSelectedPlan = false;
        replaying = false;
        entries = List.of();
        visibleMarkdownContent = null;
        visibleMarkdownPath = null;
        expanded = false;
        planCountLabel.setVisible(false);
        rowsScroll.setColumnHeaderView(null);
        rowsPanel.removeAll();
        rowsScroll.setVisible(false);
        setVisible(false);
        revalidate();
        repaint();
    }

    /**
     * Hides the slideout until the visible plan changes. The dismissal is remembered for the
     * current session and its step signature, so a {@code session/load} replay or a
     * status-only update does not reopen it. Entries are kept.
     */
    void hidePlan() {
        PlanState plan = visiblePlanKey == null ? null : plans.get(visiblePlanKey);
        if (sessionId != null && plan != null) {
            dismissedPlans.put(sessionId, plan.signature);
        }
        setVisible(false);
        revalidate();
        repaint();
        LOG.fine("Plan slideout hidden by the user");
    }

    /** Step identity of a plan: contents and priorities, ignoring status changes. */
    private static String planSignature(List<PlanEntry> entries) {
        StringBuilder signature = new StringBuilder(entries.size() * 32);
        for (PlanEntry entry : entries) {
            signature.append(entry.priority()).append('\u0001')
                    .append(entry.content()).append('\u0002');
        }
        return signature.toString();
    }

    /**
     * One plan row: status icon + text. Completed rows mute; the active row
     * (the first unfinished one) takes the theme foreground at bold weight so
     * the eye lands on what the harness is working on right now — accent blue
     * read as a selection state rather than emphasis, and plain text keeps the
     * same contrast in both light and dark themes.
     */
    private JPanel buildRow(PlanEntry entry, boolean active, Font font, ColorTheme theme) {
        EllipsisLabel label = new EllipsisLabel();
        label.setIcon(statusIcon(entry));
        label.setFullText(entry.content());
        label.setHorizontalAlignment(JLabel.LEFT);
        if (active) {
            label.setFont(font.deriveFont(Font.BOLD));
            label.setForeground(theme.foreground());
        } else if (isCompleted(entry) || isCancelledEntry(entry)) {
            // strike-through + muted colour: instantly reads as done/cancelled without HTML
            label.setFont(font.deriveFont(Collections.<TextAttribute, Boolean>singletonMap(
                    TextAttribute.STRIKETHROUGH, TextAttribute.STRIKETHROUGH_ON)));
            label.setForeground(theme.mutedForeground());
        } else {
            label.setFont(font);
            label.setForeground(theme.foreground());
        }
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        // CENTER stretches the label to the row width; the label's preferred width is
        // zero, so a long entry cannot widen the row (or the scrollpane) either.
        row.add(label, BorderLayout.CENTER);
        return row;
    }

    /**
     * Draws the expand/collapse chevron as an SVG icon so it cannot turn into
     * a tofu box when the active font lacks the glyph; falls back to the old
     * Unicode character if the icon cannot be loaded.
     */
    private void setChevron(String iconName, String fallbackGlyph) {
        Icon icon = ThemeManager.getIcon(iconName, ICON_SIZE);
        if (icon != null) {
            chevron.setIcon(icon);
            chevron.setText(null);
        } else {
            chevron.setIcon(null);
            chevron.setText(fallbackGlyph);
        }
    }

    private static Icon statusIcon(PlanEntry entry) {
        String status = entry.status() == null ? "" : entry.status().toLowerCase(Locale.ROOT);
        String name = switch (status) {
            case "completed", "done" -> "plan-done.svg";
            case "in_progress", "in-progress", "inprogress", "active" -> "plan-active.svg";
            case "cancelled", "canceled", "failed" -> "plan-failed.svg";
            default -> "plan-open.svg";
        };
        return ThemeManager.getIcon(name, ICON_SIZE);
    }

    private static boolean isCompleted(PlanEntry entry) {
        String status = entry.status() == null ? "" : entry.status().toLowerCase(Locale.ROOT);
        return "completed".equals(status) || "done".equals(status);
    }

    private static boolean isCancelledEntry(PlanEntry entry) {
        String status = entry.status() == null ? "" : entry.status().toLowerCase(Locale.ROOT);
        return "cancelled".equals(status) || "canceled".equals(status);
    }

    /** Test hook: number of plans currently held for the active session. */
    int planCount() {
        return plans.size();
    }

    /** Test hook: key of the currently displayed plan, or null when empty. */
    String visiblePlanId() {
        return visiblePlanKey;
    }

    /**
     * Single-line label that ellipsizes its text to the laid-out width instead of
     * clipping mid-glyph. The full entry stays the model text, so {@link #getText()},
     * the tooltip and accessibility always report it; the clipped rendering is a
     * paint-time decision only. The preferred width is deliberately zero: the parent
     * layout (BorderLayout CENTER) owns the width, so one long entry can neither widen
     * the slideout nor force a horizontal scrollbar, and widening the panel restores
     * the full title without any plan update.
     */
    private static final class EllipsisLabel extends JLabel {
        private static final long serialVersionUID = 1L;

        private EllipsisLabel() {
            setOpaque(false);
        }

        void setFullText(String text) {
            String full = text == null ? "" : text;
            setToolTipText(full.isEmpty() ? null : full);
            super.setText(full);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            size.width = 0;
            return size;
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Insets insets = getInsets();
            Rectangle view = new Rectangle(
                    insets.left, insets.top,
                    Math.max(0, getWidth() - insets.left - insets.right),
                    Math.max(0, getHeight() - insets.top - insets.bottom));
            Rectangle iconRect = new Rectangle();
            Rectangle textRect = new Rectangle();
            // Computes the clipped text exactly as JLabel's own layout would, without
            // writing it back to the model (setText here would revalidate during paint).
            String displayed = SwingUtilities.layoutCompoundLabel(this,
                    getFontMetrics(getFont()), getText(), getIcon(),
                    getVerticalAlignment(), getHorizontalAlignment(),
                    getVerticalTextPosition(), getHorizontalTextPosition(),
                    view, iconRect, textRect, getIconTextGap());
            Icon icon = getIcon();
            if (icon != null) {
                icon.paintIcon(this, g, iconRect.x, iconRect.y);
            }
            if (displayed.isEmpty()) {
                return;
            }
            UIUtils.paintWith(g, g2 -> {
                g2.setFont(getFont());
                g2.setColor(getForeground());
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.drawString(displayed, textRect.x, textRect.y + g2.getFontMetrics().getAscent());
            });
        }
    }

    /** Thin rounded bar showing done/total progress, drawn in the theme's colors. */
    private static final class MiniProgressBar extends JPanel {
        private static final long serialVersionUID = 1L;
        private static final int BAR_WIDTH = 64;
        private static final int BAR_HEIGHT = 4;
        private double fraction;
        private Color fill;
        private Color track;

        MiniProgressBar() {
            setOpaque(false);
        }

        /** Updates the fraction and colors from the current theme snapshot. */
        void setFraction(int done, int total, Color fill, Color track) {
            this.fraction = total > 0 ? (double) done / total : 0.0;
            this.fill = fill;
            this.track = track;
            setVisible(true);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            UIUtils.paintAntialiased(g, g2 -> {
                int w = getWidth();
                int h = getHeight();
                g2.setColor(track != null ? track : getBackground());
                g2.fillRoundRect(0, (h - BAR_HEIGHT) / 2, w, BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
                int filled = (int) Math.round(w * fraction);
                if (filled > 0) {
                    g2.setColor(fill != null ? fill : g2.getColor());
                    g2.fillRoundRect(0, (h - BAR_HEIGHT) / 2, filled, BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);
                }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(BAR_WIDTH, BAR_HEIGHT + 2);
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }
    }
}
