package github.anandb.netbeans.ui.components.options;

import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;

import javax.swing.JCheckBox;
import javax.swing.JPanel;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;

/**
 * IDE Extensions and Context Actions pages: feature toggles and editor context-menu actions.
 */
final class ExtensionsSettingsPanel {

    private final Runnable onChange;
    private final JPanel extensionsPage;
    private final JPanel contextActionsPage;
    private JCheckBox markdownProjectCheckbox;
    private JCheckBox taskRepositoryCheckbox;
    private JCheckBox miniAssistantCheckbox;
    private JCheckBox diffIdeFontCheckbox;
    private JCheckBox gitFirstNameCheckbox;
    private JCheckBox sortLinesCheckbox;
    private JCheckBox compactJsonCheckbox;
    private JCheckBox searchWebCheckbox;
    private JCheckBox showAnnotationsCheckbox;
    private JCheckBox viewFileHistoryCheckbox;
    private JCheckBox stashDiffCheckbox;
    private JCheckBox quickJumpCheckbox;
    private JCheckBox copyAllItemsCheckbox;

    ExtensionsSettingsPanel(Runnable onChange) {
        this.onChange = onChange;
        this.extensionsPage = buildExtensionsPanel();
        this.contextActionsPage = buildContextActionsPage();
    }

    JPanel component() {
        return extensionsPage;
    }

    JPanel contextActionsComponent() {
        return contextActionsPage;
    }

    JCheckBox diffIdeFontCheckbox() {
        return diffIdeFontCheckbox;
    }

    private JPanel buildExtensionsPanel() {
        JPanel actionsPanel = OptionsUiSupport.createSectionPanel("LBL_FeaturesHeader");
        actionsPanel.setLayout(new GridBagLayout());

        markdownProjectCheckbox = new JCheckBox();
        markdownProjectCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_EnableMarkdownProject"));
        markdownProjectCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_EnableMarkdownProject"));
        markdownProjectCheckbox.addActionListener(evt -> onChange.run());
        actionsPanel.add(markdownProjectCheckbox, UIUtils.createGbc(0, 0, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        taskRepositoryCheckbox = new JCheckBox();
        taskRepositoryCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_EnableTaskRepository"));
        taskRepositoryCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_EnableTaskRepository"));
        taskRepositoryCheckbox.addActionListener(evt -> onChange.run());
        actionsPanel.add(taskRepositoryCheckbox, UIUtils.createGbc(0, 1, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        miniAssistantCheckbox = new JCheckBox();
        miniAssistantCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_EnableMiniAssistant"));
        miniAssistantCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_EnableMiniAssistant"));
        miniAssistantCheckbox.addActionListener(evt -> onChange.run());
        actionsPanel.add(miniAssistantCheckbox, UIUtils.createGbc(0, 2, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        diffIdeFontCheckbox = new JCheckBox();
        diffIdeFontCheckbox.setText(OptionsUiSupport.scopedLabel("LBL_DiffIdeFont",
                PluginSettings.Effect.IDE_RESTART));
        diffIdeFontCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_DiffIdeFont"));
        diffIdeFontCheckbox.addActionListener(evt -> onChange.run());
        actionsPanel.add(diffIdeFontCheckbox, UIUtils.createGbc(0, 3, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));

        gitFirstNameCheckbox = new JCheckBox();
        gitFirstNameCheckbox.setText(NbBundle.getMessage(UIBundle.class, "LBL_EnableGitFirstName"));
        gitFirstNameCheckbox.setToolTipText(OptionsUiSupport.tooltip("TT_EnableGitFirstName"));
        gitFirstNameCheckbox.addActionListener(evt -> onChange.run());
        actionsPanel.add(gitFirstNameCheckbox, UIUtils.createGbc(0, 4, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 0)));
        return actionsPanel;
    }

    /** The editor context-menu toggles, shown inline instead of behind a Configure dialog. */
    private JPanel buildContextActionsPage() {
        JPanel panel = OptionsUiSupport.createSectionPanel("LBL_ContextActionsHeader");
        panel.setLayout(new GridBagLayout());
        int row = 0;
        sortLinesCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, sortLinesCheckbox,
                "LBL_ActionSortLines", "TT_SortLines", onChange);
        compactJsonCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, compactJsonCheckbox,
                "LBL_ActionCompactJson", "TT_CompactJson", onChange);
        searchWebCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, searchWebCheckbox,
                "LBL_ActionSearchWeb", "TT_SearchWeb", onChange);
        showAnnotationsCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, showAnnotationsCheckbox,
                "LBL_ActionShowAnnotations", "TT_ShowAnnotations", onChange);
        viewFileHistoryCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, viewFileHistoryCheckbox,
                "LBL_ActionViewFileHistory", "TT_ViewFileHistory", onChange);
        stashDiffCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, stashDiffCheckbox,
                "LBL_ActionStashDiff", "TT_StashDiff", onChange);
        quickJumpCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row++, quickJumpCheckbox,
                "LBL_ActionQuickJump", "TT_QuickJump", onChange);
        copyAllItemsCheckbox = new JCheckBox();
        OptionsUiSupport.addActionToggle(panel, row, copyAllItemsCheckbox,
                "LBL_ActionCopyAllItems", "TT_CopyAllItems", onChange);
        return panel;
    }

    void load() {
        markdownProjectCheckbox.setSelected(PluginSettings.isMarkdownProjectEnabled());
        taskRepositoryCheckbox.setSelected(PluginSettings.isTaskRepositoryEnabled());
        miniAssistantCheckbox.setSelected(PluginSettings.isMiniAssistantEnabled());
        diffIdeFontCheckbox.setSelected(PluginSettings.isDiffIdeFontEnabled());
        gitFirstNameCheckbox.setSelected(PluginSettings.isGitAnnotationsFirstName());

        sortLinesCheckbox.setSelected(PluginSettings.isSortLinesEnabled());
        compactJsonCheckbox.setSelected(PluginSettings.isCompactJsonEnabled());
        searchWebCheckbox.setSelected(PluginSettings.isSearchWebEnabled());
        showAnnotationsCheckbox.setSelected(PluginSettings.isShowAnnotationsEnabled());
        viewFileHistoryCheckbox.setSelected(PluginSettings.isViewFileHistoryEnabled());
        stashDiffCheckbox.setSelected(PluginSettings.isStashDiffEnabled());
        quickJumpCheckbox.setSelected(PluginSettings.isQuickJumpEnabled());
        copyAllItemsCheckbox.setSelected(PluginSettings.isCopyAllItemsEnabled());
    }

    void store() {
        PluginSettings.setMarkdownProjectEnabled(markdownProjectCheckbox.isSelected());
        PluginSettings.setTaskRepositoryEnabled(taskRepositoryCheckbox.isSelected());
        PluginSettings.setMiniAssistantEnabled(miniAssistantCheckbox.isSelected());
        PluginSettings.setDiffIdeFontEnabled(diffIdeFontCheckbox.isSelected());
        PluginSettings.setGitAnnotationsFirstName(gitFirstNameCheckbox.isSelected());

        PluginSettings.setSortLinesEnabled(sortLinesCheckbox.isSelected());
        PluginSettings.setCompactJsonEnabled(compactJsonCheckbox.isSelected());
        PluginSettings.setSearchWebEnabled(searchWebCheckbox.isSelected());
        PluginSettings.setShowAnnotationsEnabled(showAnnotationsCheckbox.isSelected());
        PluginSettings.setViewFileHistoryEnabled(viewFileHistoryCheckbox.isSelected());
        PluginSettings.setStashDiffEnabled(stashDiffCheckbox.isSelected());
        PluginSettings.setQuickJumpEnabled(quickJumpCheckbox.isSelected());
        PluginSettings.setCopyAllItemsEnabled(copyAllItemsCheckbox.isSelected());
    }
}
