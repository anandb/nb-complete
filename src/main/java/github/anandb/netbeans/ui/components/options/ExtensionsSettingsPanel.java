package github.anandb.netbeans.ui.components.options;

import java.awt.GridBagLayout;

import javax.swing.JCheckBox;
import javax.swing.JPanel;

import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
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
    private JCheckBox diffIdeFontCheckbox;
    private JCheckBox gitFirstNameCheckbox;
    private JCheckBox aiCommitMessageCheckbox;
    private JCheckBox coverageFilterCheckbox;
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

        markdownProjectCheckbox = OptionsUiSupport.addActionToggle(actionsPanel, 0,
                "LBL_EnableMarkdownProject", "TT_EnableMarkdownProject", onChange);
        taskRepositoryCheckbox = OptionsUiSupport.addActionToggle(actionsPanel, 1,
                "LBL_EnableTaskRepository", "TT_EnableTaskRepository", onChange);
        diffIdeFontCheckbox = OptionsUiSupport.addCheckBox(actionsPanel, 2,
                OptionsUiSupport.scopedLabel("LBL_DiffIdeFont", Effect.IDE_RESTART), "TT_DiffIdeFont", onChange);
        gitFirstNameCheckbox = OptionsUiSupport.addActionToggle(actionsPanel, 3,
                "LBL_EnableGitFirstName", "TT_EnableGitFirstName", onChange);
        aiCommitMessageCheckbox = OptionsUiSupport.addActionToggle(actionsPanel, 4,
                "LBL_EnableAiCommitMessage", "TT_EnableAiCommitMessage", onChange);
        coverageFilterCheckbox = OptionsUiSupport.addActionToggle(actionsPanel, 5,
                "LBL_EnableCoverageFilter", "TT_EnableCoverageFilter", onChange);
        return actionsPanel;
    }

    /** The editor context-menu toggles, shown inline instead of behind a Configure dialog. */
    private JPanel buildContextActionsPage() {
        JPanel panel = OptionsUiSupport.createSectionPanel("LBL_ContextActionsHeader");
        panel.setLayout(new GridBagLayout());
        int row = 0;
        sortLinesCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionSortLines", "TT_SortLines", onChange);
        compactJsonCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionCompactJson", "TT_CompactJson", onChange);
        searchWebCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionSearchWeb", "TT_SearchWeb", onChange);
        showAnnotationsCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionShowAnnotations", "TT_ShowAnnotations", onChange);
        viewFileHistoryCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionViewFileHistory", "TT_ViewFileHistory", onChange);
        stashDiffCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionStashDiff", "TT_StashDiff", onChange);
        quickJumpCheckbox = OptionsUiSupport.addActionToggle(panel, row++,
                "LBL_ActionQuickJump", "TT_QuickJump", onChange);
        copyAllItemsCheckbox = OptionsUiSupport.addActionToggle(panel, row,
                "LBL_ActionCopyAllItems", "TT_CopyAllItems", onChange);
        return panel;
    }

    void load() {
        markdownProjectCheckbox.setSelected(PluginSettings.isMarkdownProjectEnabled());
        taskRepositoryCheckbox.setSelected(PluginSettings.isTaskRepositoryEnabled());
        diffIdeFontCheckbox.setSelected(PluginSettings.isDiffIdeFontEnabled());
        gitFirstNameCheckbox.setSelected(PluginSettings.isGitAnnotationsFirstName());
        aiCommitMessageCheckbox.setSelected(PluginSettings.isAiCommitMessageEnabled());
        coverageFilterCheckbox.setSelected(PluginSettings.isCoverageFilterEnabled());

        sortLinesCheckbox.setSelected(PluginSettings.isSortLinesEnabled());
        compactJsonCheckbox.setSelected(PluginSettings.isCompactJsonEnabled());
        searchWebCheckbox.setSelected(PluginSettings.isSearchWebEnabled());
        if (PluginSettings.isLocked(PreferenceKeys.ACTIONS_SEARCH_WEB)) {
            searchWebCheckbox.setEnabled(false);
            searchWebCheckbox.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
        }
        showAnnotationsCheckbox.setSelected(PluginSettings.isShowAnnotationsEnabled());
        viewFileHistoryCheckbox.setSelected(PluginSettings.isViewFileHistoryEnabled());
        stashDiffCheckbox.setSelected(PluginSettings.isStashDiffEnabled());
        quickJumpCheckbox.setSelected(PluginSettings.isQuickJumpEnabled());
        copyAllItemsCheckbox.setSelected(PluginSettings.isCopyAllItemsEnabled());
    }

    void store() {
        PluginSettings.setMarkdownProjectEnabled(markdownProjectCheckbox.isSelected());
        PluginSettings.setTaskRepositoryEnabled(taskRepositoryCheckbox.isSelected());
        PluginSettings.setDiffIdeFontEnabled(diffIdeFontCheckbox.isSelected());
        PluginSettings.setGitAnnotationsFirstName(gitFirstNameCheckbox.isSelected());
        PluginSettings.setAiCommitMessageEnabled(aiCommitMessageCheckbox.isSelected());
        PluginSettings.setCoverageFilterEnabled(coverageFilterCheckbox.isSelected());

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
