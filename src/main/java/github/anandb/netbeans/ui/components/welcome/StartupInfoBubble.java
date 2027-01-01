package github.anandb.netbeans.ui.components.welcome;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTextArea;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.text.View;

import github.anandb.netbeans.pattern.BannerPattern;
import github.anandb.netbeans.pattern.ContextBlockPattern;
import github.anandb.netbeans.pattern.ExtensionsBlockPattern;
import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.ui.common.RoundedPanel;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.common.WrapLayout;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * The startup dashboard card of a session: marks a session starting and fills in structured
 * status sections as startup proceeds. It displays three hierarchy levels: session readiness,
 * confirmed configuration (agent, model, level), and infrastructure status (collapsible MCP
 * servers section, context/extensions, and startup prompt lifecycle).
 *
 * <p>Every mutator runs on the EDT.</p>
 */
public class StartupInfoBubble extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final int CARD_RADIUS = 16;
    private static final int MCP_BOX_RADIUS = 12;
    private static final int CHIP_RADIUS = 10;
    private static final int PILL_RADIUS = 11;
    private static final int SECTION_GAP = 10;
    private static final int HEADER_ICON_SIZE = 16;
    private static final int SERVER_ICON_SIZE = 15;
    private static final int STATUS_ICON_SIZE = 14;
    private static final int CHEVRON_SIZE = 12;
    private static final int SECTION_ICON_SIZE = 12;
    private static final String MIDDLE_DOT_SEP = " \u00b7 ";

    private static final Color DARK_SUCCESS_FG = new Color(0x3F, 0xB9, 0x50);
    private static final Color LIGHT_SUCCESS_FG = new Color(0x15, 0x7A, 0x34);
    private static final Color DARK_ERROR_FALLBACK = new Color(0xF8, 0x71, 0x71);
    private static final Color LIGHT_ERROR_FALLBACK = new Color(0xB9, 0x1C, 0x1C);
    private static final Color AMBER_FALLBACK = new Color(0xD9, 0x77, 0x06);

    /** Where the session is in its startup; drives the title, status pill, and spinner. */
    public enum Phase {
        /** Only the agent's own banner is known (a reloaded session): no session title. */
        NONE,
        /** The session was created and is being set up. */
        STARTING,
        /** The startup prompt has been answered or skipped. */
        READY
    }

    /** Lifecycle state of the startup prompt for the session. */
    public enum PromptState {
        NOT_SENT,
        SENDING,
        SENT,
        CUSTOM_SENT,
        FAILED
    }

    private enum Tone {
        SUCCESS,
        NEUTRAL,
        AMBER,
        ERROR
    }

    /** What the user confirmed for the session; blank fields are not shown. */
    public record Selection(String agent, String model, String level) {
        boolean isEmpty() {
            return isBlank(agent) && isBlank(model) && isBlank(level);
        }
    }

    private record SelectionField(String label, String value, double weight) {
    }

    /** Serializable snapshot of a startup card's state, used by the compressed session thread cache. */
    public record Snapshot(
            Phase phase,
            String bannerText,
            McpCardView mcp,
            Selection selection,
            boolean promptSent,
            PromptState promptState,
            Boolean mcpExpanded) {

        public Snapshot(Phase phase, String bannerText, McpCardView mcp, Selection selection, boolean promptSent) {
            this(phase, bannerText, mcp, selection, promptSent,
                    promptSent ? PromptState.SENT : PromptState.NOT_SENT, Boolean.FALSE);
        }

        PromptState resolvedPromptState() {
            if (promptState != null) {
                return promptState;
            }
            return promptSent ? PromptState.SENT : PromptState.NOT_SENT;
        }

        boolean resolvedMcpExpanded() {
            return mcpExpanded != null && mcpExpanded;
        }
    }

    private final RoundedPanel cardFrame;
    private final JPanel card;
    private JProgressBar spinner;
    private Phase phase;
    private String rawBannerText;
    private String bannerLabel;
    private List<String> contextFiles = List.of();
    private List<String[]> extensions = List.of();
    private transient McpCardView mcp;
    private transient Selection selection;
    private PromptState promptState = PromptState.NOT_SENT;
    private boolean mcpExpanded = false;
    private int lastWidth;

    /** A card for a session that is starting now. */
    public StartupInfoBubble() {
        this(Phase.STARTING);
    }

    /** A card built only from the agent's startup banner, as a reloaded session replays it. */
    public StartupInfoBubble(String bannerText) {
        this(Phase.NONE, false);
        applyBanner(bannerText);
        rebuild();
    }

    private StartupInfoBubble(Phase phase) {
        this(phase, true);
    }

    private StartupInfoBubble(Phase phase, boolean buildNow) {
        this.phase = phase;
        setLayout(new BorderLayout());
        setAlignmentY(Component.CENTER_ALIGNMENT);
        setAlignmentX(LEFT_ALIGNMENT);
        setOpaque(false);
        setBorder(new EmptyBorder(4, 8, 4, 8));

        cardFrame = new RoundedPanel(CARD_RADIUS);
        cardFrame.setLayout(new BorderLayout());
        card = new JPanel();
        card.setOpaque(false);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(14, 16, 14, 16));
        cardFrame.add(card, BorderLayout.CENTER);
        add(cardFrame, BorderLayout.CENTER);

        // Wrapping chips and text areas only know their wrapped height once width is known.
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent event) {
                if (getWidth() != lastWidth) {
                    lastWidth = getWidth();
                    invalidateTree(StartupInfoBubble.this);
                    revalidate();
                }
            }
        });
        if (buildNow) {
            rebuild();
        }
    }

    // --- state changes (EDT) ---

    /** Turns a card that so far holds only the agent's banner into a starting session's card. */
    public void beginSession() {
        if (phase == Phase.NONE) {
            phase = Phase.STARTING;
            rebuild();
        }
    }

    /** Adds or replaces what the agent said about itself. */
    public void setBanner(String bannerText) {
        applyBanner(bannerText);
        rebuild();
    }

    private void applyBanner(String bannerText) {
        rawBannerText = bannerText;
        bannerLabel = extractBannerLabel(bannerText);
        contextFiles = extractContextFiles(bannerText);
        extensions = extractExtensions(bannerText);
    }

    /** Whether the agent's own banner is already on this card. */
    public boolean hasBanner() {
        return bannerLabel != null;
    }

    public void setMcp(McpCardView view) {
        this.mcp = view;
        rebuild();
    }

    public void setSelection(Selection selected) {
        this.selection = selected;
        rebuild();
    }

    public void markPromptSending() {
        setPromptState(PromptState.SENDING);
    }

    public void markPromptSent() {
        setPromptState(PromptState.SENT);
    }

    /** Marks that a customized (non-bundled) startup prompt was sent. */
    public void markCustomPromptSent() {
        setPromptState(PromptState.CUSTOM_SENT);
    }

    public void markPromptFailed() {
        setPromptState(PromptState.FAILED);
    }

    public void setPromptState(PromptState state) {
        PromptState resolved = state != null ? state : PromptState.NOT_SENT;
        if (this.promptState != resolved) {
            this.promptState = resolved;
            rebuild();
        }
    }

    public PromptState promptState() {
        return promptState;
    }

    public boolean isMcpExpanded() {
        return mcpExpanded;
    }

    public void setMcpExpanded(boolean expanded) {
        if (this.mcpExpanded != expanded) {
            this.mcpExpanded = expanded;
            rebuild();
        }
    }

    /** Settles the card: the spinner stops and the title says the session is ready. */
    public void markReady() {
        if (phase != Phase.READY) {
            phase = Phase.READY;
            rebuild();
        }
    }

    public Phase phase() {
        return phase;
    }

    /** Captures a plain-data snapshot of this card for compressed caching. */
    public Snapshot toSnapshot() {
        return new Snapshot(phase, rawBannerText, mcp, selection,
                promptState == PromptState.SENT || promptState == PromptState.CUSTOM_SENT,
                promptState, mcpExpanded);
    }

    /** Rebuilds a startup card from a cached {@link Snapshot} in a single layout pass. */
    public static StartupInfoBubble fromSnapshot(Snapshot snapshot) {
        if (snapshot == null) {
            return new StartupInfoBubble(Phase.NONE);
        }
        Phase resolved = snapshot.phase() != null ? snapshot.phase() : Phase.NONE;
        if (resolved == Phase.STARTING) {
            // A restored cached session will never receive another settleStartupCard() call.
            resolved = Phase.READY;
        }
        StartupInfoBubble card = new StartupInfoBubble(resolved, false);
        if (snapshot.bannerText() != null) {
            card.applyBanner(snapshot.bannerText());
        }
        card.mcp = snapshot.mcp();
        card.selection = snapshot.selection();
        card.promptState = snapshot.resolvedPromptState();
        card.mcpExpanded = snapshot.resolvedMcpExpanded();
        card.rebuild();
        return card;
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (cardFrame != null && card != null) {
            rebuild();
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        if (phase == Phase.STARTING && spinner != null) {
            spinner.setIndeterminate(true);
        }
    }

    @Override
    public void removeNotify() {
        if (spinner != null) {
            spinner.setIndeterminate(false);
        }
        super.removeNotify();
    }

    private void stopSpinner() {
        if (spinner != null) {
            spinner.setIndeterminate(false);
            spinner = null;
        }
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    // --- building ---

    private void rebuild() {
        stopSpinner();
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Color cardBg = cardBackground(theme);
        cardFrame.setBaseColor(cardBg);
        cardFrame.setBorderColor(subtleBorder(cardBg, theme, 0.16));
        card.removeAll();

        addHeader(theme, cardBg);
        if (shouldShowSelectionGrid()) {
            addSelectionGrid(theme, cardBg);
        }
        addMcp(theme, cardBg);
        addContextAndExtensions(theme, cardBg);
        addImageTools(theme, cardBg);
        addPromptStatus(theme, cardBg);

        card.revalidate();
        card.repaint();
        revalidate();
        repaint();
        repaintEnclosingViewport();
    }

    private boolean isCollapsibleMcp() {
        return mcp != null && !isSingleNoteMcp(mcp);
    }

    private boolean shouldShowSelectionGrid() {
        return selection != null && !selection.isEmpty() && (!isCollapsibleMcp() || mcpExpanded);
    }

    private void addHeader(ColorTheme theme, Color cardBg) {
        String title = switch (phase) {
            case STARTING -> UIUtils.msg("StartupInfoBubble.Starting");
            case READY -> UIUtils.msg("StartupInfoBubble.Ready");
            case NONE -> bannerLabel;
        };
        if (title == null) {
            return;
        }
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(font().deriveFont(Font.BOLD, font().getSize() + 1.5f));
        titleLabel.setForeground(primaryText(theme));
        card.getAccessibleContext().setAccessibleName(title);

        JPanel header = new RowPanel(new BorderLayout(8, 0));
        if (phase == Phase.READY) {
            Color green = grant(theme);
            titleLabel.setIcon(StartupCardIcons.readyCheckCircle(
                    green, UIUtils.contrastingForeground(green), HEADER_ICON_SIZE));
            titleLabel.setIconTextGap(8);
        } else if (phase == Phase.STARTING) {
            titleLabel.setIcon(StartupCardIcons.filledDot(amber(theme), 10));
            titleLabel.setIconTextGap(8);
        }
        header.add(titleLabel, BorderLayout.CENTER);

        if (phase == Phase.READY) {
            header.add(centeredRow(pillBadge(
                    UIUtils.msg("StartupInfoBubble.Badge.Ready"), Tone.SUCCESS, theme, cardBg)),
                    BorderLayout.EAST);
        } else if (phase == Phase.STARTING) {
            JProgressBar bar = new JProgressBar();
            bar.setIndeterminate(true);
            bar.setBorderPainted(false);
            bar.setPreferredSize(new Dimension(56, 6));
            spinner = bar;
            header.add(centeredRow(bar), BorderLayout.EAST);
        }
        card.add(header);

        Color secondary = secondaryText(theme);
        if (phase != Phase.NONE && bannerLabel != null) {
            card.add(Box.createVerticalStrut(3));
            card.add(label(bannerLabel, small(), secondary));
        }
        if (isCollapsibleMcp() && !mcpExpanded && selection != null && !selection.isEmpty()) {
            card.add(Box.createVerticalStrut(4));
            JLabel summary = label(compactSelectionText(selection), small(), secondary);
            summary.setToolTipText(summary.getText());
            card.add(summary);
        }
    }

    private void addSelectionGrid(ColorTheme theme, Color cardBg) {
        List<SelectionField> fields = new ArrayList<>(3);
        addFieldIfPresent(fields, "StartupInfoBubble.Agent", selection.agent(), 0.27);
        addFieldIfPresent(fields, "StartupInfoBubble.Model", selection.model(), 0.49);
        addFieldIfPresent(fields, "StartupInfoBubble.Level", selection.level(), 0.24);
        if (fields.isEmpty()) {
            return;
        }
        addSectionDivider(theme, cardBg);

        Color primary = primaryText(theme);
        Color secondary = secondaryText(theme);
        JPanel grid = new RowPanel(new GridBagLayout());
        for (int i = 0; i < fields.size(); i++) {
            SelectionField field = fields.get(i);
            JPanel cell = new JPanel(new BorderLayout(0, 2));
            cell.setOpaque(false);
            JLabel name = label(field.label().toUpperCase(Locale.ROOT), micro(), secondary);
            JLabel value = label(field.value(), boldFont(), primary);
            value.setToolTipText(field.value());
            cell.add(name, BorderLayout.NORTH);
            cell.add(value, BorderLayout.CENTER);

            int cellHeight = cell.getPreferredSize().height;
            cell.setMinimumSize(new Dimension(0, cellHeight));
            cell.setPreferredSize(new Dimension(0, cellHeight));

            GridBagConstraints gbc = new GridBagConstraints();
            gbc.gridx = i;
            gbc.gridy = 0;
            gbc.weightx = field.weight();
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.anchor = GridBagConstraints.NORTHWEST;
            gbc.insets = new Insets(0, i == 0 ? 0 : 14, 0, 0);
            grid.add(cell, gbc);
        }
        card.add(grid);
    }

    private static void addFieldIfPresent(
            List<SelectionField> fields, String labelKey, String value, double weight) {
        if (!isBlank(value)) {
            fields.add(new SelectionField(UIUtils.msg(labelKey), value, weight));
        }
    }

    private static String compactSelectionText(Selection selection) {
        List<String> parts = new ArrayList<>(3);
        if (!isBlank(selection.agent())) {
            parts.add(selection.agent());
        }
        if (!isBlank(selection.model())) {
            parts.add(selection.model());
        }
        if (!isBlank(selection.level())) {
            parts.add(selection.level());
        }
        return String.join(MIDDLE_DOT_SEP, parts);
    }

    private void addMcp(ColorTheme theme, Color cardBg) {
        if (mcp == null) {
            return;
        }
        addSectionDivider(theme, cardBg);

        if (isSingleNoteMcp(mcp)) {
            card.add(mcpNoteRow(mcp.rows().get(0).text(), theme));
            return;
        }

        String[] titleParts = splitMcpTitle(mcp.title());
        String headingText = titleParts[0];
        String badgeText = titleParts[1];
        Tone headerTone = resolveMcpHeaderTone(mcp, badgeText);
        Color headerIconColor = iconColorForTone(headerTone, theme);
        String toggleHint = UIUtils.msg("StartupInfoBubble.McpToggleHint");

        JPanel headerRow = new RowPanel(new BorderLayout(8, 0));
        headerRow.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        headerRow.setToolTipText(toggleHint);
        UIUtils.setAccessible(headerRow, headingText, toggleHint);
        headerRow.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event)) {
                    setMcpExpanded(!mcpExpanded);
                }
            }
        });

        JLabel heading = label(headingText, boldFont(), primaryText(theme));
        heading.setIcon(StartupCardIcons.serverStack(headerIconColor, SERVER_ICON_SIZE));
        heading.setIconTextGap(8);
        headerRow.add(heading, BorderLayout.CENTER);

        Color chevronColor = secondaryText(theme);
        Icon chevron = mcpExpanded
                ? StartupCardIcons.chevronDown(chevronColor, CHEVRON_SIZE)
                : StartupCardIcons.chevronRight(chevronColor, CHEVRON_SIZE);
        JLabel chevronLabel = new JLabel(chevron);
        JPanel rightSlot = badgeText != null
                ? centeredRow(pillBadge(badgeText, headerTone, theme, cardBg), chevronLabel)
                : centeredRow(chevronLabel);
        headerRow.add(rightSlot, BorderLayout.EAST);

        card.add(headerRow);

        if (mcpExpanded) {
            card.add(Box.createVerticalStrut(8));
            card.add(buildMcpDetailsPanel(theme, cardBg));
        }
    }

    private JPanel buildMcpDetailsPanel(ColorTheme theme, Color cardBg) {
        Color panelBg = nestedPanelBackground(theme, cardBg);
        RoundedPanel outer = new RoundedPanel(MCP_BOX_RADIUS);
        outer.setBaseColor(panelBg);
        outer.setBorderColor(subtleBorder(panelBg, theme, 0.14));
        outer.setLayout(new BorderLayout());

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(new EmptyBorder(10, 12, 10, 12));

        boolean hasContentAbove = false;
        for (McpCardView.Row row : mcp.rows()) {
            if (hasContentAbove) {
                addDivider(body, panelBg, theme, 8);
            }
            switch (row.kind()) {
                case READY -> body.add(mcpServerRow(row.text(), true, theme, panelBg));
                case ATTENTION -> body.add(mcpServerRow(row.text(), false, theme, panelBg));
                case ACCEPTED -> addAcceptedChipsBlock(body, row.chips(), theme, panelBg, cardBg);
                case NOTE -> body.add(wrappingText(row.text(), small(), primaryText(theme)));
            }
            hasContentAbove = true;
        }
        if (mcp.footer() != null && !mcp.footer().isBlank()) {
            if (hasContentAbove) {
                body.add(Box.createVerticalStrut(8));
            }
            body.add(wrappingText(mcp.footer(), small(), footnoteText(theme, panelBg)));
        }
        outer.add(body, BorderLayout.CENTER);
        return outer;
    }

    private JComponent mcpServerRow(
            String rawText, boolean verifiedReady, ColorTheme theme, Color panelBg) {
        String[] parts = parseServerRow(rawText);
        String name = parts[0];
        String stateWord = parts[1];
        String detail = parts[2];

        Tone tone = verifiedReady ? Tone.SUCCESS : resolveAttentionTone(stateWord);
        Icon icon = switch (tone) {
            case SUCCESS -> StartupCardIcons.serverStack(grant(theme), SERVER_ICON_SIZE);
            case AMBER -> StartupCardIcons.filledDot(amber(theme), 10);
            case NEUTRAL -> StartupCardIcons.hollowDot(secondaryText(theme), 10);
            case ERROR -> StartupCardIcons.attentionMarker(deny(theme), STATUS_ICON_SIZE);
        };

        JPanel container = new RowPanel(new BorderLayout(0, 3));
        JPanel top = new RowPanel(new BorderLayout(8, 0));
        JLabel nameLabel = label(name, boldFont(), primaryText(theme));
        nameLabel.setIcon(icon);
        nameLabel.setIconTextGap(8);
        nameLabel.setToolTipText(rawText);
        top.add(nameLabel, BorderLayout.CENTER);
        if (!stateWord.isEmpty()) {
            top.add(centeredRow(pillBadge(capitalize(stateWord), tone, theme, panelBg)),
                    BorderLayout.EAST);
        }
        container.add(top, BorderLayout.NORTH);

        if (!detail.isEmpty()) {
            Color detailColor = tone == Tone.ERROR ? deny(theme) : secondaryText(theme);
            JTextArea detailArea = wrappingText(detail, small(), detailColor);
            detailArea.setToolTipText(detail);
            container.add(detailArea, BorderLayout.CENTER);
        }
        return container;
    }

    private void addAcceptedChipsBlock(
            JPanel panel, List<String> names, ColorTheme theme, Color panelBg, Color cardBg) {
        JLabel heading = label(UIUtils.msg("StartupInfoBubble.AcceptedServers"),
                micro(), secondaryText(theme));
        panel.add(heading);
        panel.add(Box.createVerticalStrut(6));

        JPanel chips = new RowPanel(new WrapLayout(FlowLayout.LEFT, 6, 5));
        Color chipBg = theme.isDark()
                ? UIUtils.blend(panelBg, primaryText(theme), 0.06)
                : cardBg;
        Color chipBorder = subtleBorder(chipBg, theme, 0.18);
        Color dotColor = secondaryText(theme);
        Color textColor = primaryText(theme);
        String chipTooltip = UIUtils.msg("INFO_McpFooterPosted");

        for (String name : names) {
            RoundedPanel chip = new RoundedPanel(CHIP_RADIUS);
            chip.setBaseColor(chipBg);
            chip.setBorderColor(chipBorder);
            chip.setLayout(new BorderLayout());

            JLabel chipLabel = label(name, small(), textColor);
            chipLabel.setIcon(StartupCardIcons.hollowDot(dotColor, 8));
            chipLabel.setIconTextGap(5);
            chipLabel.setBorder(new EmptyBorder(3, 8, 3, 8));
            chipLabel.setToolTipText(chipTooltip);
            chip.add(chipLabel, BorderLayout.CENTER);
            chips.add(chip);
        }
        panel.add(chips);
    }

    private JComponent mcpNoteRow(String text, ColorTheme theme) {
        JPanel row = new RowPanel(new BorderLayout(8, 0));
        Color secondary = secondaryText(theme);
        JLabel iconLabel = new JLabel(StartupCardIcons.serverStack(secondary, SERVER_ICON_SIZE));
        iconLabel.setBorder(new EmptyBorder(2, 0, 0, 0));
        JPanel iconSlot = new JPanel(new BorderLayout());
        iconSlot.setOpaque(false);
        iconSlot.add(iconLabel, BorderLayout.NORTH);
        row.add(iconSlot, BorderLayout.WEST);
        row.add(wrappingText(text, small(), secondary), BorderLayout.CENTER);
        return row;
    }

    private void addContextAndExtensions(ColorTheme theme, Color cardBg) {
        if (contextFiles.isEmpty() && extensions.isEmpty()) {
            return;
        }
        addSectionDivider(theme, cardBg);
        Color primary = primaryText(theme);
        Color secondary = secondaryText(theme);

        if (!contextFiles.isEmpty()) {
            JLabel heading = label(UIUtils.msg("StartupInfoBubble.Context").toUpperCase(Locale.ROOT),
                    micro(), secondary);
            heading.setIcon(StartupCardIcons.contextDocument(secondary, SECTION_ICON_SIZE));
            heading.setIconTextGap(6);
            card.add(heading);
            card.add(Box.createVerticalStrut(4));
            for (String file : contextFiles) {
                JLabel item = label(shortenPath(file), small(), primary);
                item.setToolTipText(file);
                item.setIcon(StartupCardIcons.hollowDot(secondary, 7));
                item.setIconTextGap(6);
                item.setBorder(new EmptyBorder(1, 2, 1, 0));
                card.add(item);
            }
        }
        if (!extensions.isEmpty()) {
            if (!contextFiles.isEmpty()) {
                card.add(Box.createVerticalStrut(8));
            }
            JLabel heading = label(UIUtils.msg("StartupInfoBubble.Extensions").toUpperCase(Locale.ROOT),
                    micro(), secondary);
            heading.setIcon(StartupCardIcons.extensionsCube(secondary, SECTION_ICON_SIZE));
            heading.setIconTextGap(6);
            card.add(heading);
            card.add(Box.createVerticalStrut(4));
            for (String[] ext : extensions) {
                String text = ext[0];
                if (ext.length > 1 && ext[1] != null && !ext[1].isEmpty()) {
                    text += " (" + ext[1] + ")";
                }
                JLabel item = label(text, small(), primary);
                item.setIcon(StartupCardIcons.hollowDot(secondary, 7));
                item.setIconTextGap(6);
                item.setBorder(new EmptyBorder(1, 2, 1, 0));
                card.add(item);
            }
        }
    }

    /**
     * Summarizes the external inline-image tools when collapsed, or lists them in separate found
     * and missing groups when expanded.
     */
    private void addImageTools(ColorTheme theme, Color cardBg) {
        List<ExternalToolAvailability.ToolStatus> tools = ExternalToolAvailability.cachedTools();
        if (tools.isEmpty()) {
            return;
        }
        addSectionDivider(theme, cardBg);
        Color secondary = secondaryText(theme);

        List<ExternalToolAvailability.ToolStatus> found = new ArrayList<>();
        List<ExternalToolAvailability.ToolStatus> missing = new ArrayList<>();
        for (ExternalToolAvailability.ToolStatus tool : tools) {
            (tool.found() ? found : missing).add(tool);
        }
        boolean showLists = !isCollapsibleMcp() || mcpExpanded;
        if (!showLists) {
            JLabel summary = label(UIUtils.msg(
                    "StartupInfoBubble.ImageToolsSummary", found.size(), tools.size()).toUpperCase(Locale.ROOT),
                    micro(), missing.isEmpty() ? grant(theme) : deny(theme));
            summary.setIcon(StartupCardIcons.imageFrame(secondary, SECTION_ICON_SIZE));
            summary.setIconTextGap(6);
            card.add(summary);
            return;
        }

        JLabel heading = label(UIUtils.msg("StartupInfoBubble.ImageTools").toUpperCase(Locale.ROOT),
                micro(), secondary);
        heading.setIcon(StartupCardIcons.imageFrame(secondary, SECTION_ICON_SIZE));
        heading.setIconTextGap(6);
        card.add(heading);
        card.add(Box.createVerticalStrut(4));
        if (!found.isEmpty()) {
            addImageToolGroup(UIUtils.msg("StartupInfoBubble.ImageToolsFound"), found, theme, grant(theme), false);
        }
        if (!missing.isEmpty()) {
            if (!found.isEmpty()) {
                card.add(Box.createVerticalStrut(4));
            }
            addImageToolGroup(UIUtils.msg("StartupInfoBubble.ImageToolsMissing"), missing, theme, deny(theme), true);
        }
    }

    private void addImageToolGroup(
            String groupName, List<ExternalToolAvailability.ToolStatus> tools,
            ColorTheme theme, Color groupColor, boolean missing) {
        JLabel groupHeading = label(groupName.toUpperCase(Locale.ROOT), micro(), groupColor);
        groupHeading.setBorder(new EmptyBorder(1, 2, 0, 0));
        card.add(groupHeading);
        Color secondary = secondaryText(theme);
        for (ExternalToolAvailability.ToolStatus tool : tools) {
            String text = tool.displayText();
            JLabel item = label(text, small(), missing ? deny(theme) : primaryText(theme));
            item.setIcon(missing
                    ? StartupCardIcons.attentionMarker(deny(theme), SECTION_ICON_SIZE)
                    : StartupCardIcons.hollowDot(secondary, 7));
            item.setIconTextGap(6);
            item.setBorder(new EmptyBorder(1, 2, 1, 0));
            item.setToolTipText(text);
            card.add(item);
        }
    }

    private void addPromptStatus(ColorTheme theme, Color cardBg) {
        if (promptState == PromptState.NOT_SENT && phase != Phase.READY) {
            return;
        }
        addSectionDivider(theme, cardBg);

        String labelText;
        String badgeText;
        Tone tone;
        Icon icon;
        Color fg = primaryText(theme);
        switch (promptState) {
            case SENT -> {
                labelText = UIUtils.msg("StartupInfoBubble.PromptSent");
                badgeText = UIUtils.msg("StartupInfoBubble.Badge.Sent");
                tone = Tone.SUCCESS;
                icon = StartupCardIcons.sendPlane(grant(theme), STATUS_ICON_SIZE);
            }
            case CUSTOM_SENT -> {
                labelText = UIUtils.msg("StartupInfoBubble.PromptCustomSent");
                badgeText = UIUtils.msg("StartupInfoBubble.Badge.Sent");
                tone = Tone.SUCCESS;
                icon = StartupCardIcons.sendPlane(grant(theme), STATUS_ICON_SIZE);
            }
            case SENDING -> {
                labelText = UIUtils.msg("StartupInfoBubble.PromptSending");
                badgeText = UIUtils.msg("StartupInfoBubble.Badge.Sending");
                tone = Tone.AMBER;
                icon = StartupCardIcons.sendPlane(amber(theme), STATUS_ICON_SIZE);
            }
            case FAILED -> {
                labelText = UIUtils.msg("StartupInfoBubble.PromptFailed");
                badgeText = UIUtils.msg("StartupInfoBubble.Badge.Failed");
                tone = Tone.ERROR;
                icon = StartupCardIcons.attentionMarker(deny(theme), STATUS_ICON_SIZE);
            }
            case NOT_SENT -> {
                labelText = UIUtils.msg("StartupInfoBubble.PromptNotSent");
                badgeText = UIUtils.msg("StartupInfoBubble.Badge.NotSent");
                tone = Tone.NEUTRAL;
                fg = secondaryText(theme);
                icon = StartupCardIcons.hollowDot(fg, 10);
            }
            default -> {
                return;
            }
        }

        JPanel row = new RowPanel(new BorderLayout(8, 0));
        JLabel textLabel = label(labelText, font(), fg);
        textLabel.setIcon(icon);
        textLabel.setIconTextGap(8);
        textLabel.setToolTipText(labelText);
        row.add(textLabel, BorderLayout.CENTER);
        row.add(centeredRow(pillBadge(badgeText, tone, theme, cardBg)), BorderLayout.EAST);
        card.add(row);
    }

    // --- pieces & helpers ---

    private void addSectionDivider(ColorTheme theme, Color cardBg) {
        if (card.getComponentCount() > 0) {
            addDivider(card, cardBg, theme, SECTION_GAP);
        }
    }

    private static void addDivider(JPanel target, Color surfaceBg, ColorTheme theme, int verticalGap) {
        target.add(Box.createVerticalStrut(verticalGap));
        JPanel line = new JPanel();
        line.setOpaque(true);
        line.setBackground(subtleBorder(surfaceBg, theme, 0.11));
        line.setPreferredSize(new Dimension(0, 1));
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        target.add(line);
        target.add(Box.createVerticalStrut(verticalGap));
    }

    private static JComponent pillBadge(String text, Tone tone, ColorTheme theme, Color surfaceBg) {
        Color fg = badgeForeground(tone, theme);
        Color bg = badgeBackground(tone, theme, surfaceBg);
        RoundedPanel pill = new RoundedPanel(PILL_RADIUS);
        pill.setBaseColor(bg);
        pill.setShowBorder(false);
        pill.setLayout(new BorderLayout());
        JLabel lbl = label(text, micro(), fg);
        lbl.setBorder(new EmptyBorder(2, 8, 2, 8));
        pill.add(lbl, BorderLayout.CENTER);
        return pill;
    }

    /** Vertically centers one or more right-hand controls inside a BorderLayout slot. */
    private static JPanel centeredRow(Component... items) {
        JPanel slot = new JPanel(new GridBagLayout());
        slot.setOpaque(false);
        for (int i = 0; i < items.length; i++) {
            GridBagConstraints gbc = new GridBagConstraints();
            gbc.gridx = i;
            gbc.gridy = 0;
            gbc.anchor = GridBagConstraints.CENTER;
            gbc.insets = new Insets(0, i == 0 ? 0 : 8, 0, 0);
            slot.add(items[i], gbc);
        }
        return slot;
    }

    private static JTextArea wrappingText(String text, Font font, Color color) {
        return new WrappingTextArea(text, font, color);
    }

    private static boolean isSingleNoteMcp(McpCardView view) {
        return view.title() == null
                && view.rows().size() == 1
                && view.rows().get(0).kind() == McpCardView.Kind.NOTE;
    }

    private static String[] splitMcpTitle(String title) {
        if (title == null || title.isBlank()) {
            return new String[] {UIUtils.msg("StartupInfoBubble.McpServers"), null};
        }
        int sep = title.indexOf(MIDDLE_DOT_SEP);
        if (sep < 0) {
            return new String[] {title, null};
        }
        String left = title.substring(0, sep).trim();
        String right = title.substring(sep + MIDDLE_DOT_SEP.length()).trim();
        return new String[] {left, right.isEmpty() ? null : right};
    }

    private static String[] parseServerRow(String text) {
        if (text == null) {
            return new String[] {"", "", ""};
        }
        int first = text.indexOf(MIDDLE_DOT_SEP);
        if (first < 0) {
            return new String[] {text.trim(), "", ""};
        }
        String name = text.substring(0, first).trim();
        int restStart = first + MIDDLE_DOT_SEP.length();
        int second = text.indexOf(MIDDLE_DOT_SEP, restStart);
        if (second < 0) {
            return new String[] {name, text.substring(restStart).trim(), ""};
        }
        String state = text.substring(restStart, second).trim();
        String detail = text.substring(second + MIDDLE_DOT_SEP.length()).trim();
        return new String[] {name, state, detail};
    }

    private static Tone resolveMcpHeaderTone(McpCardView view, String badgeText) {
        if (UIUtils.msg("INFO_McpFooterRejected").equals(view.footer())) {
            return Tone.ERROR;
        }
        boolean hasErrorRow = false;
        boolean hasAmberRow = false;
        boolean hasAcceptedOrReady = false;
        for (McpCardView.Row row : view.rows()) {
            if (row.kind() == McpCardView.Kind.READY || row.kind() == McpCardView.Kind.ACCEPTED) {
                hasAcceptedOrReady = true;
            } else if (row.kind() == McpCardView.Kind.ATTENTION) {
                Tone rowTone = resolveAttentionTone(parseServerRow(row.text())[1]);
                if (rowTone == Tone.ERROR) {
                    hasErrorRow = true;
                } else if (rowTone == Tone.AMBER) {
                    hasAmberRow = true;
                }
            }
        }
        if (hasErrorRow) {
            boolean zeroAccepted = (badgeText != null && badgeText.startsWith("0 ")) || !hasAcceptedOrReady;
            return zeroAccepted ? Tone.ERROR : Tone.AMBER;
        }
        if (hasAmberRow) {
            return Tone.AMBER;
        }
        // Connection status for accepted servers is not reported, so keep neutral (never green).
        return Tone.NEUTRAL;
    }

    private static Tone resolveAttentionTone(String stateWord) {
        if (stateWord.equalsIgnoreCase(UIUtils.msg("INFO_McpStateStarting"))) {
            return Tone.AMBER;
        }
        if (stateWord.equalsIgnoreCase(UIUtils.msg("INFO_McpStateOff"))) {
            return Tone.NEUTRAL;
        }
        return Tone.ERROR;
    }

    private static Color iconColorForTone(Tone tone, ColorTheme theme) {
        return switch (tone) {
            case SUCCESS -> grant(theme);
            case NEUTRAL -> secondaryText(theme);
            case AMBER -> amber(theme);
            case ERROR -> deny(theme);
        };
    }

    private static Color badgeForeground(Tone tone, ColorTheme theme) {
        return switch (tone) {
            case SUCCESS -> grant(theme);
            case NEUTRAL -> secondaryText(theme);
            case AMBER -> amber(theme);
            case ERROR -> deny(theme);
        };
    }

    private static Color badgeBackground(Tone tone, ColorTheme theme, Color surfaceBg) {
        return switch (tone) {
            case SUCCESS -> UIUtils.blend(surfaceBg, grant(theme), theme.isDark() ? 0.18 : 0.12);
            case NEUTRAL -> UIUtils.blend(surfaceBg, secondaryText(theme), theme.isDark() ? 0.18 : 0.12);
            case AMBER -> UIUtils.blend(surfaceBg, amber(theme), theme.isDark() ? 0.20 : 0.13);
            case ERROR -> UIUtils.blend(surfaceBg, deny(theme), theme.isDark() ? 0.20 : 0.13);
        };
    }

    private void repaintEnclosingViewport() {
        Component parent = getParent();
        Component top = this;
        while (parent != null) {
            if (parent instanceof Container container && container.getLayout() != null) {
                parent.invalidate();
            }
            top = parent;
            if (parent instanceof JViewport) {
                break;
            }
            parent = parent.getParent();
        }
        top.revalidate();
        top.repaint();
        Container viewport = SwingUtilities.getAncestorOfClass(JViewport.class, this);
        if (viewport != null) {
            SwingUtilities.invokeLater(viewport::repaint);
        }
    }

    private static void invalidateTree(Container root) {
        for (Component c : root.getComponents()) {
            if (c instanceof Container child) {
                invalidateTree(child);
            }
            c.invalidate();
        }
        root.invalidate();
    }

    private static int availableInnerWidth(Component leaf) {
        int subtract = 0;
        Container p = leaf.getParent();
        while (p != null) {
            Insets ins = p.getInsets();
            subtract += ins.left + ins.right;
            if (p.getLayout() instanceof BorderLayout bl) {
                Component west = bl.getLayoutComponent(BorderLayout.WEST);
                if (west != null && west != leaf && west.isVisible()) {
                    subtract += west.getPreferredSize().width + bl.getHgap();
                }
                Component east = bl.getLayoutComponent(BorderLayout.EAST);
                if (east != null && east != leaf && east.isVisible()) {
                    subtract += east.getPreferredSize().width + bl.getHgap();
                }
            }
            if (p.getWidth() > 0) {
                return Math.max(0, p.getWidth() - subtract);
            }
            p = p.getParent();
        }
        return 0;
    }

    private static JLabel label(String text, Font font, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(font);
        label.setForeground(color);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static Font font() {
        return ThemeManager.getFont();
    }

    private static Font boldFont() {
        return font().deriveFont(Font.BOLD);
    }

    private static Font small() {
        return font().deriveFont(Font.PLAIN, Math.max(10f, font().getSize() - 1f));
    }

    private static Font micro() {
        return font().deriveFont(Font.BOLD, Math.max(9f, font().getSize() - 2f));
    }

    private static Color cardBackground(ColorTheme theme) {
        return orElse(theme.permissionBg(), orElse(theme.noticeBackground(), theme.sunkenBackground()));
    }

    private static Color nestedPanelBackground(ColorTheme theme, Color cardBg) {
        return orElse(theme.noticeBackground(),
                UIUtils.blend(cardBg, primaryText(theme), theme.isDark() ? 0.05 : 0.04));
    }

    private static Color primaryText(ColorTheme theme) {
        return orElse(theme.foreground(), theme.isDark() ? Color.WHITE : Color.BLACK);
    }

    private static Color secondaryText(ColorTheme theme) {
        return orElse(theme.permissionPath(), orElse(theme.secondary2(), muted(theme)));
    }

    private static Color footnoteText(ColorTheme theme, Color surfaceBg) {
        return UIUtils.blend(secondaryText(theme), surfaceBg, 0.20);
    }

    private static Color subtleBorder(Color surfaceBg, ColorTheme theme, double opacity) {
        return UIUtils.blend(surfaceBg, primaryText(theme), opacity);
    }

    private static Color muted(ColorTheme theme) {
        return orElse(theme.mutedForeground(), Color.GRAY);
    }

    private static Color grant(ColorTheme theme) {
        return theme.isDark() ? DARK_SUCCESS_FG : LIGHT_SUCCESS_FG;
    }

    private static Color amber(ColorTheme theme) {
        Color raw = orElse(theme.permissionAccent(), orElse(theme.yellow(), AMBER_FALLBACK));
        return theme.isDark() ? raw : UIUtils.blend(raw, Color.BLACK, 0.20);
    }

    private static Color deny(ColorTheme theme) {
        return orElse(theme.noticeErrorAccent(),
                theme.isDark() ? DARK_ERROR_FALLBACK : LIGHT_ERROR_FALLBACK);
    }

    private static Color orElse(Color color, Color fallback) {
        return color != null ? color : fallback;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String capitalize(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** A transparent, left-aligned row whose height follows its content, whatever the width. */
    private static final class RowPanel extends JPanel {
        private static final long serialVersionUID = 1L;

        RowPanel(LayoutManager layout) {
            super(layout);
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** Read-only wrapping text area that measures multi-line height accurately before first bounds. */
    private static final class WrappingTextArea extends JTextArea {
        private static final long serialVersionUID = 1L;

        WrappingTextArea(String text, Font font, Color color) {
            super(text);
            setEditable(false);
            setFocusable(false);
            setOpaque(false);
            setBorder(new EmptyBorder(0, 0, 0, 0));
            setFont(font);
            setForeground(color);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            UIUtils.configureWrap(this);
        }

        @Override
        public Dimension getPreferredSize() {
            if (getWidth() == 0) {
                int avail = availableInnerWidth(this);
                if (avail > 0) {
                    Insets ins = getInsets();
                    int contentW = Math.max(1, avail - ins.left - ins.right);
                    View root = getUI().getRootView(this);
                    root.setSize(contentW, Float.MAX_VALUE);
                    int prefH = (int) Math.ceil(root.getPreferredSpan(View.Y_AXIS))
                            + ins.top + ins.bottom;
                    return new Dimension(avail, prefH);
                }
            }
            return super.getPreferredSize();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    // --- banner parsing ---

    private static String extractBannerLabel(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        int firstNl = text.indexOf('\n');
        String firstLine = (firstNl >= 0 ? text.substring(0, firstNl) : text).trim();
        Matcher m = BannerPattern.matcher(firstLine);
        if (m.find()) {
            return m.group(1) + " v" + m.group(2).trim();
        }
        return null;
    }

    private static List<String> extractContextFiles(String text) {
        List<String> files = new ArrayList<>();
        Matcher m = ContextBlockPattern.matcher(text);
        if (m.find()) {
            String block = m.group(1);
            for (String line : block.split("\n")) {
                line = line.trim();
                if (line.startsWith("- ")) {
                    files.add(line.substring(2).trim());
                }
            }
        }
        return files;
    }

    private static List<String[]> extractExtensions(String text) {
        List<String[]> extensions = new ArrayList<>();
        Matcher m = ExtensionsBlockPattern.matcher(text);
        if (m.find()) {
            String block = m.group(1);
            String currentName = null;
            List<String> subItems = new ArrayList<>();

            for (String line : block.split("\n")) {
                if (line.startsWith("- ")) {
                    if (currentName != null) {
                        extensions.add(new String[]{currentName, String.join(", ", subItems)});
                    }
                    currentName = line.substring(2).trim();
                    subItems = new ArrayList<>();
                } else if (line.trim().startsWith("- ") && currentName != null) {
                    subItems.add(line.trim().substring(2).trim());
                }
            }
            if (currentName != null) {
                extensions.add(new String[]{currentName, String.join(", ", subItems)});
            }
        }
        return extensions;
    }

    /** Shortens a path to show just the filename or relative portion. */
    private static String shortenPath(String path) {
        if (path == null || path.isEmpty()) {
            return path;
        }
        int lastSep = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        if (lastSep >= 0 && lastSep < path.length() - 1) {
            return path.substring(lastSep + 1);
        }
        return path;
    }

    /**
     * Returns true if the text is a harness startup banner: an
     * {@code <agent> v<version>} first line plus the Context/Extensions markers.
     */
    public static boolean isStartupMessage(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int firstNl = text.indexOf('\n');
        String firstLine = firstNl >= 0 ? text.substring(0, firstNl) : text;
        if (!BannerPattern.matches(firstLine)) {
            return false;
        }
        return text.contains("## Context") && text.contains("## Extensions");
    }
}
