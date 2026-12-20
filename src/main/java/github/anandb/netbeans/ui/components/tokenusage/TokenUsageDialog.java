package github.anandb.netbeans.ui.components.tokenusage;

import org.apache.commons.lang3.exception.ExceptionUtils;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ItemEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import javax.swing.AbstractAction;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import javax.swing.border.EmptyBorder;
import javax.swing.text.Element;
import javax.swing.text.View;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;

import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;
import org.netbeans.api.project.Project;

import github.anandb.netbeans.contract.ContextReportQuery;
import github.anandb.netbeans.contract.SessionQuery;
import github.anandb.netbeans.contract.UsageStatsStore;
import github.anandb.netbeans.model.ContextReport;
import github.anandb.netbeans.model.UsageRecords.GroupTotals;
import github.anandb.netbeans.model.UsageRecords.ToolTotals;
import github.anandb.netbeans.model.UsageRecords.UsageSummary;

import java.util.ArrayList;
import java.util.List;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.UsageStatsFormat;
import github.anandb.netbeans.support.XmlUtils;
import static github.anandb.netbeans.ui.common.UIUtils.MONO_STACK;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.CssTemplates;
import github.anandb.netbeans.ui.rendering.FitEditorPane;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.UIBundle;

/**
 * Token and cost panel. Renders the OVERVIEW and COST &amp; TOKENS blocks from
 * the local {@link UsageStatsStore} — no harness subprocess is spawned, and the
 * entry point (the currency button next to the attachment icon) is unchanged.
 */
public class TokenUsageDialog extends JDialog {

    private static final Logger LOG = Logger.from(TokenUsageDialog.class);
    private static final long serialVersionUID = 1L;

    /**
     * Icon-theme teal, used for the section rules and the tool-call bars.
     * The light-theme value is the logo's darkest teal; the dark-theme value is
     * its lightest, so both stay legible on the table backgrounds.
     */
    private static final String TEAL_LIGHT = "#2A7D7D";
    private static final String TEAL_DARK = "#9FD2D2";

    private final JSpinner daysSpinner;
    private final JComboBox<String> projectCombo;
    private final FitEditorPane statsPane;
    private final JButton refreshBtn;
    private final JButton resetBtn;
    private final JScrollPane scrollPane;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Timer autoRefreshTimer;
    private final Timer tableWidthTimer;

    /** Last summary HTML before a viewport width is applied, kept for resize re-renders. */
    private String rawSummaryHtml;
    private int renderedTableWidth = -1;

    /** Smallest width a refresh can shrink the dialog to. */
    static final int MIN_WIDTH = 540;

    /** Opening width as a multiple of the minimum: room for the count column. */
    static final double WIDTH_FACTOR = 1.3;

    /** Width the dialog opens at; the screen can still clamp it on narrow displays. */
    static final int DEFAULT_WIDTH = (int) Math.round(MIN_WIDTH * WIDTH_FACTOR);

    /** Vertical scrollbar plus borders, added to the measured content width. */
    static final int WIDTH_CHROME = 24;

    /** Fraction of the screen width a fitted dialog may occupy. */
    private static final double SCREEN_FRACTION = 0.95;

    /** Screen width assumed when no graphics configuration is reachable. */
    private static final int DEFAULT_SCREEN_WIDTH = 1920;

    /** Background worker for the local query and HTML rendering. */
    private static final RequestProcessor STATS_RP = new RequestProcessor("token-stats", 1);

    /** The single open stats window, confined to the EDT; reused until it is closed. */
    private static TokenUsageDialog openDialog;

    public TokenUsageDialog(Frame owner) {
        super(owner, NbBundle.getMessage(UIBundle.class, "LBL_TokenStats"), false);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setPreferredSize(new Dimension(DEFAULT_WIDTH, 460));
        setResizable(true);

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(new EmptyBorder(12, 12, 12, 12));
        ColorTheme theme = ThemeManager.getCurrentTheme();
        content.setBackground(theme.background());

        // --- Title ---
        JLabel titleLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_TokenStats"));
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.BOLD, 16f));
        titleLabel.setBorder(new EmptyBorder(0, 0, 8, 0));
        content.add(titleLabel, BorderLayout.NORTH);

        // --- Form (single row: Days | Project | Refresh) ---
        JPanel formPanel = new JPanel(new GridBagLayout());
        formPanel.setOpaque(false);
        Insets ins = new Insets(0, 2, 0, 2);

        // Days (fixed)
        daysSpinner = new JSpinner(new SpinnerNumberModel(1, 1, 999, 1));
        JSpinner.NumberEditor editor = new JSpinner.NumberEditor(daysSpinner, "#");
        editor.getTextField().setColumns(3);
        daysSpinner.setEditor(editor);
        daysSpinner.setPreferredSize(new Dimension(80, 28));
        daysSpinner.setMaximumSize(new Dimension(80, 28));

        JLabel daysLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_Days"));
        daysLabel.setLabelFor(daysSpinner);
        formPanel.add(daysLabel,  new GridBagConstraints(0, 0, 1, 1, 0, 0, GridBagConstraints.WEST, GridBagConstraints.NONE, ins, 0, 0));
        formPanel.add(daysSpinner, new GridBagConstraints(1, 0, 1, 1, 0, 0, GridBagConstraints.WEST, GridBagConstraints.NONE, ins, 0, 0));

        // Project (flexible — fills available space)
        projectCombo = createProjectCombo();
        // Revert to "All" if "Current Project" is somehow selected when unavailable
        projectCombo.addItemListener(e -> {
            if (e.getStateChange() == ItemEvent.SELECTED
                    && NbBundle.getMessage(UIBundle.class, "LBL_CurrentProject").equals(e.getItem()) && !isCurrentProjectAvailable()) {
                projectCombo.setSelectedItem(NbBundle.getMessage(UIBundle.class, "LBL_AllProjects"));
            }
        });
        // Default to "All" when "Current Project" is unavailable
        if (!isCurrentProjectAvailable()) {
            projectCombo.setSelectedItem(NbBundle.getMessage(UIBundle.class, "LBL_AllProjects"));
        }

        JLabel projectLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_Project"));
        projectLabel.setLabelFor(projectCombo);
        formPanel.add(projectLabel, new GridBagConstraints(2, 0, 1, 1, 0, 0, GridBagConstraints.WEST, GridBagConstraints.NONE, ins, 0, 0));
        formPanel.add(projectCombo, new GridBagConstraints(3, 0, 1, 1, 1.0, 0, GridBagConstraints.WEST, GridBagConstraints.HORIZONTAL, ins, 0, 0));

        // Refresh button (fixed, rightmost)
        refreshBtn = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_Refresh"));
        refreshBtn.addActionListener(this::onRefresh);
        formPanel.add(refreshBtn, new GridBagConstraints(4, 0, 1, 1, 0, 0, GridBagConstraints.EAST, GridBagConstraints.NONE, ins, 0, 0));

        // Reset button: clears the captured rows behind every figure above.
        resetBtn = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_ResetStats"));
        resetBtn.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_ResetStats"));
        resetBtn.addActionListener(e -> onReset());
        formPanel.add(resetBtn, new GridBagConstraints(5, 0, 1, 1, 0, 0, GridBagConstraints.EAST,
                GridBagConstraints.NONE, ins, 0, 0));

        content.add(formPanel, BorderLayout.BEFORE_FIRST_LINE);

        // --- Stats area ---
        statsPane = new FitEditorPane() {
            @Override
            public String getToolTipText(MouseEvent evt) {
                // Swing's HTML kit does not surface title attributes; walk the
                // element under the pointer and show its title, so a row whose
                // label had to be split still offers the full figure on hover.
                int pos = viewToModel2D(evt.getPoint());
                if (pos >= 0 && getDocument() instanceof HTMLDocument doc) {
                    for (Element el = doc.getCharacterElement(pos); el != null;
                            el = el.getParentElement()) {
                        Object title = el.getAttributes().getAttribute(HTML.Attribute.TITLE);
                        if (title instanceof String s && !s.isBlank()) {
                            return s;
                        }
                    }
                }
                return super.getToolTipText(evt);
            }
        };
        ToolTipManager.sharedInstance().registerComponent(statsPane);
        statsPane.putClientProperty(JTextPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        statsPane.setEditable(false);
        statsPane.setContentType("text/html");
        statsPane.setOpaque(true);
        statsPane.setBackground(theme.bubbleAssistant());
        statsPane.setForeground(theme.foreground());
        statsPane.setDoubleBuffered(true);
        statsPane.setMargin(new Insets(0, 0, 0, 0));
        statsPane.setBorder(new EmptyBorder(8, 8, 8, 8));
        statsPane.setAlignmentX(Component.LEFT_ALIGNMENT);
        statsPane.setText(buildPlaceholderHtml(theme));

        scrollPane = new JScrollPane(statsPane);
        scrollPane.setPreferredSize(new Dimension(500, 260));
        scrollPane.getViewport().setBackground(theme.bubbleAssistant());
        tableWidthTimer = new Timer(120, e -> applyViewportWidthToTables());
        tableWidthTimer.setRepeats(false);
        scrollPane.getViewport().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                renderedTableWidth = -1;
                tableWidthTimer.restart();
            }
        });
        content.add(scrollPane, BorderLayout.CENTER);

        // --- Close button (centered) ---
        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        btnPanel.setOpaque(false);
        JButton closeBtn = new JButton(NbBundle.getMessage(UIBundle.class, "LBL_Close"));
        closeBtn.addActionListener(e -> dispose());
        btnPanel.add(closeBtn);

        content.add(btnPanel, BorderLayout.SOUTH);

        // --- ESC to close ---
        getRootPane().registerKeyboardAction(
            new AbstractAction() {
                private static final long serialVersionUID = 1L;
                @Override public void actionPerformed(ActionEvent e) { dispose(); }
            },
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW
        );

        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
    }

    /** Returns true when there is at least one open project and an active session. */
    private static boolean isCurrentProjectAvailable() {
        PlatformBridge bridge = PlatformBridge.get();
        if (bridge == null) return false;
        Project[] projects = bridge.projectContext().getAllOpenProjects();
        if (projects == null || projects.length == 0) return false;
        SessionQuery sq = PlatformBridge.serviceSafe(SessionQuery.class);
        return sq != null && sq.getCurrentSessionId() != null;
    }

    /**
     * Creates the project selector with a font-driven height; a prototype value
     * keeps its natural width wide enough for either label without pinning the height.
     */
    static JComboBox<String> createProjectCombo() {
        String currentProject = NbBundle.getMessage(UIBundle.class, "LBL_CurrentProject");
        JComboBox<String> combo = new JComboBox<>(new String[]{
            currentProject,
            NbBundle.getMessage(UIBundle.class, "LBL_AllProjects")});
        combo.setRenderer(new DefaultListCellRenderer() {
            private static final long serialVersionUID = 1L;
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (currentProject.equals(value) && !isCurrentProjectAvailable()) {
                    setEnabled(false);
                    if (!isSelected) {
                        setForeground(Color.GRAY);
                    }
                }
                return this;
            }
        });
        combo.setPrototypeDisplayValue(currentProject);
        return combo;
    }

    /** How long the panel waits for the live context report before showing the rest. */
    private static final int CONTEXT_REPORT_TIMEOUT_SEC = 10;

    /**
     * The current session's live context breakdown, or null when this agent cannot report one.
     * Runs on the stats worker: the call is an RPC to the harness, never on the EDT.
     */
    private static ContextReport readContextReport() {
        ContextReportQuery query = PlatformBridge.serviceSafe(ContextReportQuery.class);
        SessionQuery sessions = PlatformBridge.serviceSafe(SessionQuery.class);
        if (query == null || sessions == null || !query.canReportContext()) {
            return null;
        }
        String sessionId = sessions.getCurrentSessionId();
        if (sessionId == null) {
            return null;
        }
        try {
            return query.reportContext(sessionId).get(CONTEXT_REPORT_TIMEOUT_SEC, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            LOG.fine("Context report unavailable: {0}", ExceptionUtils.getMessage(e));
            return null;
        }
    }

    private void onRefresh(ActionEvent e) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        int days = (int) daysSpinner.getValue();
        boolean currentProject = NbBundle.getMessage(UIBundle.class, "LBL_CurrentProject")
                .equals(projectCombo.getSelectedItem());
        refreshBtn.setEnabled(false);
        ColorTheme currentTheme = ThemeManager.getCurrentTheme();
        setSummaryHtml(buildPlaceholderHtml(currentTheme, NbBundle.getMessage(UIBundle.class, "LBL_FetchingStats")));

        STATS_RP.post(() -> {
            try {
                String projectDir = null;
                if (currentProject) {
                    SessionQuery sq = PlatformBridge.serviceSafe(SessionQuery.class);
                    if (sq != null) {
                        projectDir = sq.getCurrentSessionDirectory();
                    }
                }
                UsageStatsStore store = PlatformBridge.serviceSafe(UsageStatsStore.class);
                if (store != null) {
                    // Opening or refreshing this panel is the explicit user action
                    // that may spend the store's one retry: startup may have found
                    // the database file locked by another process.
                    store.retryAfterFailure();
                }
                UsageSummary summary = store != null
                        ? store.query(days, projectDir, System.currentTimeMillis())
                        : UsageSummary.empty();
                List<GroupTotals> byModel = store != null
                        ? store.queryGrouped(days, projectDir, System.currentTimeMillis(),
                                UsageStatsStore.GroupBy.MODEL)
                        : List.of();
                List<GroupTotals> byAgent = store != null
                        ? store.queryGrouped(days, projectDir, System.currentTimeMillis(),
                                UsageStatsStore.GroupBy.HARNESS)
                        : List.of();
                List<ToolTotals> byTool = store != null
                        ? store.queryToolTotals(days, projectDir, System.currentTimeMillis())
                        : List.of();
                ContextReport context = readContextReport();
                String styledHtml = renderSummaryHtml(summary, byModel, byAgent, byTool, context,
                        currentTheme);
                SwingUtilities.invokeLater(() -> {
                    setSummaryHtml(styledHtml);
                    autoSizeToContent();
                    // Scroll to top after layout settles
                    SwingUtilities.invokeLater(() -> scrollPane.getVerticalScrollBar().setValue(0));
                });
            } catch (Exception ex) {
                LOG.log(Level.WARNING, "Failed to read local token usage stats", ex);
                SwingUtilities.invokeLater(() -> {
                    setSummaryHtml(buildPlaceholderHtml(currentTheme,
                            NbBundle.getMessage(UIBundle.class, "ERR_StatsError",
                                    ExceptionUtils.getMessage(ex))));
                    SwingUtilities.invokeLater(() -> scrollPane.getVerticalScrollBar().setValue(0));
                });
            } finally {
                SwingUtilities.invokeLater(() -> refreshBtn.setEnabled(true));
                running.set(false);
            }
        });
    }

    /**
     * Confirms, then deletes every captured usage row and reloads, so all figures read
     * zero. The confirmation is a warning: the delete cannot be undone, and it also drops
     * the per-message and per-tool history the tables are built from. The delete itself
     * runs on the stats worker (the store blocks on the database) and the reload reuses
     * {@link #onRefresh}, which is why the in-flight flag is released here first.
     */
    private void onReset() {
        if (!running.compareAndSet(false, true)) {
            // A refresh is already reading the store; one operation at a time.
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                NbBundle.getMessage(UIBundle.class, "MSG_ResetStatsConfirm"),
                NbBundle.getMessage(UIBundle.class, "LBL_ResetStatsTitle"),
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) {
            running.set(false);
            return;
        }
        UsageStatsStore store = PlatformBridge.serviceSafe(UsageStatsStore.class);
        if (store == null) {
            running.set(false);
            setSummaryHtml(buildPlaceholderHtml(ThemeManager.getCurrentTheme(),
                    NbBundle.getMessage(UIBundle.class, "ERR_ResetStatsFailed")));
            return;
        }
        resetBtn.setEnabled(false);
        refreshBtn.setEnabled(false);
        STATS_RP.post(() -> {
            boolean cleared = false;
            try {
                cleared = store.resetAll();
            } catch (RuntimeException ex) {
                LOG.log(Level.WARNING, "Failed to reset captured token usage", ex);
            }
            boolean ok = cleared;
            SwingUtilities.invokeLater(() -> {
                resetBtn.setEnabled(true);
                refreshBtn.setEnabled(true);
                running.set(false);
                if (!ok) {
                    setSummaryHtml(buildPlaceholderHtml(ThemeManager.getCurrentTheme(),
                            NbBundle.getMessage(UIBundle.class, "ERR_ResetStatsFailed")));
                    return;
                }
                onRefresh(null);
            });
        });
    }

    /** Stores the current summary and applies the viewport width on the EDT. */
    private void setSummaryHtml(String html) {
        rawSummaryHtml = html;
        renderedTableWidth = -1;
        tableWidthTimer.stop();
        // Always install the new HTML: an unsized viewport must not leave the old text on screen.
        statsPane.setText(html);
        applyViewportWidthToTables();
    }

    /**
     * Swing's HTML renderer ignores CSS percentage widths, so top-level tables need
     * an absolute width. Re-render the cached HTML when the viewport width changes.
     */
    private void applyViewportWidthToTables() {
        if (rawSummaryHtml == null || renderedTableWidth >= 0) {
            return;
        }
        Insets insets = statsPane.getInsets();
        int width = scrollPane.getViewport().getWidth() - insets.left - insets.right - 2;
        if (width <= 0) {
            return;
        }
        renderedTableWidth = width;
        Point viewPosition = scrollPane.getViewport().getViewPosition();
        statsPane.setText(withTableWidth(rawSummaryHtml, width));
        scrollPane.getViewport().setViewPosition(viewPosition);
    }

    /** Applies an absolute width to top-level tables without touching nested bar tables. */
    static String withTableWidth(String html, int width) {
        if (html == null || width <= 0) {
            return html;
        }
        return html.replace("<table>", "<table width='" + width + "'>");
    }

    /**
     * Sizes the dialog so the rendered tables are not clipped on the right: the
     * width follows the content's natural layout width rather than the fixed 700
     * that cut the by-model and by-agent tables. Height keeps the 90%-of-parent
     * rule, with vertical scrolling beyond it. Runs on the EDT after the HTML is
     * set — never from a sizing method — so it cannot re-queue invalidation
     * during a layout pass.
     */
    private void autoSizeToContent() {
        Window parent = SwingUtilities.getWindowAncestor(this);
        int h = parent != null ? (int) (parent.getHeight() * 0.9) : 520;
        int natural = rawSummaryHtml == null ? naturalWidth(statsPane) : naturalWidthOf(rawSummaryHtml);
        int w = fittedWidth(natural, getWidth(), screenWidth());
        setSize(new Dimension(w, h));
        revalidate();
    }

    /**
     * Natural, unwrapped layout width of {@code pane}'s current document, or 0
     * when it cannot be measured. Mirrors {@link FitEditorPane}'s own trick of
     * laying the root view out at a probe size before reading a span, probing
     * the width instead of the height.
     */
    static int naturalWidth(JTextPane pane) {
        if (pane == null) {
            return 0;
        }
        View root = pane.getUI().getRootView(pane);
        if (root == null) {
            return 0;
        }
        root.setSize(Integer.MAX_VALUE, 0);
        Insets insets = pane.getInsets();
        return (int) Math.ceil(root.getPreferredSpan(View.X_AXIS)) + insets.left + insets.right;
    }

    /** Measures the unpinned HTML so dialog sizing still follows the content, not the viewport. */
    static int naturalWidthOf(String html) {
        JTextPane pane = new JTextPane();
        pane.setContentType("text/html");
        pane.setText(html);
        return naturalWidth(pane);
    }

    /**
     * Width for a dialog whose content needs {@code natural} pixels: content plus
     * chrome, never narrower than {@link #MIN_WIDTH} or the width already in use
     * (so a manual enlargement survives a refresh), and never wider than the
     * screen allows. A screen-clamped dialog still shows every column because the
     * tables are layout-driven rather than clipped.
     */
    static int fittedWidth(int natural, int currentWidth, int screenWidth) {
        int cap = Math.max(MIN_WIDTH, (int) (screenWidth * SCREEN_FRACTION));
        int needed = natural > 0 ? natural + WIDTH_CHROME : MIN_WIDTH;
        int target = Math.max(needed, Math.min(currentWidth, cap));
        return Math.max(MIN_WIDTH, Math.min(target, cap));
    }

    /** Usable screen width, falling back when no graphics configuration is reachable. */
    private int screenWidth() {
        GraphicsConfiguration gc = getGraphicsConfiguration();
        if (gc != null && gc.getBounds() != null) {
            return gc.getBounds().width;
        }
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                return Toolkit.getDefaultToolkit().getScreenSize().width;
            } catch (RuntimeException ex) {
                LOG.fine("Falling back to the default screen width: {0}", ex.getMessage());
            }
        }
        return DEFAULT_SCREEN_WIDTH;
    }

    // ---- Summary to HTML ----

    // ---- Summary stylesheet ---------------------------------------------------

    private static volatile String cachedCssTemplate;

    private static String loadCssTemplate() {
        String template = cachedCssTemplate;
        if (template != null) {
            return template;
        }
        template = CssTemplates.load(TokenUsageDialog.class, "token-usage-style.css.template",
                "ERR_TokenUsageCssTemplateNotFound", "ERR_LoadTokenUsageCssTemplateFailed");
        cachedCssTemplate = template;
        return template;
    }

    /**
     * Renders the OVERVIEW and COST &amp; TOKENS blocks as themed HTML tables
     * from the aggregated summary, then the breakdown tables grouped by model
     * and by agent, then the MCP tool list with a block-character histogram.
     * Group and tool tables are omitted when their list is empty; each present
     * section is preceded by a bold rule.
     */
    static String renderSummaryHtml(UsageSummary summary, List<GroupTotals> byModel,
                                    List<GroupTotals> byAgent, List<ToolTotals> byTool,
                                    ColorTheme theme) {
        return renderSummaryHtml(summary, byModel, byAgent, byTool, null, theme);
    }

    /**
     * As {@link #renderSummaryHtml(UsageSummary, List, List, List, ColorTheme)}, plus the
     * live CONTEXT WINDOW block when {@code context} is present (the harness can break down
     * what the next request would send).
     */
    static String renderSummaryHtml(UsageSummary summary, List<GroupTotals> byModel,
                                    List<GroupTotals> byAgent, List<ToolTotals> byTool,
                                    ContextReport context, ColorTheme theme) {
        String bg = theme.toHtmlHex(theme.bubbleAssistant());
        String fg = theme.toHtmlHex(theme.assistantForeground());
        String borderColor = theme.toHtmlHex(theme.tableBorder());
        String headerBg = theme.toHtmlHex(theme.tableHeaderBackground());
        String tableBg = theme.toHtmlHex(theme.tableBackground());
        String altBg = theme.toHtmlHex(theme.tableRowAlternate());
        String teal = ThemeManager.isDark() ? TEAL_DARK : TEAL_LIGHT;

        StringBuilder sb = new StringBuilder(2048);
        sb.append("<html><head><style>")
          .append(loadCssTemplate()
                  .replace("$bg", bg)
                  .replace("$fg", fg)
                  .replace("$monoFamily", MONO_STACK)
                  .replace("$tableBg", tableBg)
                  .replace("$tableHeaderBg", headerBg)
                  .replace("$borderColor", borderColor))
          .append("</style></head><body>");

        appendLocalizedTable(sb, "LBL_Overview", headerBg, altBg, new String[][]{
            {"LBL_Sessions", UsageStatsFormat.thousands(summary.sessions())},
            {"LBL_Messages", UsageStatsFormat.thousands(summary.messages())},
            {"LBL_StatsDays", UsageStatsFormat.thousands(summary.days())},
        });
        appendLocalizedTable(sb, "LBL_CostTokens", headerBg, altBg, new String[][]{
            {"LBL_TotalCost", UsageStatsFormat.cost(summary.totalCost())},
            {"LBL_AvgCostDay", UsageStatsFormat.cost(summary.avgCostPerDay())},
            {"LBL_AvgTokensSession", UsageStatsFormat.abbreviated(summary.avgTokensPerSession())},
            {"LBL_MedianTokensSession", UsageStatsFormat.abbreviated(summary.medianTokensPerSession())},
            {"LBL_Input", UsageStatsFormat.abbreviated(summary.inputTokens())},
            {"LBL_Output", UsageStatsFormat.abbreviated(summary.outputTokens())},
            {"LBL_CacheRead", UsageStatsFormat.abbreviated(summary.cachedReadTokens())},
        });

        if (!byModel.isEmpty()) {
            appendSectionSeparator(sb, teal);
            appendGroupTables(sb, "LBL_ByModel", byModel, headerBg, altBg);
        }
        if (!byAgent.isEmpty()) {
            if (!byModel.isEmpty()) {
                appendSectionSeparator(sb, teal);
            }
            appendGroupTables(sb, "LBL_ByAgent", byAgent, headerBg, altBg);
        }
        if (!byTool.isEmpty()) {
            if (!byModel.isEmpty() || !byAgent.isEmpty()) {
                appendSectionSeparator(sb, teal);
            }
            appendToolHistogram(sb, byTool, teal, altBg);
        }

        if (context != null) {
            appendContextSection(sb, context, headerBg, altBg, teal);
        }

        sb.append("</body></html>");
        return sb.toString();
    }

    /**
     * The CONTEXT WINDOW block: model and limit, how much of the window the next request
     * fills, and the non-overlapping segments that add up to it. A provider that keeps its
     * own history has no breakdown to show, and a session past the compaction threshold says
     * so instead of appearing merely large.
     */
    static void appendContextSection(StringBuilder sb, ContextReport report, String headerBg,
                                     String altBg, String teal) {
        appendSectionSeparator(sb, teal);
        String model = report.provider() == null || report.provider().isBlank()
                ? report.modelName()
                : report.provider() + "/" + report.modelName();
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"LBL_ContextModel", model});
        rows.add(new String[]{"LBL_ContextUsed", report.providerManagesContext()
                ? NbBundle.getMessage(UIBundle.class, "LBL_ContextManaged")
                : UsageStatsFormat.thousands(report.totalTokens()) + " / "
                        + UsageStatsFormat.thousands(report.contextLimit())
                        + " (" + report.usedPercent() + "%)"});
        appendLocalizedTable(sb, "LBL_ContextWindow", headerBg, altBg, rows.toArray(String[][]::new));

        if (!report.providerManagesContext() && report.usedPercent() > 0) {
            sb.append("<table><tr><td style='border:0;padding:2px 1px;width:")
              .append(report.usedPercent()).append("%;'>")
              .append("<div style='height:10px;background:").append(teal).append(";'></div>")
              .append("</td><td style='border:0;padding:2px 1px;'></td></tr></table>");
        }
        if (report.autoCompactionPending()) {
            appendNote(sb, "LBL_ContextCompactionPending");
        }
        if (!report.segments().isEmpty()) {
            appendSegmentsTable(sb, report, headerBg, altBg);
        }
    }

    /** One row per segment: label (source in parentheses) and its tokens with the share. */
    private static void appendSegmentsTable(StringBuilder sb, ContextReport report,
                                            String headerBg, String altBg) {
        sb.append("<table><tr><th colspan='2'>")
          .append(XmlUtils.escapeHtml(NbBundle.getMessage(UIBundle.class, "LBL_ContextSegments")))
          .append("</th></tr>");
        boolean alt = false;
        for (ContextReport.Segment segment : report.segments()) {
            String label = segment.source() == null || segment.source().isBlank()
                    ? segment.label()
                    : segment.label() + " (" + segment.source() + ")";
            long total = report.totalTokens();
            int percent = total <= 0 ? 0 : (int) Math.round(100.0 * segment.tokenCount() / total);
            String style = alt ? " style='background-color: " + altBg + ";'" : "";
            sb.append("<tr").append(style).append(">")
              .append("<td style='white-space:nowrap;'>").append(XmlUtils.escapeHtml(label)).append("</td>")
              .append("<td style='text-align:right;white-space:nowrap;'>")
              .append(UsageStatsFormat.thousands(segment.tokenCount()))
              .append(" (").append(percent).append("%)")
              .append("</td></tr>");
            alt = !alt;
        }
        sb.append("</table>");
    }

    /** A single explanatory line under the context block. */
    private static void appendNote(StringBuilder sb, String key) {
        sb.append("<div style='margin:4px 0;'>")
          .append(XmlUtils.escapeHtml(NbBundle.getMessage(UIBundle.class, key)))
          .append("</div>");
    }

    /**
     * Bold rule separating the summary blocks from the breakdown sections and
     * the breakdown sections from each other. A div's CSS {@code height} is
     * ignored by Swing's HTML kit (it would paint a full text line), so the
     * rule is a line box sized by its font: 5px renders as a 7px band in the
     * chat monospace stack, roughly double the earlier 3px rule.
     */
    private static void appendSectionSeparator(StringBuilder sb, String color) {
        sb.append("<div style='font-size:5px;line-height:5px;background:").append(color)
          .append(";margin:6px 0;'>&nbsp;</div>");
    }

    /**
     * Renders the per-tool MCP call list as one three-column table: tool name,
     * a themed bar sized by the tool's share of the window's calls, and the
     * count with that share on the right. Most-called first; a 1% floor keeps
     * a rare tool's bar from rendering as empty. Every row repeats the full
     * figure as a tooltip, with the failure count when any execution failed.
     *
     * <p>The bar is a percentage-width {@code div}, not a run of {@code █}
     * characters: the monospace stack has no block-glyph coverage in Swing's
     * HTML kit, so character bars print as tofu boxes. This is the rendering
     * the dialog used before the stats moved from CLI output to ACP capture.</p>
     */
    private static void appendToolHistogram(StringBuilder sb, List<ToolTotals> byTool, String barColor,
                                            String altBg) {
        long total = byTool.stream().mapToLong(ToolTotals::calls).sum();
        sb.append("<table><tr><th colspan='3'>")
          .append(XmlUtils.escapeHtml(NbBundle.getMessage(UIBundle.class, "LBL_McpToolCalls")))
          .append("</th></tr>");
        boolean alt = false;
        for (ToolTotals tool : byTool) {
            int pct = toolPercent(tool.calls(), total);
            String label = UsageStatsFormat.thousands(tool.calls()) + " (" + pct + "%)";
            String style = alt ? " style='background-color: " + altBg + ";'" : "";
            // The tooltip repeats the full figure under the pointer; the compact label
            // stays count + share.
            String title = " title='" + XmlUtils.escapeHtml(tool.toolName() + " — "
                    + fullToolFigure(tool, label)) + "'";
            sb.append("<tr").append(style).append(">")
              .append("<td").append(title).append(" style='white-space:nowrap;'>")
              .append(XmlUtils.escapeHtml(tool.toolName())).append("</td>")
              .append("<td").append(title).append(" style='width:100%;'>")
              .append("<table style='margin:0;border:0;width:100%;'><tr>")
              .append("<td style='border:0;padding:1px;width:").append(pct).append("%;'>")
              .append("<div style='height:10px;background:").append(barColor).append(";'></div>")
              .append("</td><td style='border:0;padding:1px;'></td>")
              .append("</tr></table>")
              .append("</td>")
              .append("<td style='text-align:right;white-space:nowrap;'>")
              .append(XmlUtils.escapeHtml(label))
              .append("</td></tr>");
            alt = !alt;
        }
        sb.append("</table>");
    }

    /** "count (share)", plus the failure count when executions failed. */
    static String fullToolFigure(ToolTotals tool, String label) {
        if (tool.failures() <= 0) {
            return label;
        }
        return label + " · " + NbBundle.getMessage(UIBundle.class, "LBL_McpToolFailures",
                UsageStatsFormat.thousands(tool.failures()));
    }

    /**
     * Share of the window's calls this tool accounts for, rounded to whole
     * percent and floored at 1 so a lone or rarely-called tool still renders a
     * visible bar instead of an empty cell.
     */
    static int toolPercent(long calls, long total) {
        if (calls <= 0 || total <= 0) {
            return 1;
        }
        return Math.max(1, (int) Math.round(100.0 * calls / total));
    }

    /**
     * Renders one narrow table per group instead of a single wide table with a
     * column per metric: the metrics become rows, so the dialog's width no longer
     * grows with the number of groups or the size of the metric set. Each table is
     * titled with its breakdown and group key. Costs carry four decimals to keep
     * the small per-group amounts readable.
     */
    private static void appendGroupTables(StringBuilder sb, String titleKey, List<GroupTotals> rows,
                                          String headerBg, String altBg) {
        String kind = NbBundle.getMessage(UIBundle.class, titleKey);
        for (GroupTotals row : rows) {
            String label = row.groupKey() == null || row.groupKey().isBlank()
                    ? NbBundle.getMessage(UIBundle.class, "LBL_NotAttributed")
                    : row.groupKey();
            appendTable(sb, kind + " · " + label, headerBg, altBg, new String[][]{
                {"LBL_Sessions", UsageStatsFormat.thousands(row.sessions())},
                {"LBL_Messages", UsageStatsFormat.thousands(row.messages())},
                {"LBL_ToolCalls", UsageStatsFormat.thousands(row.toolCalls())},
                {"LBL_Input", UsageStatsFormat.abbreviated(row.inputTokens())},
                {"LBL_Output", UsageStatsFormat.abbreviated(row.outputTokens())},
                {"LBL_CacheRead", UsageStatsFormat.abbreviated(row.cachedReadTokens())},
                {"LBL_TotalCost", UsageStatsFormat.cost(row.cost())},
            });
        }
    }

    /** Renders a two-column metric table titled by a bundle key. */
    private static void appendLocalizedTable(StringBuilder sb, String titleKey, String headerBg,
                                             String altBg, String[][] rows) {
        appendTable(sb, NbBundle.getMessage(UIBundle.class, titleKey), headerBg, altBg, rows);
    }

    /**
     * Renders a two-column metric table whose title is used verbatim, already
     * resolved — the group tables pass a localized breakdown name and their group
     * key, which has no bundle entry of its own. Row labels remain bundle keys.
     */
    private static void appendTable(StringBuilder sb, String title, String headerBg,
                                    String altBg, String[][] rows) {
        sb.append("<table><tr><th colspan='2'>")
          .append(XmlUtils.escapeHtml(title))
          .append("</th></tr>");
        boolean alt = false;
        for (String[] row : rows) {
            boolean isTotal = "LBL_TotalCost".equals(row[0]);
            String style;
            if (isTotal && alt) {
                style = "font-weight:bold;background-color: " + altBg + ";";
            } else if (isTotal) {
                style = "font-weight:bold;";
            } else if (alt) {
                style = "background-color: " + altBg + ";";
            } else {
                style = "";
            }
            String trAttr = style.isEmpty() ? "" : " style='" + style + "'";
            sb.append("<tr").append(trAttr).append(">")
              .append("<td style='white-space:nowrap;'>")
              .append(XmlUtils.escapeHtml(NbBundle.getMessage(UIBundle.class, row[0]))).append("</td>")
              .append("<td style='text-align:right;'>").append(XmlUtils.escapeHtml(row[1])).append("</td>")
              .append("</tr>");
            alt = !alt;
        }
        sb.append("</table>");
    }

    /** Builds a simple placeholder HTML message for the stats pane. */
    private static String buildPlaceholderHtml(ColorTheme theme) {
        return buildPlaceholderHtml(theme, NbBundle.getMessage(UIBundle.class, "LBL_PressRefreshStats"));
    }

    private static String buildPlaceholderHtml(ColorTheme theme, String message) {
        String fg = theme.toHtmlHex(theme.foreground());
        return "<html><body style='margin:0;padding:8px;color:" + fg
            + ";font-family:" + UIUtils.fontStackWithActual() + ";font-size:13px;'>"
            + XmlUtils.escapeHtml(message) + "</body></html>";
    }

    public static void show(Frame parent) {
        SwingUtilities.invokeLater(() -> {
            // A second click while the window is open is a no-op until it is closed.
            if (openDialog != null && openDialog.isDisplayable()) {
                return;
            }
            TokenUsageDialog dlg = new TokenUsageDialog(parent);
            openDialog = dlg;
            // Auto-refresh 1s after show so UI paints first
            dlg.autoRefreshTimer = new Timer(1000, e -> dlg.onRefresh(null));
            dlg.autoRefreshTimer.setRepeats(false);
            dlg.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent e) {
                    if (dlg.autoRefreshTimer != null) dlg.autoRefreshTimer.stop();
                    dlg.tableWidthTimer.stop();
                    if (openDialog == dlg) openDialog = null;
                }
            });
            dlg.autoRefreshTimer.start();
            dlg.setVisible(true);
        });
    }
}
