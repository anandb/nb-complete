package github.anandb.netbeans.ui.components.welcome;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.border.EmptyBorder;

import org.openide.util.NbBundle;

import github.anandb.netbeans.pattern.BannerPattern;
import github.anandb.netbeans.pattern.ContextBlockPattern;
import github.anandb.netbeans.pattern.ExtensionsBlockPattern;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.RoundedPanel;
import github.anandb.netbeans.ui.common.WrapLayout;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * The startup card of a session: one card that marks a session starting and fills in as startup
 * proceeds. It carries what the agent reports about itself (version, context files, extensions)
 * and what the IDE knows (MCP servers, the agent, model and level the user confirmed, the startup
 * prompt).
 *
 * <pre>
 * ┌──────────────────────────────────────────┐
 * │ Starting session                  ▬▬▬▬   │
 * │ pi v0.84.4                               │
 * │                                          │
 * │ Agent   Build                            │
 * │ Model   gpt-5                            │
 * │                                          │
 * │ MCP servers · 6 accepted                 │
 * │ ● Beanbot tools (nb) · ready · http://…  │
 * │ ○ [dukeoff] [svgrepo] [context7] …       │
 * │                                          │
 * │ ● Startup prompt sent                    │
 * └──────────────────────────────────────────┘
 * </pre>
 *
 * <p>A filled dot is something the IDE verified; a hollow dot is something it only sent, because
 * ACP does not report whether an MCP server connected. Every mutator runs on the EDT.</p>
 */
public class StartupInfoBubble extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final int CARD_RADIUS = 22;
    private static final int MARKER_SIZE = 9;
    private static final int SECTION_ICON_SIZE = 12;

    /** Where the session is in its startup; drives the title and the spinner. */
    public enum Phase {
        /** Only the agent's own banner is known (a reloaded session): no session title. */
        NONE,
        /** The session was created and is being set up. */
        STARTING,
        /** The startup prompt has been answered or skipped. */
        READY
    }

    /** What the user confirmed for the session; blank fields are not shown. */
    public record Selection(String agent, String model, String level) {
        boolean isEmpty() {
            return isBlank(agent) && isBlank(model) && isBlank(level);
        }
    }

    /** Serializable snapshot of a startup card's state, used by the compressed session thread cache. */
    public record Snapshot(
            Phase phase,
            String bannerText,
            McpCardView mcp,
            Selection selection,
            boolean promptSent) {
    }

    private final RoundedPanel cardFrame;
    private final JPanel card;
    private JProgressBar spinner;
    private Phase phase;
    private String rawBannerText;
    private String bannerLabel;
    private List<String> contextFiles = List.of();
    private List<String[]> extensions = List.of();
    private McpCardView mcp;
    private Selection selection;
    private boolean promptSent;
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
        card.setBorder(new EmptyBorder(10, 14, 10, 14));
        cardFrame.add(card, BorderLayout.CENTER);
        add(cardFrame, BorderLayout.CENTER);

        // Wrapping chips only know their height once the width is known: re-lay on width change.
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent event) {
                if (getWidth() != lastWidth) {
                    lastWidth = getWidth();
                    card.revalidate();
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

    public void markPromptSent() {
        this.promptSent = true;
        rebuild();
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
        return new Snapshot(phase, rawBannerText, mcp, selection, promptSent);
    }

    /** Rebuilds a startup card from a cached {@link Snapshot} in a single layout pass. */
    public static StartupInfoBubble fromSnapshot(Snapshot snapshot) {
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
        card.promptSent = snapshot.promptSent();
        card.rebuild();
        return card;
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
        cardFrame.setBaseColor(orElse(theme.noticeBackground(), theme.sunkenBackground()));
        card.removeAll();
        addHeader(theme);
        addSelection(theme);
        addMcp(theme);
        addContext(theme);
        addExtensions(theme);
        if (promptSent) {
            gap(8);
            card.add(statusRow(filledDot(grant(theme)),
                    NbBundle.getMessage(UIBundle.class, "StartupInfoBubble.PromptSent"), theme));
        }
        card.revalidate();
        card.repaint();
        revalidate();
    }

    private void addHeader(ColorTheme theme) {
        String title = switch (phase) {
            case STARTING -> NbBundle.getMessage(UIBundle.class, "StartupInfoBubble.Starting");
            case READY -> NbBundle.getMessage(UIBundle.class, "StartupInfoBubble.Ready");
            case NONE -> bannerLabel;
        };
        if (title == null) {
            return;
        }
        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(font().deriveFont(Font.BOLD, font().getSize() + 1f));
        titleLabel.setForeground(theme.foreground());
        card.getAccessibleContext().setAccessibleName(title);

        JPanel header = new RowPanel(new BorderLayout(8, 0));
        if (phase == Phase.READY) {
            titleLabel.setIcon(filledDot(grant(theme)));
            titleLabel.setIconTextGap(6);
        }
        header.add(titleLabel, BorderLayout.WEST);
        if (phase == Phase.STARTING) {
            JProgressBar bar = new JProgressBar();
            bar.setIndeterminate(true);
            bar.setBorderPainted(false);
            bar.setPreferredSize(new Dimension(56, 6));
            spinner = bar;
            JPanel spinnerSlot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            spinnerSlot.setOpaque(false);
            spinnerSlot.add(Box.createVerticalStrut(titleLabel.getPreferredSize().height));
            spinnerSlot.add(bar);
            header.add(spinnerSlot, BorderLayout.EAST);
        }
        card.add(header);
        if (phase != Phase.NONE && bannerLabel != null) {
            card.add(label(bannerLabel, small(), theme.secondary2()));
        }
    }

    private void addSelection(ColorTheme theme) {
        if (selection == null || selection.isEmpty()) {
            return;
        }
        List<String[]> rows = new ArrayList<>();
        addIfPresent(rows, "StartupInfoBubble.Agent", selection.agent());
        addIfPresent(rows, "StartupInfoBubble.Model", selection.model());
        addIfPresent(rows, "StartupInfoBubble.Level", selection.level());
        FontMetrics metrics = card.getFontMetrics(font());
        int labelWidth = rows.stream().mapToInt(row -> metrics.stringWidth(row[0])).max().orElse(0);
        gap(8);
        for (String[] row : rows) {
            JLabel name = label(row[0], font(), theme.secondary2());
            name.setPreferredSize(new Dimension(labelWidth, name.getPreferredSize().height));
            JLabel value = label(row[1], font(), theme.foreground());
            value.setToolTipText(row[1]);
            JPanel line = new RowPanel(new BorderLayout(12, 0));
            line.add(name, BorderLayout.WEST);
            line.add(value, BorderLayout.CENTER);
            card.add(line);
        }
    }

    private static void addIfPresent(List<String[]> rows, String labelKey, String value) {
        if (!isBlank(value)) {
            rows.add(new String[] {NbBundle.getMessage(UIBundle.class, labelKey), value});
        }
    }

    private void addMcp(ColorTheme theme) {
        if (mcp == null) {
            return;
        }
        gap(8);
        if (mcp.title() != null) {
            card.add(label(mcp.title(), font().deriveFont(Font.BOLD, font().getSize() - 1f), theme.secondary2()));
        }
        for (McpCardView.Row row : mcp.rows()) {
            card.add(switch (row.kind()) {
                case READY -> statusRow(filledDot(grant(theme)), row.text(), theme);
                case ATTENTION -> statusRow(attentionMarker(deny(theme)), row.text(), theme);
                case ACCEPTED -> chipRow(row.chips(), theme);
                case NOTE -> label(row.text(), font(), theme.foreground());
            });
        }
        if (mcp.footer() != null) {
            card.add(Box.createVerticalStrut(4));
            card.add(label(mcp.footer(), small(), theme.mutedForeground()));
        }
    }

    private void addContext(ColorTheme theme) {
        if (contextFiles.isEmpty()) {
            return;
        }
        gap(8);
        JLabel heading = label(NbBundle.getMessage(UIBundle.class, "StartupInfoBubble.Context"),
                small(), theme.secondary2());
        heading.setIcon(contextIcon(orElse(theme.secondary2(), muted(theme))));
        heading.setIconTextGap(5);
        card.add(heading);
        for (String file : contextFiles) {
            card.add(label("  \u2022 " + shortenPath(file), small(), theme.foreground()));
        }
    }

    private void addExtensions(ColorTheme theme) {
        if (extensions.isEmpty()) {
            return;
        }
        gap(8);
        JLabel heading = label(NbBundle.getMessage(UIBundle.class, "StartupInfoBubble.Extensions"),
                small(), theme.secondary2());
        heading.setIcon(extensionsIcon(orElse(theme.secondary2(), muted(theme))));
        heading.setIconTextGap(5);
        card.add(heading);
        for (String[] ext : extensions) {
            String text = "  \u2022 " + ext[0];
            if (ext.length > 1 && ext[1] != null && !ext[1].isEmpty()) {
                text += " (" + ext[1] + ")";
            }
            card.add(label(text, small(), theme.foreground()));
        }
    }

    // --- pieces ---

    private JComponent statusRow(Icon marker, String text, ColorTheme theme) {
        JPanel row = new RowPanel(new BorderLayout(6, 0));
        row.add(new JLabel(marker), BorderLayout.WEST);
        JLabel content = label(text, font(), theme.foreground());
        content.setToolTipText(text);
        row.add(content, BorderLayout.CENTER);
        return row;
    }

    /** A hollow dot and the accepted servers as chips that wrap instead of clipping. */
    private JComponent chipRow(List<String> names, ColorTheme theme) {
        JPanel chips = new RowPanel(new WrapLayout(FlowLayout.LEFT, 4, 2));
        for (String name : names) {
            JLabel chip = label(name, small(), theme.foreground());
            chip.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(muted(theme), 1, true),
                    new EmptyBorder(1, 6, 1, 6)));
            chips.add(chip);
        }
        JPanel row = new RowPanel(new BorderLayout(6, 0));
        JLabel dot = new JLabel(hollowDot(muted(theme)));
        int firstRowHeight = chips.getComponentCount() > 0
                ? chips.getComponent(0).getPreferredSize().height
                : card.getFontMetrics(small()).getHeight();
        dot.setBorder(new EmptyBorder(2, 0, 0, 0));
        dot.setPreferredSize(new Dimension(MARKER_SIZE, firstRowHeight + 2));
        JPanel dotSlot = new JPanel(new BorderLayout());
        dotSlot.setOpaque(false);
        dotSlot.add(dot, BorderLayout.NORTH);
        row.add(dotSlot, BorderLayout.WEST);
        row.add(chips, BorderLayout.CENTER);
        return row;
    }

    // --- vector markers (painted so missing font glyphs never show as tofu) ---

    private static Icon filledDot(Color color) {
        return paintedIcon(color, MARKER_SIZE, (g2, s) ->
                g2.fill(new Ellipse2D.Double(1.0, 1.0, s - 2.0, s - 2.0)));
    }

    private static Icon hollowDot(Color color) {
        return paintedIcon(color, MARKER_SIZE, (g2, s) -> {
            float stroke = 1.4f;
            double inset = 1.0 + stroke / 2.0;
            g2.setStroke(new BasicStroke(stroke));
            g2.draw(new Ellipse2D.Double(inset, inset, s - 2.0 * inset, s - 2.0 * inset));
        });
    }

    private static Icon attentionMarker(Color color) {
        return paintedIcon(color, MARKER_SIZE, (g2, s) -> {
            double cx = s / 2.0;
            g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Line2D.Double(cx, 1.2, cx, s * 0.56));
            g2.fill(new Ellipse2D.Double(cx - 0.95, s - 2.4, 1.9, 1.9));
        });
    }

    private static Icon contextIcon(Color color) {
        return paintedIcon(color, SECTION_ICON_SIZE, (g2, s) -> {
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D page = new Path2D.Double();
            page.moveTo(s * 0.18, s * 0.10);
            page.lineTo(s * 0.60, s * 0.10);
            page.lineTo(s * 0.82, s * 0.32);
            page.lineTo(s * 0.82, s * 0.90);
            page.lineTo(s * 0.18, s * 0.90);
            page.closePath();
            g2.draw(page);
            Path2D fold = new Path2D.Double();
            fold.moveTo(s * 0.60, s * 0.10);
            fold.lineTo(s * 0.60, s * 0.32);
            fold.lineTo(s * 0.82, s * 0.32);
            g2.draw(fold);
            g2.draw(new Line2D.Double(s * 0.33, s * 0.53, s * 0.67, s * 0.53));
            g2.draw(new Line2D.Double(s * 0.33, s * 0.72, s * 0.60, s * 0.72));
        });
    }

    private static Icon extensionsIcon(Color color) {
        return paintedIcon(color, SECTION_ICON_SIZE, (g2, s) -> {
            g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D top = new Path2D.Double();
            top.moveTo(s * 0.50, s * 0.10);
            top.lineTo(s * 0.88, s * 0.30);
            top.lineTo(s * 0.50, s * 0.50);
            top.lineTo(s * 0.12, s * 0.30);
            top.closePath();
            g2.draw(top);
            Path2D sides = new Path2D.Double();
            sides.moveTo(s * 0.12, s * 0.30);
            sides.lineTo(s * 0.12, s * 0.70);
            sides.lineTo(s * 0.50, s * 0.90);
            sides.lineTo(s * 0.88, s * 0.70);
            sides.lineTo(s * 0.88, s * 0.30);
            g2.draw(sides);
            g2.draw(new Line2D.Double(s * 0.50, s * 0.50, s * 0.50, s * 0.90));
        });
    }

    @FunctionalInterface
    private interface IconPainter {
        void paint(Graphics2D g2, int size);
    }

    private static Icon paintedIcon(Color color, int size, IconPainter painter) {
        Color ink = orElse(color, Color.GRAY);
        return new Icon() {
            @Override
            public int getIconWidth() {
                return size;
            }

            @Override
            public int getIconHeight() {
                return size;
            }

            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.translate(x, y);
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    g2.setColor(ink);
                    painter.paint(g2, size);
                } finally {
                    g2.dispose();
                }
            }
        };
    }

    private void gap(int height) {
        if (card.getComponentCount() > 0) {
            card.add(Box.createVerticalStrut(height));
        }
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

    private static Font small() {
        return font().deriveFont(Font.PLAIN, font().getSize() - 1f);
    }

    private static Color muted(ColorTheme theme) {
        return orElse(theme.mutedForeground(), Color.GRAY);
    }

    private static Color grant(ColorTheme theme) {
        return orElse(theme.permissionGrantFg(), new Color(0x2E, 0x8B, 0x57));
    }

    private static Color deny(ColorTheme theme) {
        return orElse(theme.permissionDenyFg(), new Color(0xC0, 0x39, 0x2B));
    }

    private static Color orElse(Color color, Color fallback) {
        return color != null ? color : fallback;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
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
        // Just show the filename
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash >= 0 && lastSlash < path.length() - 1) {
            return path.substring(lastSlash + 1);
        }
        return path;
    }

    /** Returns true if the text is a harness startup banner: an
     *  {@code <agent> v<version>} first line plus the Context/Extensions
     *  markers. */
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
