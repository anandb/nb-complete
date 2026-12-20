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
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.Timer;

import org.netbeans.api.options.OptionsDisplayer;
import org.openide.util.NbBundle;

import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.BrowserUtils;
import github.anandb.netbeans.ui.components.options.ACPOptionsPanelController;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.IconResourceManager;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.model.Harness;

/**
 * Onboarding bubble shown when no harness is configured. Lists every catalog
 * harness with its icon and detection status; found harnesses can be used
 * directly. A manual-configuration option opens the Assistant settings for
 * pointing the plugin at an arbitrary executable path.
 */
public class OnboardingBubble extends JPanel {
    private static final long serialVersionUID = 1L;

    /** Callback for "Use this harness": receives the harness id and the found path. */
    public interface SelectionCallback {
        void onUse(String harnessId, String path);
    }

    /** Delay before the copied-tip popup starts fading out (milliseconds). */
    private static final int COPY_POPUP_MS = 1200;


    private final SelectionCallback selectionCallback;

    /** Optional: dismisses the harness-chooser back to the chat. Non-null only
     *  when a harness is already configured (help-menu launch) — the
     *  first-install view must be non-dismissable. */
    private final Runnable dismissCallback;
    private final List<BinaryResolver.FoundBinary> foundBinaries;
    private final Map<String, JPanel> installPanels = new HashMap<>();
    private final JPanel rowsPanel;
    private final JPanel buttonsPanel;

    /**
     * Dismissable onboarding view.
     *
     * @param found harness binaries detected on this system (may be empty)
     * @param selectionCallback invoked when the user picks a found harness
     */
    public OnboardingBubble(List<BinaryResolver.FoundBinary> found,
            SelectionCallback selectionCallback) {
        this(found, selectionCallback, null);
    }

    /**
     * @param found harness binaries detected on this system (may be empty)
     * @param selectionCallback invoked when the user picks a found harness
     * @param dismissCallback invoked by the Close button; {@code null} hides
     *        the Close button (first-install view must be non-dismissable)
     */
    public OnboardingBubble(List<BinaryResolver.FoundBinary> found,
            SelectionCallback selectionCallback,
            Runnable dismissCallback) {
        this.selectionCallback = selectionCallback;
        this.dismissCallback = dismissCallback;
        this.foundBinaries = found;

        setLayout(new BorderLayout());
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        ColorTheme theme = ThemeManager.getCurrentTheme();
        JPanel content = UIUtils.createBubbleContentPanel();

        // Header: punchy title + single-line subtitle
        JPanel headerPanel = new JPanel();
        headerPanel.setOpaque(false);
        headerPanel.setLayout(new BoxLayout(headerPanel, BoxLayout.Y_AXIS));
        headerPanel.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        JLabel titleLabel = new JLabel(
                NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Title"));
        titleLabel.setFont(ThemeManager.getFont().deriveFont(Font.BOLD,
                ThemeManager.getFont().getSize() + 4f));
        titleLabel.setForeground(theme.foreground());
        titleLabel.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        String subtitleText = NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Subtitle",
                NbBundle.getMessage(UIBundle.class, "LBL_HarnessSelectionHint"));
        JTextAreaNoWrap subtitle = new JTextAreaNoWrap(subtitleText);
        subtitle.setForeground(theme.mutedForeground());
        subtitle.setBorder(BorderFactory.createEmptyBorder(2, 0, 10, 0));
        subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        headerPanel.add(titleLabel);
        headerPanel.add(subtitle);
        content.add(headerPanel, BorderLayout.NORTH);

        // Partition catalog harnesses into installed vs. uninstalled, alphabetical within
        // each group so the chooser does not depend on detection order. Partially
        // supported harnesses are held back into one collapsed section, installed or not.
        List<Harness> installed = new ArrayList<>();
        List<Harness> uninstalled = new ArrayList<>();
        List<Harness> limited = new ArrayList<>();
        for (Harness h : HarnessCatalog.ALL) {
            if (h.hasLimitedSupport()) {
                limited.add(h);
            } else if (findFoundBinary(h.id()) != null) {
                installed.add(h);
            } else {
                uninstalled.add(h);
            }
        }
        installed.sort(HarnessCatalog.BY_DISPLAY_NAME);
        uninstalled.sort(HarnessCatalog.BY_DISPLAY_NAME);
        limited.sort(HarnessCatalog.BY_DISPLAY_NAME);
        String activePath = BinaryResolver.findExecutablePathOrNull();
        String activeHarnessId = activePath != null ? activeHarnessIdFor(activePath) : null;

        // Grouped sections: active card, installed rows, uninstalled rows, note
        rowsPanel = new JPanel(new GridBagLayout());
        rowsPanel.setOpaque(false);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = GridBagConstraints.RELATIVE;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.NORTHWEST;
        gbc.insets = new Insets(0, 0, 12, 0);
        if (activePath != null) {
            rowsPanel.add(createActiveCard(activeHarnessId, activePath, theme), gbc);
        }
        List<Harness> switchable = new ArrayList<>();
        for (Harness h : installed) {
            if (!h.id().equals(activeHarnessId)) {
                switchable.add(h);
            }
        }
        rowsPanel.add(createSectionLabel(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Section.Installed", switchable.size()), theme), gbc);
        for (Harness harness : switchable) {
            rowsPanel.add(createInstalledRow(harness, false, theme), gbc);
        }
        rowsPanel.add(createSectionLabel(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Section.Uninstalled", uninstalled.size()), theme), gbc);
        for (Harness harness : uninstalled) {
            rowsPanel.add(createUninstalledRow(harness, theme), gbc);
        }
        JPanel limitedSection = createLimitedSection(limited, activeHarnessId, theme);
        if (limitedSection != null) {
            rowsPanel.add(limitedSection, gbc);
        }
        gbc.insets = new Insets(0, 0, 0, 0);
        rowsPanel.add(createPostActivationNote(theme), gbc);
        content.add(rowsPanel, BorderLayout.CENTER);

        // Buttons: manual configuration (gear icon) + restart
        buttonsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        buttonsPanel.setOpaque(false);
        JButton manualSetupBtn = new JButton(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Button.ManualSetup"));
        manualSetupBtn.setFocusPainted(false);
        manualSetupBtn.setIcon(ThemeManager.getIcon("settings.svg", 16));
        manualSetupBtn.setIconTextGap(6);
        manualSetupBtn.addActionListener(e -> OptionsDisplayer.getDefault()
                .open(ACPOptionsPanelController.OPTIONS_CATEGORY_ID));
        buttonsPanel.add(manualSetupBtn);
        if (dismissCallback != null) {
            JButton closeBtn = new JButton(NbBundle.getMessage(
                    UIBundle.class, "OnboardingBubble.Button.Close"));
            closeBtn.setFocusPainted(false);
            closeBtn.addActionListener(e -> dismissCallback.run());
            buttonsPanel.add(closeBtn);
        }

        JPanel outer = new JPanel(new BorderLayout(0, 8));
        outer.setOpaque(false);
        outer.add(content, BorderLayout.NORTH);
        outer.add(buttonsPanel, BorderLayout.SOUTH);
        add(outer, BorderLayout.CENTER);
    }

    /** Resolves the catalog id of the configured executable path via its binary basename. */
    private static String activeHarnessIdFor(String configuredPath) {
        String base = configuredPath == null ? "" : new File(configuredPath).getName().toLowerCase(Locale.ROOT);
        if (base.endsWith(".exe")) {
            base = base.substring(0, base.length() - 4);
        }
        Harness h = HarnessCatalog.byBinaryName(base);
        return h == HarnessCatalog.UNKNOWN ? null : h.id();
    }

    /** Section header label, e.g. "INSTALLED HARNESSES (6 Available)". */
    private static JLabel createSectionLabel(String text, ColorTheme theme) {
        JLabel label = new JLabel(text);
        label.setFont(ThemeManager.getFont().deriveFont(Font.BOLD));
        label.setForeground(theme.mutedForeground());
        label.setBorder(BorderFactory.createEmptyBorder(4, 0, 2, 0));
        return label;
    }

    /** Clickable section header for the collapsed limited-support group. */
    private static JButton createCollapsibleSectionHeader(String text, ColorTheme theme) {
        JButton header = new JButton(text);
        header.setFont(ThemeManager.getFont().deriveFont(Font.BOLD));
        header.setForeground(theme.mutedForeground());
        header.setBorder(BorderFactory.createEmptyBorder(4, 0, 2, 0));
        header.setBorderPainted(false);
        header.setContentAreaFilled(false);
        header.setFocusPainted(false);
        header.setHorizontalAlignment(SwingConstants.LEFT);
        header.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return header;
    }

    /**
     * Section for partially supported harnesses, expanded by default. Installed and
     * uninstalled harnesses share it so there is one rule: limited support stays out
     * of the main chooser's installed/available lists, but the user still sees it.
     * Returns {@code null} when there is nothing left to list.
     */
    private JPanel createLimitedSection(List<Harness> limited,
            String activeHarnessId, ColorTheme theme) {
        List<Harness> rows = new ArrayList<>();
        for (Harness harness : limited) {
            if (!harness.id().equals(activeHarnessId)) {
                rows.add(harness);
            }
        }
        if (rows.isEmpty()) {
            return null;
        }
        JPanel section = new JPanel(new BorderLayout(0, 4));
        section.setOpaque(false);
        String headerText = NbBundle.getMessage(UIBundle.class,
                "OnboardingBubble.Section.Limited", rows.size());
        JButton header = createCollapsibleSectionHeader("v " + headerText, theme);
        // One muted line so "limited" reads as a property of these harnesses, not the plugin.
        JTextAreaNoWrap scopeHint = new JTextAreaNoWrap(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Hint.LimitedSection"), 10f);
        scopeHint.setForeground(theme.mutedForeground());
        scopeHint.setBorder(BorderFactory.createEmptyBorder(2, 0, 4, 0));
        scopeHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel heading = new JPanel();
        heading.setOpaque(false);
        heading.setLayout(new BoxLayout(heading, BoxLayout.Y_AXIS));
        header.setAlignmentX(Component.LEFT_ALIGNMENT);
        heading.add(header);
        heading.add(scopeHint);
        JPanel rowContainer = new JPanel();
        rowContainer.setOpaque(false);
        rowContainer.setLayout(new BoxLayout(rowContainer, BoxLayout.Y_AXIS));
        rowContainer.setVisible(true);
        for (Harness harness : rows) {
            JPanel row = findFoundBinary(harness.id()) != null
                    ? createInstalledRow(harness, false, theme)
                    : createUninstalledRow(harness, theme);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            rowContainer.add(row);
            rowContainer.add(Box.createVerticalStrut(8));
        }
        header.addActionListener(e -> {
            boolean showing = !rowContainer.isVisible();
            rowContainer.setVisible(showing);
            header.setText((showing ? "v " : "> ") + headerText);
            revalidate();
            repaint();
        });
        section.add(heading, BorderLayout.NORTH);
        section.add(rowContainer, BorderLayout.CENTER);
        return section;
    }

    /** Harness name plus a "Limited" pill when the plugin's support is partial. */
    private static JPanel nameWithBadge(Harness harness, ColorTheme theme) {
        JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        line.setOpaque(false);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel name = new JLabel(harness.displayName());
        name.setFont(ThemeManager.getFont().deriveFont(Font.BOLD));
        name.setForeground(theme.foreground());
        line.add(name);
        if (harness.hasLimitedSupport()) {
            line.add(limitedBadge(harness, theme));
        }
        return line;
    }

    /** Muted, non-alarming pill; the word "Limited" carries the meaning without color. */
    private static JLabel limitedBadge(Harness harness, ColorTheme theme) {
        JLabel badge = new JLabel(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Badge.Limited"));
        badge.setFont(ThemeManager.getFont().deriveFont(Font.BOLD,
                Math.max(9f, ThemeManager.getFont().getSize() - 2f)));
        badge.setForeground(theme.mutedForeground());
        badge.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.bubbleBorder()),
                BorderFactory.createEmptyBorder(1, 5, 1, 5)));
        String limitations = harness.limitations();
        if (!limitations.isBlank()) {
            badge.setToolTipText(NbBundle.getMessage(UIBundle.class,
                    "OnboardingBubble.Hint.Limited", limitations));
        }
        return badge;
    }

    /** Prominent card for the currently configured harness with a disabled Active badge. */
    private JPanel createActiveCard(String harnessId, String path, ColorTheme theme) {
        Harness harness = harnessId != null ? HarnessCatalog.byId(harnessId) : HarnessCatalog.UNKNOWN;
        JPanel card = new JPanel(new BorderLayout(8, 4));
        card.setOpaque(true);
        card.setBackground(theme.isDark() ? new Color(0x2A2B33) : new Color(0xEDEDE8));
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.bubbleBorder()),
                BorderFactory.createEmptyBorder(10, 12, 10, 12)));
        card.add(createSectionLabel(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Section.Active"), theme), BorderLayout.NORTH);
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(harnessIconLabel(harness), BorderLayout.WEST);
        JPanel textPanel = new JPanel();
        textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
        textPanel.setOpaque(false);
        JLabel pathLabel = new JLabel(path);
        pathLabel.setFont(IconResourceManager.getMonospaceFont().deriveFont(11f));
        pathLabel.setForeground(theme.mutedForeground());
        textPanel.add(nameWithBadge(harness, theme));
        textPanel.add(pathLabel);
        row.add(textPanel, BorderLayout.CENTER);
        JButton activeBtn = new JButton(
                NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Badge.Active"));
        activeBtn.setIcon(ThemeManager.getIcon("check.svg", 14));
        activeBtn.setIconTextGap(6);
        activeBtn.setEnabled(false);
        activeBtn.setFocusPainted(false);
        row.add(activeBtn, BorderLayout.EAST);
        card.add(row, BorderLayout.CENTER);
        JPanel activation = createActivationPanel(harness, theme, false, true);
        if (activation != null) {
            card.add(activation, BorderLayout.SOUTH);
        } else {
            JLabel auth = new JLabel(NbBundle.getMessage(
                    UIBundle.class, "OnboardingBubble.AuthWarning"));
            auth.setIcon(ThemeManager.getIcon("info.svg", 13));
            auth.setIconTextGap(5);
            auth.setFont(ThemeManager.getFont().deriveFont(11f));
            auth.setForeground(theme.mutedForeground());
            auth.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
            card.add(auth, BorderLayout.SOUTH);
        }
        return card;
    }

    /** Installed row: disclosure triangle hides the path; Use button, or Active badge when current. */
    private JPanel createInstalledRow(Harness harness, boolean isActive, ColorTheme theme) {
        BinaryResolver.FoundBinary foundBinary = findFoundBinary(harness.id());
        String path = foundBinary != null ? foundBinary.path() : "";
        JPanel cell = new JPanel(new BorderLayout(0, 2));
        cell.setOpaque(false);
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        JLabel pathLabel = new JLabel(path);
        pathLabel.setFont(IconResourceManager.getMonospaceFont().deriveFont(11f));
        pathLabel.setForeground(theme.mutedForeground());
        pathLabel.setVisible(false);
        JButton disclosure = new JButton(">");
        disclosure.setFocusPainted(false);
        disclosure.setMargin(new Insets(0, 2, 0, 2));
        disclosure.setToolTipText(NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Hint.Expand"));
        disclosure.addActionListener(e -> {
            boolean showing = !pathLabel.isVisible();
            pathLabel.setVisible(showing);
            disclosure.setText(showing ? "v" : ">");
            disclosure.setToolTipText(NbBundle.getMessage(UIBundle.class,
                    showing ? "OnboardingBubble.Hint.Collapse" : "OnboardingBubble.Hint.Expand"));
            revalidate();
            repaint();
        });
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        left.setOpaque(false);
        left.add(disclosure);
        left.add(harnessIconLabel(harness));
        row.add(left, BorderLayout.WEST);
        JPanel textPanel = new JPanel();
        textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
        textPanel.setOpaque(false);
        textPanel.add(nameWithBadge(harness, theme));
        textPanel.add(pathLabel);
        JPanel activation = createActivationPanel(harness, theme, false, false);
        if (activation != null) {
            textPanel.add(activation);
        }
        row.add(textPanel, BorderLayout.CENTER);
        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btnPanel.setOpaque(false);
        if (isActive) {
            JButton activeBtn = new JButton(
                    NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Badge.Active"));
            activeBtn.setIcon(ThemeManager.getIcon("check.svg", 14));
            activeBtn.setIconTextGap(6);
            activeBtn.setEnabled(false);
            activeBtn.setFocusPainted(false);
            btnPanel.add(activeBtn);
        } else {
            JButton useBtn = new JButton(NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Button.Use"));
            useBtn.setFocusPainted(false);
            useBtn.setIcon(ThemeManager.getIcon("check.svg", 14));
            useBtn.setIconTextGap(6);
            String id = harness.id();
            useBtn.addActionListener(e -> {
                disableButtons();
                if (selectionCallback != null) {
                    selectionCallback.onUse(id, path);
                }
            });
            btnPanel.add(useBtn);
        }
        row.add(btnPanel, BorderLayout.EAST);
        cell.add(row, BorderLayout.NORTH);
        return cell;
    }

    /** Uninstalled row: Get Plugin button toggles the copy-command install panel. */
    private JPanel createUninstalledRow(Harness harness, ColorTheme theme) {
        JPanel cell = new JPanel(new BorderLayout(0, 2));
        cell.setOpaque(false);
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(harnessIconLabel(harness), BorderLayout.WEST);
        row.add(nameWithBadge(harness, theme), BorderLayout.CENTER);
        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btnPanel.setOpaque(false);
        JButton installBtn = new JButton(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Button.GetPlugin"));
        installBtn.setFocusPainted(false);
        installBtn.setIcon(ThemeManager.getIcon("download.svg", 14));
        installBtn.setIconTextGap(6);
        styleSecondaryButton(installBtn, theme);
        btnPanel.add(installBtn);
        row.add(btnPanel, BorderLayout.EAST);
        cell.add(row, BorderLayout.NORTH);
        JPanel installPanel = createInstallPanel(harness, theme);
        installPanel.setVisible(false);
        installPanels.put(harness.id(), installPanel);
        cell.add(installPanel, BorderLayout.CENTER);
        installBtn.addActionListener(e -> {
            boolean showing = installPanel.isVisible();
            hideAllInstallPanels();
            installPanel.setVisible(!showing);
            revalidate();
            repaint();
        });
        return cell;
    }

    /**
     * Per-harness sign-in guidance: a copyable command chip plus the CLI's hint,
     * and — in an install panel — the PATH/restart caveat. Returns {@code null}
     * when the harness has no guidance (and no title is requested).
     */
    private JPanel createActivationPanel(Harness harness, ColorTheme theme,
            boolean afterInstall, boolean withTitle) {
        HarnessCatalog.Activation activation = HarnessCatalog.activation(harness.id());
        if (withTitle == false && activation.hint().isBlank() && activation.hasCommand() == false) {
            return null;
        }
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setBorder(BorderFactory.createEmptyBorder(withTitle ? 8 : 2, 0, 0, 0));
        if (withTitle) {
            JLabel title = new JLabel(NbBundle.getMessage(
                    UIBundle.class, "OnboardingBubble.Activation.BeforeFirstChat"));
            title.setFont(ThemeManager.getFont().deriveFont(Font.BOLD, 11f));
            title.setForeground(theme.foreground());
            title.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(title);
        }
        if (activation.hasCommand()) {
            JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            line.setOpaque(false);
            line.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel prompt = new JLabel(NbBundle.getMessage(
                    UIBundle.class, "OnboardingBubble.Activation.SignIn"));
            prompt.setFont(ThemeManager.getFont().deriveFont(11f));
            prompt.setForeground(theme.mutedForeground());
            line.add(prompt);
            line.add(createCommandChip(activation.command(), theme));
            panel.add(line);
        }
        if (!activation.hint().isBlank()) {
            JTextAreaNoWrap hint = new JTextAreaNoWrap(activation.hint(), 10f);
            hint.setForeground(theme.mutedForeground());
            hint.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
            hint.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(hint);
        }
        if (afterInstall) {
            JTextAreaNoWrap restart = new JTextAreaNoWrap(NbBundle.getMessage(
                    UIBundle.class, "OnboardingBubble.Activation.AfterInstall"), 10f);
            restart.setForeground(theme.mutedForeground());
            restart.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
            restart.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(restart);
        }
        return panel;
    }

    /** Monospace command chip that copies the command when clicked. */
    private JLabel createCommandChip(String command, ColorTheme theme) {
        JLabel chip = new JLabel(command);
        chip.setFont(IconResourceManager.getMonospaceFont().deriveFont(10f));
        chip.setForeground(theme.isDark() ? new Color(0xA1EFE4) : new Color(0x0B6E4F));
        chip.setOpaque(true);
        chip.setBackground(theme.isDark() ? new Color(0x1A1B26) : new Color(0xF0F0F0));
        chip.setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
        chip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        chip.setToolTipText(NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Hint.Copy"));
        chip.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                copyCommand(chip, command);
            }
        });
        return chip;
    }

    /** Collapsible post-activation note: pre-authenticated environment/CLI + IDE restart. */
    private JPanel createPostActivationNote(ColorTheme theme) {
        JPanel note = new JPanel(new BorderLayout(4, 4));
        note.setOpaque(true);
        note.setBackground(theme.isDark() ? new Color(0x2A2B33) : new Color(0xF5F3EC));
        note.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.bubbleBorder()),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        JButton header = new JButton(
                NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Note") + "  "
                + NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Note.Title"));
        header.setIcon(ThemeManager.getIcon("warning.svg", 14));
        header.setIconTextGap(6);
        header.setFocusPainted(false);
        header.setHorizontalAlignment(JButton.LEFT);
        header.setContentAreaFilled(false);
        header.setBorderPainted(false);
        JTextAreaNoWrap body = new JTextAreaNoWrap(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Note.Body"));
        body.setForeground(theme.mutedForeground());
        body.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 0));
        body.setVisible(true);
        header.addActionListener(e -> {
            body.setVisible(!body.isVisible());
            revalidate();
            repaint();
        });
        note.add(header, BorderLayout.NORTH);
        note.add(body, BorderLayout.CENTER);
        return note;
    }

    /** Theme-aware harness icon label with generic fallback. */
    private static JLabel harnessIconLabel(Harness harness) {
        Icon icon = ThemeManager.getIcon(harness.iconBase() + ".svg", 32);
        if (icon == null) {
            icon = ThemeManager.getIcon("agent.svg", 32);
        }
        JLabel label = new JLabel(icon);
        label.setVerticalAlignment(JLabel.TOP);
        return label;
    }

    /** Show-and-copy install panel: per-OS command, copy-on-click, prerequisites note,
     *  and a documentation link. Hidden by default; toggled by the Install button. */
    private JPanel createInstallPanel(Harness harness, ColorTheme theme) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        // Indent to align with the harness name (icon width + row gap) and add
        // breathing room above the command.
        panel.setBorder(BorderFactory.createEmptyBorder(10, 40, 4, 0));

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String cmd = os.contains("win") ? harness.installWindows()
                : os.contains("mac") ? harness.installMac()
                : harness.installLinux();

        // Command line with copy-on-click
        Color cmdBg = theme.isDark() ? new Color(0x1A1B26) : new Color(0xF0F0F0);
        Color cmdFg = theme.isDark() ? new Color(0xA1EFE4) : new Color(0x333333);
        JLabel cmdLabel = new JLabel("$ " + cmd);
        cmdLabel.setFont(IconResourceManager.getMonospaceFont());
        cmdLabel.setForeground(cmdFg);
        cmdLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        cmdLabel.setToolTipText(NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Hint.Copy"));
        JPanel cmdPanel = new JPanel(new BorderLayout());
        cmdPanel.setOpaque(true);
        cmdPanel.setBackground(cmdBg);
        cmdPanel.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        cmdPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        cmdPanel.add(cmdLabel, BorderLayout.CENTER);
        cmdPanel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        // Listener on BOTH the panel and the label: mouse events are delivered
        // to the deepest component under the cursor, so clicks on the command
        // text itself would never reach a panel-only listener.
        MouseAdapter copyOnClick = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                copyCommand(cmdLabel, cmd);
            }
        };
        cmdPanel.addMouseListener(copyOnClick);
        cmdLabel.addMouseListener(copyOnClick);
        panel.add(cmdPanel);

        if (!harness.prerequisites().isBlank()) {
            JTextAreaNoWrap prereq = new JTextAreaNoWrap(harness.prerequisites(), 10f);
            prereq.setForeground(theme.mutedForeground());
            prereq.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
            prereq.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(prereq);
        }

        JPanel activation = createActivationPanel(harness, theme, true, true);
        if (activation != null) {
            panel.add(activation);
        }

        // Model-in-settings note, shown only once the user picks a harness
        // that has no in-session model choice (the "Use" path shows the
        // equivalent message in a dialog).
        if (harness.requiresModelInSettings()) {
            String key = HarnessCatalog.GEMINI.id().equals(harness.id())
                    ? "MSG_GeminiDefaultModel" : "MSG_ModelRequiredInSettingsOnboarding";
            JTextAreaNoWrap modelHint = new JTextAreaNoWrap(
                    NbBundle.getMessage(UIBundle.class, key,
                            harness.displayName()), 10f);
            modelHint.setForeground(theme.mutedForeground());
            modelHint.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
            modelHint.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(modelHint);
        }

        JButton docsBtn = new JButton(NbBundle.getMessage(
                UIBundle.class, "OnboardingBubble.Button.Docs"));
        docsBtn.setFocusPainted(false);
        docsBtn.addActionListener(e ->
                BrowserUtils.openOrCopyUrl(harness.docsUrl(), null, null));
        JPanel docsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        docsRow.setOpaque(false);
        docsRow.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        docsRow.add(docsBtn);
        panel.add(docsRow);
        return panel;
    }

    /** Collapses every open install panel. */
    private void hideAllInstallPanels() {
        for (JPanel p : installPanels.values()) {
            p.setVisible(false);
        }
    }

    /** Copies the command to the clipboard and shows a tooltip-style popup
     *  near the command that fades out after a moment. */
    private void copyCommand(JLabel label, String command) {
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(command), null);
        showCopiedTip(label);
    }

    /** Shows a brief "Copied to clipboard" tooltip-style popup next to the
     *  given anchor, fading out after a moment. */
    private void showCopiedTip(Component anchor) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        JLabel tip = new JLabel(NbBundle.getMessage(UIBundle.class, "OnboardingBubble.Copied"));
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
        resetOpacity(tip);
        Timer fadeTimer = new Timer(COPY_POPUP_MS, e -> fadeOutAndHide(popup, tip));
        fadeTimer.setRepeats(false);
        fadeTimer.start();
    }

    /** Restores full opacity on the tip's window (PopupFactory may reuse it;
     *  a previously faded window would make the next tip start out faded). */
    private static void resetOpacity(Component content) {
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
    private static void fadeOutAndHide(Popup popup, Component content) {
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

    private BinaryResolver.FoundBinary findFoundBinary(String harnessId) {
        for (BinaryResolver.FoundBinary fb : foundBinaries) {
            if (fb.harnessId().equals(harnessId)) {
                return fb;
            }
        }
        return null;
    }

    /** Disables all action buttons so the user cannot trigger actions twice. */
    private void disableButtons() {
        if (buttonsPanel != null) {
            for (Component c : buttonsPanel.getComponents()) {
                c.setEnabled(false);
            }
        }
        hideAllInstallPanels();
        setButtonsEnabledRecursive(rowsPanel, false);
    }

    private static void setButtonsEnabledRecursive(Component c, boolean enabled) {
        if (c instanceof JButton btn) {
            btn.setEnabled(enabled);
        } else if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                setButtonsEnabledRecursive(child, enabled);
            }
        }
    }

    /** Styles a button as secondary action: subtle border + hover tint, matching
     *  the Use button's icon+text treatment but without filled brand color. */
    private static void styleSecondaryButton(JButton btn, ColorTheme theme) {
        Color border = theme.isDark() ? new Color(0x5A5A5A) : new Color(0xCCCCCC);
        Color fg = theme.foreground();
        Color hoverBg = theme.isDark() ? new Color(0x2A2A2A) : new Color(0xF5F5F5);
        Color hoverBorder = theme.isDark() ? new Color(0x7A7A7A) : new Color(0x999999);
        btn.setForeground(fg);
        btn.setOpaque(true);
        btn.setBackground(theme.isDark() ? new Color(0x1E1E1E) : Color.WHITE);
        btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(border, 1),
                BorderFactory.createEmptyBorder(6, 14, 6, 14)));
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btn.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) {
                btn.setBackground(hoverBg);
                btn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(hoverBorder, 1),
                        BorderFactory.createEmptyBorder(6, 14, 6, 14)));
            }

            @Override public void mouseExited(MouseEvent e) {
                btn.setBackground(theme.isDark() ? new Color(0x1E1E1E) : Color.WHITE);
                btn.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(border, 1),
                        BorderFactory.createEmptyBorder(6, 14, 6, 14)));
            }
        });
    }

    /** Non-wrapping small JTextArea used for body text. */
    private static final class JTextAreaNoWrap extends JTextArea {
        private static final long serialVersionUID = 1L;

        JTextAreaNoWrap(String text) {
            this(text, ThemeManager.getFont().getSize() + 1f);
        }

        JTextAreaNoWrap(String text, float fontSize) {
            super(text);
            setLineWrap(true);
            setWrapStyleWord(true);
            setEditable(false);
            setOpaque(false);
            setFocusable(false);
            setBorder(BorderFactory.createEmptyBorder(10, 0, 10, 0));
            setFont(ThemeManager.getFont().deriveFont(Font.PLAIN, fontSize));
            setForeground(ThemeManager.getCurrentTheme().foreground());
        }
    }
}
