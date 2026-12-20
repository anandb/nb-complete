package github.anandb.netbeans.ui.components.options;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;

import java.util.List;

import github.anandb.netbeans.contract.SessionControl;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;

// DSL-LEAF: keep imperative, wrap via UI.of(...) — NetBeans Options panel
// (GridBagLayout form). When the DSL lands, port the form to OptionsFormSpec;
// ACPOptionsPanelController (NetBeans SPI) stays as-is.
public class ACPOptionsPanel extends JPanel implements OptionsPanel {

    private static final long serialVersionUID = 1L;

    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();
    private final PendingRestartBar pendingRestartBar;
    private final HarnessSettingsPanel harnessSettings;
    private final BehaviorSettingsPanel behaviorSettings;
    private final ExtraMcpEditor extraMcpEditor;
    private final AppearanceSettingsPanel appearanceSettings;
    private final LimitsSettingsPanel limitsSettings;
    private final GeneralSettingsPanel generalSettings;
    private final ExtensionsSettingsPanel extensionsSettings;
    private final OptionsNavigationPane navigation;
    private int savedTooltipDismissDelay = -1;

    ACPOptionsPanel(ACPOptionsPanelController controller) {
        pendingRestartBar = new PendingRestartBar();
        harnessSettings = new HarnessSettingsPanel(controller::changed);
        behaviorSettings = new BehaviorSettingsPanel(controller::changed);
        extraMcpEditor = new ExtraMcpEditor(controller::changed);
        appearanceSettings = new AppearanceSettingsPanel(controller::changed);
        limitsSettings = new LimitsSettingsPanel(controller::changed);
        generalSettings = new GeneralSettingsPanel(controller::changed);
        extensionsSettings = new ExtensionsSettingsPanel(controller::changed);

        navigation = new OptionsNavigationPane(List.of(
                new OptionsNavigationPane.Category("LBL_NavCoreService", List.of(
                        new OptionsNavigationPane.Page("LBL_ServiceHeader", "service",
                                harnessSettings.component()),
                        new OptionsNavigationPane.Page("LBL_BehaviorHeader", "behavior",
                                behaviorSettings.component()),
                        new OptionsNavigationPane.Page("LBL_AppearanceHeader", "appearance",
                                appearanceSettings.component()))),
                new OptionsNavigationPane.Category("LBL_NavSystem", List.of(
                        new OptionsNavigationPane.Page("LBL_GeneralHeader", "general",
                                generalSettings.generalComponent()),
                        new OptionsNavigationPane.Page("LBL_McpServersHeader", "mcp",
                                extraMcpEditor.component()),
                        new OptionsNavigationPane.Page("LBL_LimitsHeader", "limits",
                                limitsSettings.component()),
                        new OptionsNavigationPane.Page("LBL_ExperimentalHeader", "experimental",
                                generalSettings.experimentalComponent()))),
                new OptionsNavigationPane.Category("LBL_NavExtensions", List.of(
                        new OptionsNavigationPane.Page("LBL_FeaturesHeader", "extensions",
                                extensionsSettings.component()),
                        new OptionsNavigationPane.Page("LBL_ContextActionsHeader", "contextActions",
                                extensionsSettings.contextActionsComponent())))));
        initComponents();
    }

    private void initComponents() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        add(pendingRestartBar.component());
        add(pendingRestartBar.strut());
        add(navigation.component());
    }

    /**
     * Swing's tooltip timeout is process-wide, so the panel doubles it while it is on screen
     * and restores the previous value when the Options dialog closes.
     */
    @Override
    public void addNotify() {
        super.addNotify();
        if (savedTooltipDismissDelay < 0) {
            ToolTipManager tips = ToolTipManager.sharedInstance();
            savedTooltipDismissDelay = tips.getDismissDelay();
            tips.setDismissDelay((int) Math.min(Integer.MAX_VALUE, savedTooltipDismissDelay * 2L));
        }
    }

    @Override
    public void removeNotify() {
        if (savedTooltipDismissDelay >= 0) {
            ToolTipManager.sharedInstance().setDismissDelay(savedTooltipDismissDelay);
            savedTooltipDismissDelay = -1;
        }
        super.removeNotify();
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (extraMcpEditor != null) {
            // LAF changes update the children after the parent, so restyle once the tree settles.
            SwingUtilities.invokeLater(() -> extraMcpEditor.refreshThemeAndValidation());
        }
    }

    @Override
    public void load() {
        harnessSettings.load();
        behaviorSettings.load();
        appearanceSettings.load();
        generalSettings.load();
        extensionsSettings.load();
        limitsSettings.load();
        extraMcpEditor.load();
        pendingRestartBar.refresh();
    }

    @Override
    public void store() {
        harnessSettings.store();
        behaviorSettings.store();
        generalSettings.store();
        extensionsSettings.store();
        limitsSettings.store();
        extraMcpEditor.store();
        boolean visualChanged = appearanceSettings.store();
        if (visualChanged) {
            // Both re-render the thread: a new avatar, bubble colour or font only shows on a
            // fresh load, so reload the current session once.
            SwingUtilities.invokeLater(() -> {
                SessionControl sm = sessionService.get();
                String currentId = sm.getCurrentSessionId();
                if (currentId != null) {
                    sm.loadSession(currentId);
                }
            });
        }
        // Recompute here: every restart-scoped value has been stored by now, and the
        // comparison against the startup snapshot is what decides the bar.
        pendingRestartBar.refresh();
    }

    @Override
    public boolean valid() {
        return harnessSettings.valid();
    }

    /** Package-private access for the options tests. */
    HarnessSettingsPanel harnessSettings() {
        return harnessSettings;
    }

    /** Package-private access for the options tests. */
    AppearanceSettingsPanel appearanceSettings() {
        return appearanceSettings;
    }

    /** Package-private access for the options tests. */
    BehaviorSettingsPanel behaviorSettings() {
        return behaviorSettings;
    }

    /** Package-private access for the options tests. */
    LimitsSettingsPanel limitsSettings() {
        return limitsSettings;
    }

    /** Package-private access for the options tests. */
    GeneralSettingsPanel generalSettingsPanel() {
        return generalSettings;
    }

    /** Package-private access for the options tests. */
    ExtensionsSettingsPanel extensionsSettingsPanel() {
        return extensionsSettings;
    }

    /** Package-private access for the options tests. */
    ExtraMcpEditor extraMcpEditor() {
        return extraMcpEditor;
    }
}
