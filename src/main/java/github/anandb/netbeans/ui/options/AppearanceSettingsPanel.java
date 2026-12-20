package github.anandb.netbeans.ui.options;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.Arrays;
import java.util.Locale;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.openide.awt.ColorComboBox;
import org.openide.util.NbBundle;

import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.UIUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.IconPreviewManager;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Appearance page: icon preview, bubble/background colours and chat font controls.
 */
final class AppearanceSettingsPanel {

    private static final Logger LOG = Logger.from(AppearanceSettingsPanel.class);

    /** Starting width of the square user-icon preview; its height comes from the three rows. */
    private static final int PREVIEW_SIZE = 96;

    private final Runnable onChange;
    private final JPanel panel;
    private JLabel iconLabel;
    private JTextField iconPathField;
    private JButton iconBrowseButton;
    private JLabel iconPreviewLabel;
    private JPanel iconPreviewBox;
    private ColorComboBox userBubbleLightCombo;
    private ColorComboBox userBubbleDarkCombo;
    private ColorComboBox assistantBubbleLightCombo;
    private ColorComboBox assistantBubbleDarkCombo;
    private ColorComboBox chatBackgroundLightCombo;
    private ColorComboBox chatBackgroundDarkCombo;
    private JComboBox<String> chatFontFamilyCombo;
    private JComboBox<String> toolbarIconCombo;
    private JComboBox<String> chatFontCombo;
    private transient IconPreviewManager iconPreviewManager;
    private String previousIconPath;
    private int loadedToolbarIconSize;

    AppearanceSettingsPanel(Runnable onChange) {
        this.onChange = onChange;
        this.panel = buildPanel();
    }

    JPanel component() {
        return panel;
    }

    ColorComboBox userBubbleLightCombo() {
        return userBubbleLightCombo;
    }

    ColorComboBox userBubbleDarkCombo() {
        return userBubbleDarkCombo;
    }

    ColorComboBox assistantBubbleLightCombo() {
        return assistantBubbleLightCombo;
    }

    ColorComboBox assistantBubbleDarkCombo() {
        return assistantBubbleDarkCombo;
    }

    ColorComboBox chatBackgroundLightCombo() {
        return chatBackgroundLightCombo;
    }

    ColorComboBox chatBackgroundDarkCombo() {
        return chatBackgroundDarkCombo;
    }

    JComboBox<String> chatFontFamilyCombo() {
        return chatFontFamilyCombo;
    }

    JComboBox<String> chatFontCombo() {
        return chatFontCombo;
    }

    JComboBox<String> toolbarIconCombo() {
        return toolbarIconCombo;
    }

    JLabel iconPreviewLabel() {
        return iconPreviewLabel;
    }

    JPanel iconPreviewBox() {
        return iconPreviewBox;
    }

    JButton iconBrowseButton() {
        return iconBrowseButton;
    }

    JTextField iconPathField() {
        return iconPathField;
    }

    private JPanel buildPanel() {
        JPanel appearancePanel = OptionsUiSupport.createSectionPanel("LBL_AppearanceHeader");
        // Two independent columns: the form keeps one row rhythm, and the preview box no
        // longer stretches the first rows just because it spans them.
        appearancePanel.setLayout(new BorderLayout(8, 0));
        JPanel appearanceForm = new JPanel(new GridBagLayout());
        appearanceForm.setOpaque(false);
        appearancePanel.add(appearanceForm, BorderLayout.CENTER);
        int row = 0;

        iconLabel = new JLabel();
        iconLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_UserIcon"));
        iconLabel.setToolTipText(OptionsUiSupport.tooltip("TT_UserIcon"));
        appearanceForm.add(iconLabel, UIUtils.createGbc(0, row, 0.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        iconPathField = new JTextField(18);
        iconPreviewLabel = new JLabel();
        iconPreviewManager = new IconPreviewManager(iconPreviewLabel, iconPathField, PREVIEW_SIZE, onChange);
        iconPathField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyReleased(KeyEvent evt) {
                iconPreviewManager.updatePreview(iconPathField.getText());
                onChange.run();
            }
        });
        iconPathField.setToolTipText(OptionsUiSupport.tooltip("TT_UserIcon"));
        appearanceForm.add(iconPathField, UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 5)));

        iconBrowseButton = new JButton();
        iconBrowseButton.setText(NbBundle.getMessage(UIBundle.class, "BTN_Browse"));
        iconBrowseButton.setToolTipText(OptionsUiSupport.tooltip("TT_UserIcon"));
        iconBrowseButton.addActionListener(evt -> iconBrowseButtonActionPerformed());
        appearanceForm.add(iconBrowseButton, UIUtils.createGbc(2, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 5)));

        // The mock groups the avatar in its own titled box, so the preview reads as a picture
        // rather than a floating label next to the size controls. The box must be at least as
        // wide as its title (a TitledBorder clips at the box width) and the avatar keeps a
        // square of its own inside it, so the grid centres the label at its preferred size.
        iconPreviewBox = OptionsUiSupport.createSectionPanel("LBL_AvatarPreviewHeader");
        iconPreviewBox.setLayout(new GridBagLayout());
        iconPreviewBox.add(iconPreviewLabel);
        Insets boxInsets = iconPreviewBox.getInsets();
        Font titleFont = iconPreviewBox.getFont().deriveFont(Font.BOLD);
        int titleWidth = iconPreviewBox.getFontMetrics(titleFont)
                .stringWidth(NbBundle.getMessage(UIBundle.class, "LBL_AvatarPreviewHeader")) + 12;
        iconPreviewBox.setPreferredSize(new Dimension(
                Math.max(PREVIEW_SIZE + boxInsets.left + boxInsets.right, titleWidth),
                PREVIEW_SIZE + boxInsets.top + boxInsets.bottom));

        JPanel previewColumn = new JPanel(new BorderLayout());
        previewColumn.setOpaque(false);
        previewColumn.add(iconPreviewBox, BorderLayout.NORTH);
        appearancePanel.add(previewColumn, BorderLayout.EAST);
        row++;
        JLabel toolbarIconLabel = new JLabel(OptionsUiSupport.scopedLabel("LBL_ToolbarIconSize",
                PluginSettings.Effect.IDE_RESTART));
        toolbarIconLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ToolbarIconSize"));
        appearanceForm.add(toolbarIconLabel, UIUtils.createGbc(0, row, 0.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        toolbarIconCombo = new JComboBox<>(new String[]{"16", "24", "28", "32", "48"});
        toolbarIconCombo.setToolTipText(OptionsUiSupport.tooltip("TT_ToolbarIconSize"));
        toolbarIconCombo.setPrototypeDisplayValue("100");
        toolbarIconCombo.addActionListener(evt -> onChange.run());
        appearanceForm.add(toolbarIconCombo, UIUtils.createGbc(2, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 5)));

        row++;
        JLabel chatFontLabel = new JLabel(OptionsUiSupport.scopedLabel("LBL_ChatFontSize",
                PluginSettings.Effect.SESSION_RELOAD));
        chatFontLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ChatFontSize"));
        appearanceForm.add(chatFontLabel, UIUtils.createGbc(0, row, 0.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        chatFontCombo = new JComboBox<>(new String[]{"Inherited", "10", "11", "12", "13", "14", "16", "18", "20", "22", "24"});
        chatFontCombo.setToolTipText(OptionsUiSupport.tooltip("TT_ChatFontSize"));
        // "Inherited" is the widest value and the stored default, so it sets the width.
        chatFontCombo.setPrototypeDisplayValue("Inherited");
        chatFontCombo.addActionListener(evt -> onChange.run());
        appearanceForm.add(chatFontCombo, UIUtils.createGbc(2, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.EAST, new Insets(0, 0, 5, 5)));

        addColorHeaders(appearanceForm, ++row);
        userBubbleLightCombo = colorCombo("TT_UserBubbleLight",
                ColorTheme.configuredBubbleColor(true, false));
        userBubbleDarkCombo = colorCombo("TT_UserBubbleDark",
                ColorTheme.configuredBubbleColor(true, true));
        addColorRow(appearanceForm, ++row, "LBL_UserBubbleBackground",
                userBubbleLightCombo, userBubbleDarkCombo);
        assistantBubbleLightCombo = colorCombo("TT_AssistantBubbleLight",
                ColorTheme.configuredBubbleColor(false, false));
        assistantBubbleDarkCombo = colorCombo("TT_AssistantBubbleDark",
                ColorTheme.configuredBubbleColor(false, true));
        addColorRow(appearanceForm, ++row, "LBL_AssistantBubbleBackground",
                assistantBubbleLightCombo, assistantBubbleDarkCombo);
        chatBackgroundLightCombo = colorCombo("TT_ChatBackgroundLight",
                ColorTheme.configuredChatBackground(false));
        chatBackgroundDarkCombo = colorCombo("TT_ChatBackgroundDark",
                ColorTheme.configuredChatBackground(true));
        addColorRow(appearanceForm, ++row, "LBL_ChatBackground",
                chatBackgroundLightCombo, chatBackgroundDarkCombo);

        JLabel chatFontFamilyLabel = new JLabel(OptionsUiSupport.scopedLabel("LBL_ChatFontFamily",
                PluginSettings.Effect.SESSION_RELOAD));
        chatFontFamilyLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ChatFontFamily"));
        appearanceForm.add(chatFontFamilyLabel, UIUtils.createGbc(0, ++row, 0.0, 0,
                GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));
        chatFontFamilyCombo = new JComboBox<>(fontFamilyItems());
        chatFontFamilyCombo.setToolTipText(OptionsUiSupport.tooltip("TT_ChatFontFamily"));
        chatFontFamilyCombo.setPrototypeDisplayValue("SansSerif");
        chatFontFamilyCombo.addActionListener(evt -> onChange.run());
        GridBagConstraints familyGbc = UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5));
        familyGbc.gridwidth = 2;
        appearanceForm.add(chatFontFamilyCombo, familyGbc);
        return appearancePanel;
    }

    void load() {
        previousIconPath = PluginSettings.getCustomUserIcon();
        iconPathField.setText(previousIconPath);
        iconPreviewManager.updatePreview(iconPathField.getText());

        int currentSize = PluginSettings.getToolbarIconSize();
        toolbarIconCombo.setSelectedItem(String.valueOf(currentSize));
        loadedToolbarIconSize = toolbarIconCombo.getSelectedItem() != null
                ? Integer.parseInt(toolbarIconCombo.getSelectedItem().toString())
                : currentSize;

        int currentChatFont = PluginSettings.getChatFontSize();
        chatFontCombo.setSelectedItem(currentChatFont < 0 ? "Inherited" : String.valueOf(currentChatFont));
        selectColor(userBubbleLightCombo, PluginSettings.getUserBubbleBackgroundLight(),
                ColorTheme.configuredBubbleColor(true, false));
        selectColor(userBubbleDarkCombo, PluginSettings.getUserBubbleBackgroundDark(),
                ColorTheme.configuredBubbleColor(true, true));
        selectColor(assistantBubbleLightCombo, PluginSettings.getAssistantBubbleBackgroundLight(),
                ColorTheme.configuredBubbleColor(false, false));
        selectColor(assistantBubbleDarkCombo, PluginSettings.getAssistantBubbleBackgroundDark(),
                ColorTheme.configuredBubbleColor(false, true));
        selectColor(chatBackgroundLightCombo, PluginSettings.getChatBackgroundLight(),
                ColorTheme.configuredChatBackground(false));
        selectColor(chatBackgroundDarkCombo, PluginSettings.getChatBackgroundDark(),
                ColorTheme.configuredChatBackground(true));
        applyFontFamily(PluginSettings.getChatFontFamily());
    }

    /** Writes appearance controls; returns true when a visual setting changed. */
    boolean store() {
        String selectedSize = (String) toolbarIconCombo.getSelectedItem();
        if (selectedSize != null) {
            int sizeToSave = Integer.parseInt(selectedSize);
            if (sizeToSave != loadedToolbarIconSize) {
                PluginSettings.setToolbarIconSize(sizeToSave);
            }
            loadedToolbarIconSize = sizeToSave;
        }

        String selectedChatFont = (String) chatFontCombo.getSelectedItem();
        if (selectedChatFont != null) {
            PluginSettings.setChatFontSize("Inherited".equals(selectedChatFont)
                    ? -1 : Integer.parseInt(selectedChatFont));
        }
        PluginSettings.setCustomUserIcon(iconPathField.getText());

        String newIconPath = iconPathField.getText();
        String oldPath = previousIconPath != null ? previousIconPath : "";
        String newPath = newIconPath != null ? newIconPath : "";
        boolean iconChanged = !oldPath.equals(newPath);
        if (iconChanged) {
            LOG.info("User icon changed: {0} -> {1}", oldPath, newPath);
            previousIconPath = newPath;
        }
        return iconChanged || writeAppearanceSettings();
    }

    private void iconBrowseButtonActionPerformed() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("PNG Images (*.png)", "png"));
        chooser.setDialogTitle(NbBundle.getMessage(UIBundle.class, "TITLE_SelectIcon"));
        String currentPath = iconPathField.getText();
        if (!currentPath.isEmpty()) {
            File currentFile = new File(currentPath);
            if (currentFile.exists()) {
                chooser.setSelectedFile(currentFile);
            }
        }
        if (chooser.showOpenDialog(panel) == JFileChooser.APPROVE_OPTION) {
            String path = chooser.getSelectedFile().getAbsolutePath();
            iconPathField.setText(path);
            iconPreviewManager.updatePreview(path);
            onChange.run();
        }
    }

    /** Shared Light / Dark column headers above the three colour picker rows. */
    private static void addColorHeaders(JPanel panel, int row) {
        panel.add(new JLabel(), UIUtils.createGbc(0, row, 0.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));
        JPanel headers = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        headers.setOpaque(false);
        JLabel light = OptionsUiSupport.caption("LBL_Light");
        JLabel dark = OptionsUiSupport.caption("LBL_Dark");
        int comboWidth = 160;
        light.setPreferredSize(new Dimension(comboWidth, light.getPreferredSize().height));
        dark.setPreferredSize(new Dimension(comboWidth, dark.getPreferredSize().height));
        headers.add(light);
        headers.add(dark);
        GridBagConstraints gbc = UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 2, 5));
        gbc.gridwidth = 2;
        panel.add(headers, gbc);
    }

    /** One bubble type: label, then the light and dark colour pickers side by side. */
    private void addColorRow(JPanel panel, int row, String labelKey,
            ColorComboBox light, ColorComboBox dark) {
        JLabel label = new JLabel(OptionsUiSupport.scopedLabel(labelKey, PluginSettings.Effect.SESSION_RELOAD));
        panel.add(label, UIUtils.createGbc(0, row, 0.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        JPanel pickers = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        pickers.setOpaque(false);
        pickers.add(light);
        pickers.add(dark);
        GridBagConstraints gbc = UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5));
        gbc.gridwidth = 2;
        panel.add(pickers, gbc);
    }

    /**
     * NetBeans' own colour picker ({@link ColorComboBox}): a swatch, the colour's value and a
     * Custom entry that opens {@link javax.swing.JColorChooser}. The first entry is the default
     * (theme) colour, which stores no override.
     */
    private ColorComboBox colorCombo(String tooltipKey, Color themeColor) {
        ColorComboBox combo = new ColorComboBox(new Color[]{themeColor},
                new String[]{NbBundle.getMessage(UIBundle.class, "LBL_DefaultEntry")}, true);
        combo.setToolTipText(UIUtils.wrapTooltip(NbBundle.getMessage(UIBundle.class, tooltipKey)
                + "\n" + NbBundle.getMessage(UIBundle.class, "TT_ColorCombo")));
        combo.addActionListener(evt -> onChange.run());
        combo.setPreferredSize(new Dimension(160, combo.getPreferredSize().height));
        return combo;
    }

    /** Selects the stored colour, or the default entry when no override is stored. */
    private static void selectColor(ColorComboBox combo, String value, Color themeColor) {
        if (value == null || value.isBlank()) {
            combo.setSelectedColor(themeColor);
            return;
        }
        try {
            combo.setSelectedColor(Color.decode(value.trim()));
        } catch (NumberFormatException ignored) {
            // an unreadable stored value falls back to the theme colour
            combo.setSelectedColor(themeColor);
        }
    }

    /** The chosen colour as {@code #rrggbb}, or empty when the default entry is selected. */
    private static String selectedColorValue(ColorComboBox combo, Color themeColor) {
        Color selected = combo.getSelectedColor();
        if (selected == null || selected.equals(themeColor)) {
            return "";
        }
        return toHex(selected);
    }

    private static String toHex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    /** Installed font families, with "Inherited" first so the empty value is visible. */
    private static String[] fontFamilyItems() {
        String[] families = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getAvailableFontFamilyNames(Locale.ROOT);
        Arrays.sort(families);
        String[] items = new String[families.length + 1];
        items[0] = NbBundle.getMessage(UIBundle.class, "LBL_FontInherited");
        System.arraycopy(families, 0, items, 1, families.length);
        return items;
    }

    /** Selects the stored family, keeping an uninstalled one visible instead of resetting it. */
    private void applyFontFamily(String family) {
        if (family == null || family.isBlank()) {
            chatFontFamilyCombo.setSelectedIndex(0);
            return;
        }
        for (int i = 0; i < chatFontFamilyCombo.getItemCount(); i++) {
            if (family.equals(chatFontFamilyCombo.getItemAt(i))) {
                chatFontFamilyCombo.setSelectedIndex(i);
                return;
            }
        }
        chatFontFamilyCombo.addItem(family);
        chatFontFamilyCombo.setSelectedItem(family);
    }

    /** The chosen family, or an empty string for the "Inherited" row. */
    private String selectedFontFamily() {
        Object item = chatFontFamilyCombo.getSelectedItem();
        if (item == null || chatFontFamilyCombo.getSelectedIndex() == 0) {
            return "";
        }
        return item.toString();
    }

    /** Persists the five appearance overrides; returns true when any value changed. */
    private boolean writeAppearanceSettings() {
        Color userLightTheme = ColorTheme.configuredBubbleColor(true, false);
        Color userDarkTheme = ColorTheme.configuredBubbleColor(true, true);
        Color assistantLightTheme = ColorTheme.configuredBubbleColor(false, false);
        Color assistantDarkTheme = ColorTheme.configuredBubbleColor(false, true);
        String userLight = selectedColorValue(userBubbleLightCombo, userLightTheme);
        String userDark = selectedColorValue(userBubbleDarkCombo, userDarkTheme);
        String assistantLight = selectedColorValue(assistantBubbleLightCombo, assistantLightTheme);
        String assistantDark = selectedColorValue(assistantBubbleDarkCombo, assistantDarkTheme);
        String chatLight = selectedColorValue(chatBackgroundLightCombo,
                ColorTheme.configuredChatBackground(false));
        String chatDark = selectedColorValue(chatBackgroundDarkCombo,
                ColorTheme.configuredChatBackground(true));
        boolean changed = !userLight.equals(PluginSettings.getUserBubbleBackgroundLight())
                || !userDark.equals(PluginSettings.getUserBubbleBackgroundDark())
                || !assistantLight.equals(PluginSettings.getAssistantBubbleBackgroundLight())
                || !assistantDark.equals(PluginSettings.getAssistantBubbleBackgroundDark())
                || !chatLight.equals(PluginSettings.getChatBackgroundLight())
                || !chatDark.equals(PluginSettings.getChatBackgroundDark())
                || !selectedFontFamily().equals(PluginSettings.getChatFontFamily());
        PluginSettings.setUserBubbleBackgroundLight(userLight);
        PluginSettings.setUserBubbleBackgroundDark(userDark);
        PluginSettings.setAssistantBubbleBackgroundLight(assistantLight);
        PluginSettings.setAssistantBubbleBackgroundDark(assistantDark);
        PluginSettings.setChatBackgroundLight(chatLight);
        PluginSettings.setChatBackgroundDark(chatDark);
        PluginSettings.setChatFontFamily(selectedFontFamily());
        if (changed) {
            ThemeManager.reloadTheme();
            ThemeManager.clearFontCache();
            UIUtils.clearFontStackCache();
        }
        return changed;
    }
}
