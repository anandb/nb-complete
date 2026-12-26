package github.anandb.netbeans.ui.common;

import static org.openide.util.NbBundle.getMessage;


import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.GridBagConstraints;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.BorderLayout;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JTextArea;
import javax.swing.JToolTip;
import javax.swing.BoxLayout;
import javax.swing.JPanel;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;

import github.anandb.netbeans.pattern.TableCellSplitPattern;
import github.anandb.netbeans.pattern.TableSeparatorPattern;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.SystemLauncher;
import github.anandb.netbeans.support.XmlUtils;
import github.anandb.netbeans.ui.UIBundle;

import org.openide.filesystems.FileUtil;
import org.openide.util.ImageUtilities;
import org.openide.util.RequestProcessor;
import github.anandb.netbeans.ui.rendering.RaisedIcon;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.components.assistant.AttentionButton;
import github.anandb.netbeans.ui.platform.PlatformBridge;

// DSL-LEAF: factories are the swingtree replacement seam — createToolbarButton /
// createTextButton / createPanel / styleToolbarButton become UI.button(...) /
// UI.panel(...) literals. The 80+ call sites migrate via ComponentSpec builders in ui/spec/.
// NbPreferences preference cache (cachedUserIcon) stays imperative.
public class UIUtils {

    // --- font stacks (merged from FontStacks) --------------------------------
    // Override via the Options setting, then system properties (beanbot.* namespace).
    // IconResourceManager reads the same keys live, so the Swing chat font (user bubbles are
    // a JTextArea) follows them too.
    public static final String FONT_FAMILY_PROPERTY = "beanbot.font.family";
    public static final String MONO_FONT_FAMILY_PROPERTY = "beanbot.mono.font.family";

    private static final String FONT_OVERRIDE = System.getProperty(FONT_FAMILY_PROPERTY);
    private static final String MONO_OVERRIDE = System.getProperty(MONO_FONT_FAMILY_PROPERTY);

    public static final String FONT_STACK = FONT_OVERRIDE != null
            ? "'" + FONT_OVERRIDE + "'"
            : "sans-serif";

    public static final String MONO_STACK = MONO_OVERRIDE != null
            ? "'" + MONO_OVERRIDE + "'"
            : "monospace";
    // -------------------------------------------------------------------------

    /** Volatile: fontStackWithActual() also runs off the EDT (HTML export), and the
     *  two fields must publish as a consistent pair to the repaint thread. */
    private static volatile String cachedFontStack;
    private static volatile String cachedFontFamily;

    /** Immutable cache entry for the custom user icon. Holds path + size + icon
     *  atomically so a reader can never observe a mismatched (path, icon) pair. */
    private record UserIconCache(String path, int size, Icon icon) {}

    /** Cached custom user icon — avoids disk load + scale per user bubble.
     *  Invalidated by a PreferenceChangeListener on KEY_CUSTOM_USER_ICON. */
    private static volatile UserIconCache cachedUserIcon;

    /** Guards against concurrent background preloads of the same icon. */
    private static final AtomicBoolean userIconPreloading = new AtomicBoolean(false);

    /** Target tooltip line length in characters; the pixel width is derived from the LAF font. */
    private static final int TOOLTIP_CHARS = 85;

    /** Never wrap narrower than this, even if the LAF reports a tiny tooltip font. */
    private static final int MIN_TOOLTIP_WIDTH = 420;

    /** Tokens longer than this get zero-width breaks after path/word separators. */
    private static final int LONG_TOKEN_CHARS = 40;

    /** Swing's HTML view has no word-break, so long paths are broken after these characters. */
    private static final Pattern LONG_TOKEN = Pattern.compile("[^\\s<>]{" + LONG_TOKEN_CHARS + ",}");
    private static final char ZERO_WIDTH_SPACE = '\u200B';
    private static volatile Font cachedTooltipFont;
    private static volatile int cachedTooltipWidth;

    /**
     * Wraps a tooltip into HTML at roughly {@link #TOOLTIP_CHARS} columns. Values that
     * already start with {@code <html>} pass through untouched — nesting a second
     * {@code <body>} would drop the width. Newlines become line breaks, and long
     * unbroken tokens (paths, commands) get zero-width breaks because Swing's HTML
     * view cannot break a word.
     */
    public static String wrapTooltip(String raw) {
        if (raw == null || raw.isEmpty() || raw.startsWith("<html>")) {
            return raw;
        }
        String escaped = XmlUtils.escapeHtml(raw).replace("\n", "<br>");
        return "<html><body style='width:" + tooltipWidth() + "px'>"
                + breakLongTokens(escaped) + "</body></html>";
    }

    /** Inserts zero-width breaks into over-long tokens so Swing can wrap them. */
    private static String breakLongTokens(String text) {
        Matcher matcher = LONG_TOKEN.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 16);
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(breakToken(matcher.group())));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String breakToken(String token) {
        if (token.indexOf('&') >= 0 || token.indexOf(';') >= 0) {
            return token;
        }
        StringBuilder out = new StringBuilder(token.length() + 8);
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            out.append(c);
            boolean separator = c == '/' || c == '-' || c == '@' || c == '.';
            if (separator && i < token.length() - 1) {
                out.append(ZERO_WIDTH_SPACE);
            }
        }
        return out.toString();
    }

    /** Tooltip width in pixels, measured from the LAF tooltip font and cached per font. */
    private static int tooltipWidth() {
        Font font = UIManager.getFont("ToolTip.font");
        if (font == null) {
            font = UIManager.getFont("Label.font");
        }
        if (font != null && font.equals(cachedTooltipFont)) {
            return cachedTooltipWidth;
        }
        int charWidth = 7;
        if (font != null) {
            charWidth = Math.max(1, new JLabel().getFontMetrics(font).stringWidth("x"));
        }
        cachedTooltipFont = font;
        cachedTooltipWidth = Math.max(MIN_TOOLTIP_WIDTH, charWidth * TOOLTIP_CHARS);
        return cachedTooltipWidth;
    }

    /** CSS font-family stack that respects the override, then
     *  the NetBeans LAF font, then the generic fallback. */
    public static String fontStackWithActual() {
        String override = chatFontFamilyOverride();
        if (override != null) {
            return override.contains(" ") ? "'" + override + "'" : override;
        }
        String actual = ThemeManager.getFont().getFamily();
        if (actual == null || actual.isEmpty()) {
            return FONT_STACK;
        }
        if (actual.equals(cachedFontFamily) && cachedFontStack != null) {
            return cachedFontStack;
        }
        String quoted = actual.contains(" ") ? "'" + actual + "'" : actual;
        // NetBeans font > generic fallback
        cachedFontFamily = actual;
        cachedFontStack = quoted + ", " + FONT_STACK;
        return cachedFontStack;
    }

    /**
     * Effective chat font: the configured family and size, with the same inherited size
     * fallback the chat bubbles use ({@code theme font - 2}).
     */
    public static Font chatFont() {
        int configuredSize = PluginSettings.getChatFontSize();
        int size = configuredSize > 0 ? configuredSize : ThemeManager.getFont().getSize() - 2;
        String family = chatFontFamilyOverride();
        if (family != null) {
            return new Font(family, Font.PLAIN, size);
        }
        return ThemeManager.getFont().deriveFont(Font.PLAIN, (float) size);
    }

    /**
     * Effective chat font family: the system property wins over the Options setting, and
     * {@code null} means neither is set (the LAF family applies).
     */
    public static String chatFontFamilyOverride() {
        String family = System.getProperty(FONT_FAMILY_PROPERTY);
        if (family == null || family.isBlank()) {
            family = PluginSettings.getChatFontFamily();
        }
        return family == null || family.isBlank() ? null : family;
    }

    /** Drops the cached LAF font stack after the font-family setting changes. */
    public static void clearFontStackCache() {
        cachedFontFamily = null;
        cachedFontStack = null;
    }

    private static final Logger LOG = Logger.from(UIUtils.class);

    /** Icon preloading runs off the EDT. */
    private static final RequestProcessor ICON_RP = new RequestProcessor("ACP-UIIcons", 1);

    static {
        PlatformBridge.prefStoreSafe().addChangeListener(evt -> {
            if (PluginSettings.KEY_CUSTOM_USER_ICON.equals(evt.getKey())) {
                cachedUserIcon = null;
                userIconPreloading.set(false);
            }
        });
        // Preload any saved custom user icon on a background thread so it's
        // cached before the first user bubble renders (avoids EDT freeze).
        String savedPath = PluginSettings.getCustomUserIcon();
        if (savedPath != null && !savedPath.isEmpty()) {
            preloadUserIcon(savedPath, 44);
        }
    }

    private UIUtils() {}

    /** Standard toolbar-button tooltip placement: floats above the button, aligned to its left edge. */
    public static Point tooltipAboveButton(MouseEvent event, JComponent c) {
        Insets ins = c.getInsets();
        return new Point(ins.left, -c.getHeight() - 8);
    }

    public static JButton createToolbarButton(String iconName, String toolTip, ActionListener l) {
        return createToolbarButton(iconName, PluginSettings.getToolbarIconSize(), toolTip, l);
    }

    public static JButton createToolbarButton(String iconName, int iconSize, String toolTip, ActionListener l) {
        JButton btn = new JButton() {
            @Override
            public Point getToolTipLocation(MouseEvent event) {
                return tooltipAboveButton(event, this);
            }
        };
        styleIconButton(btn, ThemeManager.getIcon(iconName, iconSize), toolTip, l);
        return btn;
    }

    /** Shared icon/tooltip/disabled-icon styling for toolbar buttons. */
    private static void styleIconButton(AbstractButton btn, Icon icon, String toolTip, ActionListener l) {
        btn.setIcon(icon);
        if (icon != null) {
            btn.setDisabledIcon(ImageUtilities.createDisabledIcon(icon));
        }
        setToolTip(btn, toolTip);
        styleToolbarButton(btn);
        if (l != null) {
            btn.addActionListener(l);
        }
    }

    /**
     * Creates a latching toolbar button that shows one icon while released and another while
     * pressed, and can pulse once to announce a state change. The button carries no action
     * listener; callers register one, read {@link AbstractButton#isSelected()} to apply the
     * state change, and call {@link PulsingToggleButton#pulse()} when the pressed state is
     * meaningful.
     */
    public static PulsingToggleButton createToggleToolbarButton(String releasedIcon,
            String pressedIcon, String toolTip) {
        return createToggleToolbarButton(releasedIcon, pressedIcon, toolTip, 0);
    }

    /**
     * As above, but raises the released-state icon by {@code releasedRise} pixels for optical
     * centering (see {@link RaisedIcon}). The pressed icon is drawn as-is.
     */
    public static PulsingToggleButton createToggleToolbarButton(String releasedIcon,
            String pressedIcon, String toolTip, int releasedRise) {
        int iconSize = PluginSettings.getToolbarIconSize();
        Icon rawReleased = ThemeManager.getIcon(releasedIcon, iconSize);
        Icon pressed = ThemeManager.getIcon(pressedIcon, iconSize);
        Icon released = rawReleased;
        if (released != null && releasedRise > 0) {
            released = new RaisedIcon(released, releasedRise);
        }
        PulsingToggleButton btn = new PulsingToggleButton(released, pressed);
        // Mouse-driven by design: a focused toggle answers SPACE/ENTER, which
        // toggled break mode behind the user's back while a permission panel
        // was open. Non-focusable removes every keyboard path to it.
        btn.setFocusable(false);
        if (rawReleased != null) {
            Icon disabled = ImageUtilities.createDisabledIcon(rawReleased);
            if (disabled != null && releasedRise > 0) {
                disabled = new RaisedIcon(disabled, releasedRise);
            }
            btn.setDisabledIcon(disabled);
        }
        if (pressed != null) {
            btn.setDisabledSelectedIcon(ImageUtilities.createDisabledIcon(pressed));
        }
        setToolTip(btn, toolTip);
        styleToolbarButton(btn);
        btn.setContentAreaFilled(false);
        btn.setBorderPainted(false);
        return btn;
    }

    public static AttentionButton createAttentionToolbarButton(String iconName, int iconSize, String toolTip, ActionListener l) {
        AttentionButton btn = new AttentionButton();
        styleIconButton(btn, ThemeManager.getIcon(iconName, iconSize), toolTip, l);
        return btn;
    }

    public static JButton createTextButton(String text, ActionListener l) {
        return styleTextButton(new JButton(text), text, l);
    }

    /** Shared sizing/focus/accessible-name styling for text buttons. */
    private static JButton styleTextButton(JButton btn, String text, ActionListener l) {
        btn.setFocusPainted(false);
        btn.setMargin(new Insets(2, 12, 2, 12));
        btn.setPreferredSize(new Dimension(80, 32));
        setAccessibleName(btn, text);
        if (l != null) {
            btn.addActionListener(l);
        }
        return btn;
    }

    /**
     * Creates a text button whose tooltip is anchored above the cursor instead
     * of the default below-right position. Swing clamps it back on-screen near
     * window edges.
     */
    public static JButton createTextButton(String text, ActionListener l, boolean tooltipAboveCursor) {
        if (!tooltipAboveCursor) {
            return createTextButton(text, l);
        }
        JButton btn = new JButton(text) {
            @Override
            public Point getToolTipLocation(MouseEvent event) {
                // Sit just above the button. Do not use button height — a tall
                // Go button would park the tooltip a full extra row away.
                Insets ins = getInsets();
                JToolTip tip = createToolTip();
                tip.setTipText(getToolTipText());
                return new Point(ins.left, -tip.getPreferredSize().height - 4);
            }
        };
        return styleTextButton(btn, text, l);
    }

    public static void styleToolbarButton(AbstractButton btn) {
        btn.putClientProperty("JButton.buttonType", "toolBarButton");
        btn.setFocusPainted(false);
        btn.setRolloverEnabled(true);
        btn.setOpaque(false);
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        recalcToolbarButtonSize(btn);
    }

    /**
     * Main-window toolbar buttons let the LAF size them like NetBeans' own action buttons, so the
     * icon gaps match the neighbouring toolbars; the in-window rows keep the fixed icon+8 size.
     */
    public static void useLafToolbarSize(AbstractButton btn) {
        btn.setPreferredSize(null);
    }

    /** Recalculate the preferred size of a toolbar button based on its current
     *  icon and text. Call after setting icon or text on a styled toolbar button. */
    public static void recalcToolbarButtonSize(AbstractButton btn) {
        Icon icon = btn.getIcon();
        if (icon == null) {
            return;
        }
        int iw = icon.getIconWidth();
        int ih = icon.getIconHeight();
        String text = btn.getText();
        if (text != null && !text.isEmpty()) {
            FontMetrics fm = btn.getFontMetrics(btn.getFont());
            int textWidth = fm.stringWidth(text) + 8; // 4px gap each side
            btn.setPreferredSize(
                    new Dimension(iw + textWidth + 8, Math.max(ih + 8, fm.getHeight() + 8)));
        } else {
            btn.setPreferredSize(new Dimension(iw + 8, ih + 8));
        }
    }

    /** Sets the accessible name and description. */
    public static void setAccessible(Component c, String name, String description) {
        c.getAccessibleContext().setAccessibleName(name);
        c.getAccessibleContext().setAccessibleDescription(description);
    }

    /** Sets both the accessible name and description to the same text. */
    public static void setAccessibleName(Component c, String text) {
        setAccessible(c, text, text);
    }

    /** Sets the tooltip and mirrors it into the accessible name and description. */
    public static void setToolTip(JComponent c, String text) {
        c.setToolTipText(text);
        setAccessibleName(c, text);
    }

    /** Creates a label with an optional tooltip. */
    public static JLabel createLabel(String text, String toolTip) {
        JLabel label = new JLabel(text);
        if (toolTip != null) {
            label.setToolTipText(toolTip);
        }
        return label;
    }

    /** Creates a checkbox with optional tooltip and change callback. */
    public static JCheckBox createCheckBox(String text, String toolTip, Runnable onChange) {
        JCheckBox box = new JCheckBox(text);
        if (toolTip != null) {
            box.setToolTipText(toolTip);
        }
        if (onChange != null) {
            box.addActionListener(evt -> onChange.run());
        }
        return box;
    }

    /** Creates a menu item whose label is a {@code UIBundle} key. */
    public static JMenuItem createMenuItem(String labelKey, ActionListener action) {
        JMenuItem item = new JMenuItem(getMessage(UIBundle.class, labelKey));
        if (action != null) {
            item.addActionListener(action);
        }
        return item;
    }

    /** Creates a menu item with already-resolved text (not a bundle key). */
    public static JMenuItem createMenuItemWithText(String text, ActionListener action) {
        JMenuItem item = new JMenuItem(text);
        if (action != null) {
            item.addActionListener(action);
        }
        return item;
    }

    /** Enables word wrap on a text area. */
    public static void configureWrap(JTextArea area) {
        configureWrap(area, true);
    }

    /** Sets line wrap and word wrap on a text area. */
    public static void configureWrap(JTextArea area, boolean wrapStyleWord) {
        area.setLineWrap(true);
        area.setWrapStyleWord(wrapStyleWord);
    }

    /** Copies text to the system clipboard; {@code null} is a no-op. */
    public static void copyToClipboard(String text) {
        if (text == null) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    /** Delay before a copied-tip popup starts fading out (milliseconds). */
    private static final int COPY_POPUP_MS = 1200;

    /** Shows a brief tooltip-style popup above the anchor, fading out after a moment. */
    public static void showCopiedTip(Component anchor, String text) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        JLabel tip = new JLabel(text);
        tip.setOpaque(true);
        tip.setBackground(theme.isDark() ? new Color(0x2A2B33) : new Color(0xFFFFE1));
        tip.setForeground(theme.foreground());
        tip.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.bubbleBorder()),
                BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        Point p = anchor.getLocationOnScreen();
        int x = p.x + 16;
        int y = p.y - tip.getPreferredSize().height - 4;
        Popup popup = PopupFactory.getSharedInstance().getPopup(anchor, tip, x, y);
        popup.show();
        resetCopiedTipOpacity(tip);
        Timer fadeTimer = new Timer(COPY_POPUP_MS, e -> fadeOutCopiedTip(popup, tip));
        fadeTimer.setRepeats(false);
        fadeTimer.start();
    }

    /** Restores full opacity on the tip's window (PopupFactory may reuse it;
     *  a previously faded window would make the next tip start out faded). */
    private static void resetCopiedTipOpacity(Component content) {
        Window window = SwingUtilities.getWindowAncestor(content);
        if (window != null) {
            try {
                window.setOpacity(1.0f);
            } catch (UnsupportedOperationException e) {
                // translucency unsupported — leave as-is
            }
        }
    }

    /** Fades the copied-tip window out (where translucency is supported) and hides it. */
    private static void fadeOutCopiedTip(Popup popup, Component content) {
        Window window = SwingUtilities.getWindowAncestor(content);
        if (window == null) {
            popup.hide();
            return;
        }
        try {
            boolean translucent = !GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice()
                    .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.TRANSLUCENT);
            if (translucent) {
                popup.hide();
                return;
            }
        } catch (HeadlessException e) {
            popup.hide();
            return;
        }
        Timer fade = new Timer(30, null);
        final float[] alpha = {1.0f};
        fade.addActionListener(e -> {
            alpha[0] -= 0.12f;
            if (alpha[0] <= 0.05f) {
                fade.stop();
                window.setOpacity(1.0f);
                popup.hide();
            } else {
                window.setOpacity(alpha[0]);
            }
        });
        fade.start();
    }

    /** Blends {@code from} towards {@code to} by {@code ratio} (clamped to 0..1). */
    public static Color blend(Color from, Color to, double ratio) {
        double r = Math.max(0, Math.min(1, ratio));
        return new Color((int) Math.round(from.getRed() + (to.getRed() - from.getRed()) * r),
                (int) Math.round(from.getGreen() + (to.getGreen() - from.getGreen()) * r),
                (int) Math.round(from.getBlue() + (to.getBlue() - from.getBlue()) * r));
    }

    /** Black or white, whichever reads better on {@code background}. */
    public static Color contrastingForeground(Color background) {
        double luminance = 0.299 * background.getRed() + 0.587 * background.getGreen()
                + 0.114 * background.getBlue();
        return luminance > 150 ? Color.BLACK : Color.WHITE;
    }

    /** Opens a directory in the platform file manager, off the EDT; null or missing is a no-op. */
    public static void openInFileManager(Path directory) {
        if (directory == null) {
            return;
        }
        File dir = directory.toFile();
        // Desktop.open forks the file manager: local I/O that can stall, never on the EDT.
        SystemLauncher.launch("open directory in file manager", () -> {
            if (dir.isDirectory() && Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                try {
                    Desktop.getDesktop().open(dir);
                } catch (Exception ex) {
                    LOG.log(Level.WARNING, "Failed to open directory in file manager: {0}", ex);
                }
            }
        });
    }

    /**
     * Bundle message from {@link UIBundle}; shorthand for {@code NbBundle.getMessage(UIBundle.class, ...)}.
     * Zero-arg calls use the non-formatting overload so apostrophes in bundle text survive
     * (the varargs overload runs MessageFormat, which treats a lone apostrophe as a quote).
     */
    public static String msg(String key, Object... args) {
        return args.length == 0
                ? getMessage(UIBundle.class, key)
                : getMessage(UIBundle.class, key, args);
    }

    /** Panel with the given layout, already transparent. */
    public static JPanel transparentPanel(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    /** Box panel along the given axis ({@code BoxLayout.X_AXIS/Y_AXIS}), already transparent. */
    public static JPanel boxPanel(int axis) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, axis));
        panel.setOpaque(false);
        return panel;
    }

    /** Makes a button flat while leaving its colours, cursor and border to callers. */
    public static void flattenButton(AbstractButton btn) {
        btn.setContentAreaFilled(false);
        btn.setBorderPainted(false);
        btn.setFocusPainted(false);
    }

    /** Paints through a disposable copy of {@code g}. */
    public static void paintWith(Graphics g, Consumer<Graphics2D> body) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            body.accept(g2);
        } finally {
            g2.dispose();
        }
    }

    /** First descendant of {@code root} (depth-first) assignable to {@code type}, or null. */
    public static <T extends Component> T findChild(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof Container container) {
                T found = findChild(container, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Paints through an antialiased, disposable copy of {@code g}. */
    public static void paintAntialiased(Graphics g, Consumer<Graphics2D> body) {
        paintWith(g, g2 -> {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            body.accept(g2);
        });
    }

    /** Adds {@code file} (normalized) to {@code out} unless its absolute path was already seen. */
    public static void addUniqueFile(File file, Set<Path> seen, List<File> out) {
        File normalized = FileUtil.normalizeFile(file);
        Path key = normalized.toPath().toAbsolutePath().normalize();
        if (seen.add(key)) {
            out.add(normalized);
        }
    }

    /** Paints inside a square icon box at {@code paintIcon} call time. */
    public interface IconPainter {
        void paint(Graphics2D g2, int size);
    }

    /**
     * A square icon painted antialiased in {@code color} (gray when null) at the
     * origin, with pure stroke control so thin strokes stay crisp.
     */
    public static Icon paintedIcon(int size, Color color, IconPainter painter) {
        Color ink = color != null ? color : Color.GRAY;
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
                paintAntialiased(g, g2 -> {
                    g2.translate(x, y);
                    g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    g2.setColor(ink);
                    painter.paint(g2, size);
                });
            }
        };
    }

    public static JPanel createPanel(LayoutManager layout, boolean opaque, Color bg, Border border) {
        JPanel p = new JPanel(layout);
        p.setOpaque(opaque);
        if (bg != null) {
            p.setBackground(bg);
        }
        if (border != null) {
            p.setBorder(border);
        }
        return p;
    }

    public static JPanel createTransparentPanel(LayoutManager layout) {
        return createPanel(layout, false, null, null);
    }

    /** Creates the standard assistant-bubble content chrome used by chat
     *  bubbles: opaque, 0/10 gaps, assistant background, rounded line border. */
    public static JPanel createBubbleContentPanel() {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setOpaque(true);
        content.setBackground(theme.bubbleAssistant() != null ? theme.bubbleAssistant() : theme.sunkenBackground());
        content.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(theme.bubbleBorder() != null ? theme.bubbleBorder() : Color.LIGHT_GRAY, 1, true),
            BorderFactory.createEmptyBorder(16, 20, 16, 20)
        ));
        return content;
    }

    public static GridBagConstraints createGbc(int x, int y, double wx, double wy, int fill, int anchor, Insets insets) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = x;
        gbc.gridy = y;
        gbc.weightx = wx;
        gbc.weighty = wy;
        gbc.fill = fill;
        gbc.anchor = anchor;
        gbc.insets = insets != null ? insets : new Insets(0, 0, 0, 0);
        return gbc;
    }

    public static Icon loadUserIcon() {
        return loadUserIcon(37);
    }

    public static Icon loadUserIcon(int size) {
        String path = PluginSettings.getCustomUserIcon();
        if (path != null && !path.isEmpty()) {
            // Return cached icon if the path and size match (avoids disk load
            // + scale per user bubble on the EDT hot path).
            UserIconCache cache = cachedUserIcon;
            if (cache != null && path.equals(cache.path()) && size == cache.size()) {
                return cache.icon();
            }
            // Cache cold — kick off a background preload (ImageIO, NOT MediaTracker)
            // so the EDT never blocks. Return the default SVG icon for now; the
            // next render cycle after preload completes will pick up the cached
            // custom icon. This avoids a multi-second EDT freeze (MediaTracker
            // waitForID) when the image is large or on a slow filesystem.
            preloadUserIcon(path, size);
        }
        return ThemeManager.getIcon("user.svg", size);
    }

    /**
     * Loads and scales the custom user icon on a background thread using
     * {@link javax.imageio.ImageIO} (which decodes directly on the calling
     * thread, bypassing the AWT Toolkit's {@link java.awt.image.ImageFetcher}
     * pool entirely) and stores the result in the cache. Safe to call from the
     * EDT — it returns immediately. Idempotent: concurrent calls for the same
     * path are coalesced via an {@link AtomicBoolean} guard.
     * <p>
     * <b>Why ImageIO and not ImageIcon(path)?</b> ImageIcon(path) uses
     * {@link java.awt.MediaTracker} which delegates image decoding to the
     * Toolkit's ImageFetcher thread pool. That pool is limited (4 threads) and
     * shared across ALL image loads. If any image fetch is stuck on a dead
     * network connection (e.g. an HTTPS URL with no connect timeout), all
     * subsequent image loads — even local files — block indefinitely waiting
     * for an ImageFetcher thread to become available, freezing the EDT.
     * ImageIO.read(File) decodes synchronously on the current thread with no
     * ImageFetcher dependency. Scaling is done with Graphics2D.drawImage into a
     * pre-allocated BufferedImage (again, no ImageFetcher) rather than
     * Image.getScaledInstance, which also routes through the ImageFetcher pool.
     */
    static void preloadUserIcon(String path, int size) {
        if (path == null || path.isEmpty()) return;
        if (!userIconPreloading.compareAndSet(false, true)) return;
        ICON_RP.post(() -> {
            try {
                File file = new File(path);
                if (!file.exists()) return;
                BufferedImage img = ImageIO.read(file);
                if (img == null) {
                    LOG.info("Unsupported icon format (SVG?) at: {0}", path);
                    return;
                }
                // Scale with Graphics2D — NOT Image.getScaledInstance(), which
                // also routes through the ImageFetcher pool and would block if
                // the pool is starved by stuck network fetches.
                BufferedImage scaled = scaleSmooth(
                        img, size, size);
                // ImageIcon(BufferedImage) still calls MediaTracker internally,
                // but a BufferedImage is already fully decoded in memory so
                // waitForID returns instantly (no ImageFetcher needed).
                // Only publish if the path is still the configured one; otherwise
                // a preference change during preload would resurrect a stale icon.
                if (path.equals(PluginSettings.getCustomUserIcon())) {
                    cachedUserIcon = new UserIconCache(path, size, new ImageIcon(scaled));
                }
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Failed to load custom user icon", e);
            } finally {
                userIconPreloading.set(false);
            }
        });
    }

    /**
     * High-quality, aliasing-free image scaling using progressive area-averaging.
     * Repeatedly halves the source until it is within 2x of the target, then does
     * a final bicubic pass. This avoids the grainy/pixelated result of a single
     * aggressive bilinear downscale (the previous behavior) when shrinking a large
     * photo down to a small avatar.
     */
    public static BufferedImage scaleSmooth(BufferedImage src,
            int targetW, int targetH) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w == targetW && h == targetH) {
            return src;
        }
        BufferedImage current = src;
        boolean isTransparent = src.getColorModel().hasAlpha();
        // Progressively halve while EITHER dimension is more than 2x the target,
        // so each step uses bilinear (area-averaging) at a modest reduction ratio
        // even for wide-but-short or tall-but-narrow sources.
        while (w > targetW * 2 || h > targetH * 2) {
            int nw = Math.max(targetW, w / 2);
            int nh = Math.max(targetH, h / 2);
            BufferedImage next = new BufferedImage(
                    nw, nh, isTransparent
                            ? BufferedImage.TYPE_INT_ARGB
                            : BufferedImage.TYPE_INT_RGB);
            Graphics2D g = next.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(current, 0, 0, nw, nh, null);
            } finally {
                g.dispose();
            }
            current = next;
            w = nw;
            h = nh;
        }
        BufferedImage out = new BufferedImage(
                targetW, targetH, isTransparent
                        ? BufferedImage.TYPE_INT_ARGB
                        : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING,
                    RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(current, 0, 0, targetW, targetH, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    public static boolean isSeparatorRowLine(String line) {
        String content = line.trim();
        if (content.startsWith("|") && content.endsWith("|")) {
            if (content.length() < 2) {
                return false;
            }
            content = content.substring(1, content.length() - 1);
        }
        String[] cells = TableCellSplitPattern.split(content, -1);
        List<String> rowCells = new ArrayList<>();
        for (String cell : cells) {
            rowCells.add(cell.replace("\\|", "|"));
        }
        return isSeparatorRow(rowCells);
    }

    public static boolean isSeparatorRow(List<String> row) {
        for (String cell : row) {
            if (!TableSeparatorPattern.matches(cell)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Installs a key listener that wraps combo box selection around:
     * up arrow at the first item goes to the last, down arrow at the last goes to the first.
     * Only activates when the popup is not visible.
     */
    /**
     * WrappingComboBox wraps selection on up/down arrows:
     * up at first item → last, down at last item → first.
     * Overrides {@code processKeyEvent} to intercept before the UI's KeyHandler fires.
     */
    public static class WrappingComboBox<E> extends JComboBox<E> {
        private static final long serialVersionUID = 1L;

        @Override
        public void processKeyEvent(KeyEvent e) {
            if (e.getID() == KeyEvent.KEY_PRESSED) {
                int key = e.getKeyCode();
                int idx = getSelectedIndex();
                int count = getItemCount();
                if (key == KeyEvent.VK_UP && idx <= 0 && count >= 2) {
                    setSelectedIndex(count - 1);
                    e.consume();
                    return;
                } else if (key == KeyEvent.VK_DOWN && idx >= count - 1 && count >= 2) {
                    setSelectedIndex(0);
                    e.consume();
                    return;
                }
            }
            super.processKeyEvent(e);
        }
    }

    public static Color getBubbleBackground(ColorTheme theme, String type) {
        if (null == type) {
            return theme.sunkenBackground();
        } else return switch (type) {
            case "assistant" -> theme.bubbleAssistant();
            case "user" -> theme.bubbleUser();
            case "error" -> theme.errorBackground();
            case "info" -> theme.sunkenBackground();
            // Plugin-authored session cards share the dedicated notice tint, not the
            // permission color: a notice never asks for approval.
            case "notice" -> theme.noticeBackground() != null
                    ? theme.noticeBackground() : theme.sunkenBackground();
            default -> theme.sunkenBackground();
        };
    }

    // --- hoisted static borders (avoid per-component allocation) -------------
    public static final Border EMPTY_BORDER = new EmptyBorder(0, 0, 0, 0);
    public static final Border CODE_WRAPPER_BORDER = new EmptyBorder(8, 20, 8, 6);
    public static final Border COPY_BUTTON_BORDER = new EmptyBorder(2, 4, 2, 4);
    // -------------------------------------------------------------------------
}
