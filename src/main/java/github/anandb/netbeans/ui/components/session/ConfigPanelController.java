package github.anandb.netbeans.ui.components.session;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import java.awt.Container;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;

import github.anandb.netbeans.model.ModelRecords.ConfigItem;
import github.anandb.netbeans.model.SessionConfigOption;
import github.anandb.netbeans.model.SessionConfigSelectOption;
import github.anandb.netbeans.model.AvailableModel;
import github.anandb.netbeans.model.AvailableMode;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.ModeAgentMapping;
import github.anandb.netbeans.support.Logger;
import org.openide.util.NbBundle;
import github.anandb.netbeans.contract.ModelListControl;
import github.anandb.netbeans.contract.ProcessControl;
import org.openide.util.RequestProcessor;


import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import java.util.Locale;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.components.miniassistant.MiniAssistantDialog;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.model.Harness;

// DSL-LEAF: not a view-pure form — builds the agent/model/thinking combo panel
// (GridBagLayout). Migration target: OptionsFormSpec + ConfigComboSpec; the
// selection callbacks + ModelVariantResolver wiring stay imperative.
public class ConfigPanelController {

    private static final Logger LOG = Logger.from(ConfigPanelController.class);

    /** Backing worker for off-EDT preference I/O in seeding/mirroring. */
    private static final RequestProcessor PREFS_RP =
            new RequestProcessor(ConfigPanelController.class.getName(), 1, true, false);

    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();

    /** Per-harness model list cache; null when the service is not registered. */
    private final ModelListControl modelListControl = PlatformBridge.serviceSafe(ModelListControl.class);

    private final JPanel configPanel;
    private final JComboBox<ConfigItem> modeCombo;

    /** Label for {@link #modeCombo}. Reads "Mode" for harnesses that deliver
     *  modes via the session/new `modes` field, "Agent" otherwise. */
    private final JLabel modeLabel;
    private final JComboBox<ConfigItem> modelCombo;
    private final JComboBox<ConfigItem> thinkingCombo;

    /** Dynamic row of checkboxes for ACP boolean config options ({@code type:"boolean"}). */
    private final JPanel booleanOptionsPanel;
    private final Map<String, JCheckBox> booleanToggles = new LinkedHashMap<>();
    private volatile Runnable onModelSelectedCallback;
    private volatile Runnable onModeSelectedCallback;
    private volatile Runnable onThinkingSelectedCallback;
    private boolean isUpdatingConfigControls = false;
    private volatile boolean configConfirmActive = false;

    /** True while a user message is being processed; gates all combo enabling. */
    private volatile boolean processing = false;

    /** Per-combo desired enabled state (capabilities/config). Actual enabled is
     *  {@code field && !processing}. */
    private volatile boolean modelEnabled = false;
    private volatile boolean agentEnabled = false;
    private volatile boolean thinkingEnabled = false;
    private volatile boolean booleanEnabled = false;
    private JPopupMenu activeCustomPopup;

    private final JButton copyModelBtn;

    /** Per-option descriptions keyed by "{category}:{value}" for dynamic tooltips. */
    private final Map<String, String> configDescriptions = new HashMap<>();

    private final ModelVariantResolver modelResolver = new ModelVariantResolver();
    private SessionConfigOption thinkingConfigOption;
    private volatile String thinkingConfigId;

    /** Server config ids of the model/mode options, resolved live by {@link #configIdFor}.
     *  Cleared on session start: an id learned from one harness must never be sent to another
     *  (a mode option may be named "agent", a thinking option "effort" or "thinking_effort"). */
    private volatile String modelConfigId;
    private volatile String modeConfigId;

    /** The ACP configOptions entry backing the mode/agent combo; its server
     *  declared name is the label terminology for the combo (falls back to
     *  "Agent" when absent). */
    private SessionConfigOption modeConfigOption;
    private final Consumer<String> tabNameUpdater;

    public ConfigPanelController(Consumer<String> tabNameUpdater) {
        this.tabNameUpdater = tabNameUpdater;

        configPanel = new JPanel(new GridBagLayout());
        configPanel.setVisible(false);
        configPanel.setOpaque(false);
        configPanel.setBorder(new EmptyBorder(5, 12, 5, 12));

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(2, 0, 2, 8);

        modeCombo = new UIUtils.WrappingComboBox<>() {
            @Override
            public Point getToolTipLocation(MouseEvent event) {
                return UIUtils.tooltipAboveButton(event, this);
            }
        };
        modelCombo = new UIUtils.WrappingComboBox<>();
        thinkingCombo = new UIUtils.WrappingComboBox<>() {
            @Override
            public Point getToolTipLocation(MouseEvent event) {
                return UIUtils.tooltipAboveButton(event, this);
            }
        };
        thinkingCombo.setPrototypeDisplayValue(new ConfigItem("High (Slow)", "High (Slow)"));
        thinkingCombo.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_Thinking"));
        booleanOptionsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        booleanOptionsPanel.setOpaque(false);
        booleanOptionsPanel.setVisible(false);

        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.weightx = 0;
        modeLabel = new JLabel();
        syncModeLabel();
        configPanel.add(modeLabel, gbc);

        gbc.gridx = 1;
        gbc.weightx = 1.0;
        configPanel.add(modeCombo, gbc);

        gbc.gridx = 2;
        gbc.weightx = 0;
        JLabel thinkingLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_Thinking"));
        thinkingLabel.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_Thinking"));
        configPanel.add(thinkingLabel, gbc);

        gbc.gridx = 3;
        gbc.weightx = 0.0;
        configPanel.add(thinkingCombo, gbc);

        String copyHint = NbBundle.getMessage(UIBundle.class, "HINT_CopyModelID");
        copyModelBtn = UIUtils.createToolbarButton("copy.svg", 20, copyHint, e -> {
            ConfigItem selected = (ConfigItem) modelCombo.getSelectedItem();
            if (selected != null && selected.value() != null) {
                Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(selected.value()), null);
            }
        });
        copyModelBtn.setVisible(false);
        modelCombo.setVisible(false);
    }

    public JPanel getComponent() {
        return configPanel;
    }

    public void addKeyListenerToInputs(KeyListener listener) {
        modeCombo.addKeyListener(listener);
        modelCombo.addKeyListener(listener);
        thinkingCombo.addKeyListener(listener);
    }

    public void removeKeyListenerFromInputs(KeyListener listener) {
        modeCombo.removeKeyListener(listener);
        modelCombo.removeKeyListener(listener);
        thinkingCombo.removeKeyListener(listener);
    }

    public void popupCombo(JComboBox<ConfigItem> combo) {
        popupCombo(combo, null);
    }

    public void popupCombo(JComboBox<ConfigItem> combo, JComponent targetInvoker) {
        SwingUtilities.invokeLater(() -> {
            if (combo != null && combo.isShowing()) {
                combo.requestFocusInWindow();
                try {
                    combo.setPopupVisible(true);
                    return;
                } catch (Exception ex) {
                    LOG.warn("Failed to set popup visible on combo: {0}", ex);
                }
            }
            showCustomPopupMenu(combo, targetInvoker);
        });
    }

    private void showCustomPopupMenu(JComboBox<ConfigItem> combo, JComponent targetInvoker) {
        if (combo == null || combo.getItemCount() == 0) return;

        JPopupMenu popup = new JPopupMenu();
        ConfigItem currentSel = (ConfigItem) combo.getSelectedItem();

        activeCustomPopup = popup;
        popup.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {}

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                if (activeCustomPopup == popup) {
                    activeCustomPopup = null;
                }
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
                if (activeCustomPopup == popup) {
                    activeCustomPopup = null;
                }
            }
        });

        for (int i = 0; i < combo.getItemCount(); i++) {
            ConfigItem item = combo.getItemAt(i);
            if (item == null) continue;
            boolean isSel = item.equals(currentSel);
            JCheckBoxMenuItem menuItem = new JCheckBoxMenuItem(item.name(), isSel);
            menuItem.setFont(ThemeManager.getFont().deriveFont(12f));
            menuItem.addActionListener(ev -> {
                combo.setSelectedItem(item);
                triggerComboSelection(combo, item);
            });
            popup.add(menuItem);
        }

        JComponent invoker = targetInvoker;
        if (invoker == null || !invoker.isShowing()) {
            MiniAssistantDialog mini = MiniAssistantDialog.getInstance();
            if (mini != null && mini.isVisible()) {
                invoker = mini.getInputArea();
            }
        }
        if (invoker == null || !invoker.isShowing()) {
            invoker = configPanel;
        }

        if (invoker != null && invoker.isShowing()) {
            int x = 0;
            int y = 0;
            if (invoker instanceof PlaceholderTextArea pta) {
                try {
                    int caret = pta.getCaretPosition();
                    Rectangle2D rect2d = pta.modelToView2D(Math.max(0, caret - 1));
                    if (rect2d != null) {
                        Rectangle rect = rect2d.getBounds();
                        int popH = popup.getPreferredSize().height;
                        x = rect.x;
                        y = Math.max(0, rect.y - popH - 2);
                    }
                } catch (Exception ex) {
                    x = 0;
                    y = -popup.getPreferredSize().height;
                }
            }
            popup.show(invoker, x, y);
        }
    }

    private void triggerComboSelection(JComboBox<ConfigItem> combo, ConfigItem selected) {
        if (selected == null || isUpdatingConfigControls) return;

        String configId = configIdFor(combo);
        String currentId = sessionService.get().getCurrentSessionId();

        // Hermes-style agents expose model switching as a dedicated
        // session/set_model RPC; sending "model" via set_config_option is
        // silently stored but never switches the model there.
        boolean useSetModel = combo == modelCombo && agentSupportsSessionSetModel();

        if (currentId != null && configId != null) {
            if (useSetModel) {
                sessionService.get().setSessionModel(currentId, selected.value());
            } else if (combo == modeCombo && agentSupportsSessionSetMode()) {
                sessionService.get().setSessionMode(currentId, selected.value());
            } else {
                sessionService.get().setSessionConfigOption(currentId, configId, selected.value());
            }
        }

        if (combo == modelCombo) {
            modelResolver.setLastSelectedModelId(selected.value());
            tabNameUpdater.accept(buildTabLabel());
            if (onModelSelectedCallback != null) onModelSelectedCallback.run();
        } else if (combo == modeCombo) {
            tabNameUpdater.accept(buildTabLabel());
            if (onModeSelectedCallback != null) onModeSelectedCallback.run();
        } else if (combo == thinkingCombo) {
            if (onThinkingSelectedCallback != null) onThinkingSelectedCallback.run();
        }
    }

    /** Restores the previous model selection after a rejected switch. Guards
     *  against SSE-triggered repopulation via {@code isUpdatingConfigControls}
     *  and no-ops when there is no previous selection to restore. */
    private void restorePreviousComboSelection(JComboBox<ConfigItem> combo, Object previous, String prevModelId) {
        if (previous == null || prevModelId == null) return;
        SwingUtilities.invokeLater(() -> {
            isUpdatingConfigControls = true;
            try {
                modelResolver.setLastSelectedModelId(prevModelId);
                combo.setSelectedItem(previous);
            } finally {
                isUpdatingConfigControls = false;
            }
        });
    }

    public JComboBox<ConfigItem> getModelCombo() { return modelCombo; }
    public JButton getCopyModelBtn() { return copyModelBtn; }

    public JComboBox<ConfigItem> getModeCombo() { return modeCombo; }

    /** Test seam: the mode combo's label (see {@link #syncModeLabel()}). */
    JLabel getModeLabel() { return modeLabel; }

    public JComboBox<ConfigItem> getThinkingCombo() { return thinkingCombo; }

    /** Display name selected in the mode/agent combo, or {@code null} when unset or a placeholder. */
    public String selectedModeName() {
        return selectedDisplayName(modeCombo);
    }

    /** Display name selected in the model combo, or {@code null} when unset or a placeholder. */
    public String selectedModelName() {
        return selectedDisplayName(modelCombo);
    }

    /** Display name selected in the thinking/effort combo, or {@code null} when unset or a placeholder. */
    public String selectedThinkingName() {
        return selectedDisplayName(thinkingCombo);
    }

    private static String selectedDisplayName(JComboBox<ConfigItem> combo) {
        if (combo.getSelectedItem() instanceof ConfigItem item
                && item.value() != null && !item.value().isBlank()) {
            return item.name();
        }
        return null;
    }

    /** Prevents SSE/RPC-triggered combo repopulation while user picks model/level. */
    public void setConfigConfirmActive(boolean active) { this.configConfirmActive = active; }

    /** Returns the server config id of the thinking/effort option the session declared, or
     *  null when it declared none. Never guessed: a harness names this option differently
     *  ("effort" on OpenCode, "thinking_effort" on goose), and sending an id the server does
     *  not know is rejected with {@code Invalid params}. */
    private String thinkingConfigId() {
        return nonBlank(thinkingConfigId);
    }

    /**
     * The config id to send for a combo, resolved live. The id a listener captured when it was
     * installed can belong to the previous session or harness, so it is never used to send;
     * only the ids the current session declared are. A blank thinking id means the session
     * declared none, and nothing must be sent — guessing "effort" made goose answer
     * {@code Invalid params: Unsupported config option}.
     */
    private String configIdFor(JComboBox<ConfigItem> combo) {
        if (combo == modelCombo) {
            return modelConfigId != null ? modelConfigId : "model";
        }
        if (combo == modeCombo) {
            return modeConfigId != null ? modeConfigId : "mode";
        }
        return thinkingConfigId();
    }

    /** Null for null/blank text, so an id-less option can never be sent as {@code configId: ""}. */
    private static String nonBlank(String id) {
        return id == null || id.isBlank() ? null : id;
    }

    /**
     * Forgets everything one session taught the panel about its config options. Called when a
     * session load starts: until the new session reports its own options, the combos and ids
     * still describe the previous harness, and a selection made in that window used to be sent
     * with the old harness's id. EDT only.
     */
    public void clearSessionConfig() {
        thinkingConfigOption = null;
        thinkingConfigId = null;
        modelConfigId = null;
        modeConfigId = null;
        isUpdatingConfigControls = true;
        try {
            thinkingCombo.removeAllItems();
            this.thinkingEnabled = false;
            clearBooleanControls();
            applyEnabledState();
        } finally {
            isUpdatingConfigControls = false;
        }
    }

    /** True when the connected agent delivers modes via the session/new field and supports ACP session/set_mode.
     *  Null-safe: with no platform bridge registered, `processServiceSafe()` hands back a dummy whose
     *  `getCapabilities()` is null (see PlatformBridge.createDummy). */
    private boolean agentSupportsSessionSetMode() {
        Harness caps = PlatformBridge.processControl().getCapabilities();
        return caps != null && caps.supportsSessionSetMode();
    }

    /** Labels the mode combo after the field its values were read from: "Mode"
     *  when the harness advertises modes via the session/new `modes` field (the
     *  session/set_mode harnesses), "Agent" when they come from configOptions.
     *  Label and tooltip move together so the wording can't contradict the source. */
    private void syncModeLabel() {
        boolean modesField = agentSupportsSessionSetMode();
        String hintKey = modesField ? "HINT_Mode" : "HINT_Agent";
        String label = null;
        if (!modesField && modeConfigOption != null) {
            String n = modeConfigOption.name();
            // Server terminology wins verbatim unless blank; keep the colon
            // styling of the static labels ("Model:") when it lacks one.
            if (n != null && !n.isBlank()) {
                label = n.endsWith(":") ? n : n + ":";
            }
        }
        modeLabel.setText(label != null ? label
                : NbBundle.getMessage(UIBundle.class, modesField ? "LBL_Mode" : "LBL_Agent"));
        String description = modeConfigOption != null && !modesField ? modeConfigOption.description() : null;
        modeLabel.setToolTipText(description != null && !description.isBlank() ? description
                : NbBundle.getMessage(UIBundle.class, hintKey));
    }

    /** True when model switching must use the dedicated ACP session/set_model RPC (Hermes-style agents). */
    private boolean agentSupportsSessionSetModel() {
        ProcessControl pc = PlatformBridge.processControl();
        Harness caps = pc == null ? null : pc.getCapabilities();
        return caps != null && caps.supportsSessionSetModel();
    }

    public void updateConfigControls(List<SessionConfigOption> options) {
        updateConfigControls(options, false);
    }

    public void applyPreSelectedConfigValues(String sessionId, List<SessionConfigOption> configOptions) {
        if (configOptions == null) return;
        // Resolve the mode and thinking controls from the list, not from cached ids: this runs
        // before the queued updateConfigControls pass reports a session's options, so the fields
        // are still null (or the previous session's) at this point.
        SessionConfigOption primaryMode = primaryModeOption(configOptions);
        SessionConfigOption primaryThinking = primaryThinkingOption(configOptions);
        for (SessionConfigOption opt : configOptions) {
            if (opt.isBoolean()
                    || isSecondaryModeOption(opt, primaryMode)
                    || isSecondaryThinkingOption(opt, primaryThinking)) {
                continue;
            }
            JComboBox<ConfigItem> combo = resolveComboTarget(opt.category());

            if (combo != null && combo.getSelectedItem() instanceof ConfigItem selectedItem) {
                String selectedValue = selectedItem.value();
                String currentValue = opt.currentValue();
                if (selectedValue != null && !selectedValue.isEmpty() && !selectedValue.equals(currentValue)) {
                    LOG.fine("Applying pre-selected config: {0}={1} (server default was {2})",
                            new Object[]{opt.id(), selectedValue, currentValue});
                    applyConfigValue(sessionId, opt, selectedValue);
                }
            }
        }
    }

    /**
     * Sends the current selection of every config combo for the given session.
     * Called when the user confirms the pre-preamble config dialog, ensuring
     * the initial defaults are sent even when the user didn't interact with a combo.
     */
    public void sendCurrentSelections(String sessionId, List<SessionConfigOption> configOptions) {
        SessionConfigOption primaryMode = primaryModeOption(configOptions);
        SessionConfigOption primaryThinking = primaryThinkingOption(configOptions);
        for (SessionConfigOption opt : configOptions) {
            if (opt.isBoolean()) {
                JCheckBox toggle = booleanToggles.get(opt.id());
                if (toggle != null) {
                    applyConfigValue(sessionId, opt, toggle.isSelected());
                }
                continue;
            }
            if (isSecondaryModeOption(opt, primaryMode)
                    || isSecondaryThinkingOption(opt, primaryThinking)) {
                continue;
            }
            JComboBox<ConfigItem> combo = resolveComboTarget(opt.category());
            if (combo == null) continue;
            ConfigItem selected = (ConfigItem) combo.getSelectedItem();
            if (selected != null && selected.value() != null && !selected.value().isEmpty()) {
                applyConfigValue(sessionId, opt, selected.value());
            }
        }
    }

    /**
     * Sends one config selection through the request the harness supports. A model row
     * on a {@code supportsSessionSetModel} harness must travel through
     * {@code session/set_model}; its {@code set_config_option} path rejects the bare id
     * (Junie answers "Unsupported or unavailable Junie model config value").
     */
    private void applyConfigValue(String sessionId, SessionConfigOption opt, String value) {
        if ("model".equals(opt.category()) && agentSupportsSessionSetModel()) {
            sessionService.get().setSessionModel(sessionId, value);
        } else {
            sessionService.get().setSessionConfigOption(sessionId, opt.id(), value);
        }
    }

    /** Sends a boolean option through the typed ACP {@code type:"boolean"} value payload. */
    private void applyConfigValue(String sessionId, SessionConfigOption opt, boolean value) {
        if (nonBlank(opt.id()) == null) {
            return;
        }
        sessionService.get().setSessionConfigOption(sessionId, opt.id(), value);
    }

    public void ensureFirstModelSelected() {
        isUpdatingConfigControls = true;
        try {
            if (modelCombo.getItemCount() > 0 && modelCombo.getSelectedIndex() < 0) {
                modelCombo.setSelectedIndex(0);
            }
        } finally {
            isUpdatingConfigControls = false;
        }
    }



    public boolean isAnyPopupVisible() {
        if (activeCustomPopup != null && activeCustomPopup.isVisible()) {
            return true;
        }
        return modeCombo.isPopupVisible() || modelCombo.isPopupVisible() || thinkingCombo.isPopupVisible();
    }

    public void closeAnyPopup() {
        if (activeCustomPopup != null) {
            activeCustomPopup.setVisible(false);
            activeCustomPopup = null;
        }
        if (modeCombo.isPopupVisible()) modeCombo.setPopupVisible(false);
        if (modelCombo.isPopupVisible()) modelCombo.setPopupVisible(false);
        if (thinkingCombo.isPopupVisible()) thinkingCombo.setPopupVisible(false);
    }

    public void updateConfigControls(List<SessionConfigOption> options, boolean forceStartupDefaults) {
        // Skip repopulation while the config-confirm panel is active — the user
        // is choosing model/level and SSE updates would overwrite their picks.
        if (configConfirmActive) {
            // One exception: the thinking levels are model-dependent, so a model
            // switch (or SSE update) during the confirm must still refresh that
            // combo — otherwise it keeps a level the new model doesn't declare,
            // and sendCurrentSelections would re-send it ("effort not found: X").
            SwingUtilities.invokeLater(() -> refreshThinkingComboForOptions(options));
            return;
        }
        SwingUtilities.invokeLater(() -> {
            isUpdatingConfigControls = true;
            try {
                // Fresh update decides terminology: null out any previous session's
                // captured option so a new session without a mode entry falls back
                // to the generic label instead of stale wording.
                modeConfigOption = null;
                // First pass: collect the model, mode and thinking options, then parse
                // the model variants with the effort values the server declares — a
                // model id's trailing segment only counts as a thinking variant when
                // the server accepts it as an effort level.
                SessionConfigOption modelOption = null;
                SessionConfigOption modeOpt = primaryModeOption(options);
                SessionConfigOption thinkingOpt = primaryThinkingOption(options);
                boolean thinkingDeclared = thinkingOpt != null;
                for (SessionConfigOption opt : options) {
                    if (!opt.isBoolean() && "model".equals(opt.category())) {
                        modelOption = opt;
                        modelConfigId = nonBlank(opt.id());
                    }
                }
                if (thinkingOpt != null) {
                    thinkingConfigOption = thinkingOpt;
                    thinkingConfigId = nonBlank(thinkingOpt.id());
                }
                if (modeOpt != null) {
                    modeConfigId = nonBlank(modeOpt.id());
                }
                // Label follows the source the mode values came from (modes field
                // vs configOptions), so it can't drift from the combos. Called
                // after capture so the server-declared name is available.
                modeConfigOption = modeOpt;
                syncModeLabel();
                if (modelOption != null) {
                    modelResolver.parseModelVariants(modelOption, thinkingOptionValues());
                    final SessionConfigOption mirrorSource = modelOption;
                    // updateModels touches the usage store (cache merge plus a
                    // queued database write) — keep that off the EDT.
                    PREFS_RP.post(() -> cacheModelList(mirrorSource));
                }

                // Second pass: populate all combos with variants already resolved.
                for (SessionConfigOption opt : options) {
                    if (opt.isBoolean()
                            || isSecondaryModeOption(opt, modeOpt)
                            || isSecondaryThinkingOption(opt, thinkingOpt)) {
                        continue;
                    }
                    JComboBox<ConfigItem> combo = resolveComboTarget(opt.category());
                    if (combo == null) continue;

                    boolean isModel = "model".equals(opt.category());
                    // The model combo may already hold a superset of models from
                    // session/load. config_option_update (SSE) can arrive with a
                    // smaller subset; rather than replacing and shrinking the
                    // dropdown, merge the incoming models into what is already there.
                    List<ConfigItem> existingModels = null;
                    if (isModel && combo.getItemCount() > 0) {
                        existingModels = new ArrayList<>(combo.getItemCount());
                        for (int i = 0; i < combo.getItemCount(); i++) {
                            existingModels.add(combo.getItemAt(i));
                        }
                        combo.removeAllItems();
                    } else {
                        combo.removeAllItems();
                    }

                    String valueToSelect = modelResolver.resolveStartupValue(
                            opt, isThinkingCategory(opt.category()),
                            opt.currentValue(), forceStartupDefaults);
                    ConfigItem selected = populateComboBox(combo, opt.category(), opt.options(), valueToSelect);

                    if (isModel && existingModels != null) {
                        selected = mergeModelItems(combo, existingModels, selected, valueToSelect);
                    }

                    if (combo.getActionListeners().length == 0) {
                        setupConfigCombo(combo);
                    }

                    if (selected != null) {
                        combo.setSelectedItem(selected);
                    } else if (combo.getItemCount() > 0) {
                        combo.setSelectedIndex(0);
                    }

                    updateComboTooltip(combo, opt.category(), comboFallbackHint(opt.category()));

                    if ("model".equals(opt.category())) {
                        postProcessModel(combo, selected);
                    }
                }
                // A model switch can remove the thinking option entirely (models
                // without effort levels). The loop above only rebuilds options the
                // server still declares, so clear the previous model's levels here —
                // otherwise the combo keeps a selection with no values to back it,
                // and sendCurrentSelections would re-send it ("effort not found: X").
                if (!thinkingDeclared) {
                    refreshThinkingComboForOptions(options);
                }
                updateBooleanControls(options);
                ProcessControl pc = PlatformBridge.processControl();
                Harness caps = pc == null ? null : pc.getCapabilities();
                boolean modelSelectable = caps != null && caps.supportsModelSelection();
                this.modelEnabled = modelSelectable;
                if (!modelSelectable && caps != null) {
                    modelCombo.setToolTipText(caps.unsupportedModelSelectionMessage());
                }

                if (!modelSelectable && modelCombo.getItemCount() == 0 && caps != null) {
                    // Model selection is unavailable and no model options were
                    // reported: show the harness-specific placeholder (OpenClaw's
                    // "/acp" hint) so the disabled dropdown has readable width.
                    String placeholder = caps.unsupportedModelSelectionPlaceholder();
                    if (!placeholder.isEmpty()) {
                        modelCombo.addItem(new ConfigItem(placeholder, ""));
                        modelCombo.setSelectedIndex(0);
                    }
                }

                boolean agentSelectable = caps != null && caps.supportsAgentList()
                        && modeCombo.getItemCount() > 0;
                this.agentEnabled = agentSelectable;

                this.thinkingEnabled = thinkingCombo.getItemCount() > 0;
                applyEnabledState();
                SwingUtilities.invokeLater(() -> tabNameUpdater.accept(buildTabLabel()));
                if (thinkingCombo.getActionListeners().length == 0) {
                    setupConfigCombo(thinkingCombo);
                }
            } finally {
                isUpdatingConfigControls = false;
            }
        });
    }

    /**
     * Rebuilds ONLY the thinking combo from freshly reported options, leaving the
     * model/mode combos untouched. Used while the config-confirm panel is active:
     * the user's in-progress model/mode picks must not be overwritten by server
     * updates, but the thinking levels are model-dependent — switching to a model
     * that declares no effort option must clear the stale level instead of
     * re-sending it ("effort not found: X"). Runs on the EDT; the
     * {@code isUpdatingConfigControls} guard keeps the rebuild from pushing the
     * refreshed selection back to the server.
     */
    private void refreshThinkingComboForOptions(List<SessionConfigOption> options) {
        SessionConfigOption thinkingOpt = primaryThinkingOption(options);
        thinkingConfigOption = thinkingOpt;
        // Clear the id with the option: a harness whose model declares no effort level must
        // not leave the previous harness's id behind for the next send.
        thinkingConfigId = thinkingOpt != null ? nonBlank(thinkingOpt.id()) : null;
        isUpdatingConfigControls = true;
        try {
            ConfigItem prev = (ConfigItem) thinkingCombo.getSelectedItem();
            String prevValue = prev != null ? prev.value() : null;
            thinkingCombo.removeAllItems();
            ConfigItem selected = null;
            if (thinkingOpt != null && thinkingOpt.options() != null) {
                selected = populateComboBox(thinkingCombo, thinkingOpt.category(), thinkingOpt.options(), prevValue);
            }
            if (selected != null) {
                thinkingCombo.setSelectedItem(selected);
            } else if (thinkingCombo.getItemCount() > 0) {
                thinkingCombo.setSelectedIndex(0);
            }
            this.thinkingEnabled = thinkingCombo.getItemCount() > 0;
            applyEnabledState();
            updateComboTooltip(thinkingCombo, "thinking", comboFallbackHint("thinking"));
        } finally {
            isUpdatingConfigControls = false;
        }
    }

    /** Mirrors a model option received from the server into the per-harness model list
     *  cache. Every list is forwarded, including a subset of what session/load reported:
     *  the store stamps each included model as seen and keeps omitted models only for its
     *  retention window, so skipping a subset here would let them expire while they are
     *  still being reported. */
    private void cacheModelList(SessionConfigOption modelOption) {
        if (modelListControl == null || modelOption.options() == null || modelOption.options().isEmpty()) {
            return;
        }
        String harnessId = currentHarnessId();
        if (harnessId == null) {
            return;
        }
        forwardModels(modelListControl, harnessId, modelOption.options());
    }

    /** Converts the server's model options and hands the list to the store. Every
     *  received list is forwarded, so the store can stamp each model as seen. */
    static void forwardModels(ModelListControl control, String harnessId,
                              List<SessionConfigSelectOption> options) {
        List<AvailableModel> incoming = new ArrayList<>(options.size());
        for (SessionConfigSelectOption o : options) {
            incoming.add(new AvailableModel(o.value(), o.name(), o.description()));
        }
        control.updateModels(harnessId, incoming);
    }

    /**
     * Seeds the model dropdown from the persisted per-harness list so it is
     * usable before a session reports its models. No-op when the harness has no
     * cached models or the dropdown is already populated from a live session.
     */
    public void seedModelsFromCache(String harnessId) {
        // Preference reads touch the backing store — keep them off the EDT
        // and off the shared ForkJoinPool. PREFS_RP supplies the executor.
        CompletableFuture.supplyAsync(() -> modelListControl.getModels(harnessId), PREFS_RP)
                .thenAccept(cached -> SwingUtilities.invokeLater(() -> applyCachedModels(cached)));
    }

    private void applyCachedModels(List<AvailableModel> cached) {
        if (cached == null || cached.isEmpty() || modelCombo.getItemCount() > 0) {
            return;
        }
        List<SessionConfigSelectOption> options = new ArrayList<>(cached.size());
        for (AvailableModel m : cached) {
            options.add(new SessionConfigSelectOption(m.modelId(), m.name(), m.description()));
        }
        SessionConfigOption modelOption = new SessionConfigOption(
                "model", "Model", "Select the AI model", "model", "select",
                options.get(0).value(), options);
        updateConfigControls(List.of(modelOption));
    }

    /** Current harness id, or {@code null} while it is unresolved or unknown. */
    private static String currentHarnessId() {
        ProcessControl pc = PlatformBridge.processControl();
        if (pc == null) {
            return null;
        }
        Harness caps = pc.getCapabilities();
        return caps == null || caps == HarnessCatalog.UNKNOWN ? null : caps.id();
    }

    private JComboBox<ConfigItem> resolveComboTarget(String category) {
        if ("mode".equals(category)) return modeCombo;
        if ("model".equals(category)) return modelCombo;
        if (category != null && (category.contains("thinking") || category.contains("thought"))) return thinkingCombo;
        return null;
    }

    private static boolean isThinkingCategory(String category) {
        return category != null && (category.contains("thinking") || category.contains("thought"));
    }

    /**
     * The option that owns the mode control when a harness reports several options in the
     * {@code mode} category. Dirac before 0.6.4 placed its boolean Auto-approve and YOLO
     * controls there too, next to the Plan/Act selector; taking the last entry bound the
     * combo to YOLO and sent {@code true}/{@code false} as a mode. Prefer the option
     * identified as {@code mode}, and keep the first entry otherwise.
     */
    private static SessionConfigOption primaryModeOption(List<SessionConfigOption> options) {
        if (options == null) {
            return null;
        }
        SessionConfigOption first = null;
        for (SessionConfigOption opt : options) {
            if (opt.isBoolean() || !"mode".equals(opt.category())) {
                continue;
            }
            if ("mode".equals(nonBlank(opt.id()))) {
                return opt;
            }
            if (first == null) {
                first = opt;
            }
        }
        return first;
    }

    /**
     * True for a {@code mode}-category option that is not the selected mode control.
     * Dirac before 0.6.4 reported Auto-approve and YOLO in the same category as
     * Plan/Act; treating them as mode controls sent their option id with the mode
     * value (or vice versa). Matches by id, falling back to identity when the
     * primary option has no usable id.
     */
    private static boolean isSecondaryModeOption(SessionConfigOption opt, SessionConfigOption primaryMode) {
        if (!"mode".equals(opt.category()) || primaryMode == null) {
            return false;
        }
        String primaryId = nonBlank(primaryMode.id());
        return primaryId != null ? !primaryId.equals(nonBlank(opt.id())) : opt != primaryMode;
    }

    /**
     * The option that owns the thinking/effort control when a harness reports several options in
     * a thinking category. Dirac reports both {@code reasoning_effort} and {@code thinking_budget}
     * under {@code thought_level}; keeping the first option binds the combo consistently across
     * full populates and confirm-time refreshes and avoids sending a numeric budget to
     * {@code reasoning_effort}.
     */
    private static SessionConfigOption primaryThinkingOption(List<SessionConfigOption> options) {
        if (options == null) {
            return null;
        }
        for (SessionConfigOption opt : options) {
            if (!opt.isBoolean() && isThinkingCategory(opt.category())) {
                return opt;
            }
        }
        return null;
    }

    /** True for a thinking-category option that is not the primary thinking control. */
    private static boolean isSecondaryThinkingOption(SessionConfigOption opt, SessionConfigOption primaryThinking) {
        if (!isThinkingCategory(opt.category()) || primaryThinking == null) {
            return false;
        }
        String primaryId = nonBlank(primaryThinking.id());
        return primaryId != null ? !primaryId.equals(nonBlank(opt.id())) : opt != primaryThinking;
    }

    /** Lowercase values the server accepts for the thinking/effort option, or an empty set when it declares none. */
    private Set<String> thinkingOptionValues() {
        if (thinkingConfigOption == null || thinkingConfigOption.options() == null) {
            return Set.of();
        }
        Set<String> values = new HashSet<>();
        for (SessionConfigSelectOption o : thinkingConfigOption.options()) {
            if (o.value() != null && !o.value().isBlank()) {
                values.add(o.value().toLowerCase(Locale.ROOT));
            }
        }
        return values;
    }

    private ConfigItem populateComboBox(JComboBox<ConfigItem> combo, String category, List<SessionConfigSelectOption> options, String valueToSelect) {
        ConfigItem selected = null;
        if ("mode".equals(category)) {
            // Prefer the server-reported modes held in ModeAgentMapping (the
            // canonical source populated from the session/new message).
            List<AvailableMode> modes = ModeAgentMapping.getAvailableModes();
            if (modes != null && !modes.isEmpty()) {
                for (AvailableMode m : modes) {
                    ConfigItem item = new ConfigItem(m.name(), m.id());
                    combo.addItem(item);
                    if (StringUtils.isNotBlank(m.description())) {
                        configDescriptions.put("mode:" + m.id(), m.description());
                    }
                    if (m.id() != null && valueToSelect != null && m.id().equalsIgnoreCase(valueToSelect)) {
                        selected = item;
                    }
                }
                return selected;
            }
            // Else fall through to the config-option path used by other agents.
        }
        if ("model".equals(category)) {
            // Store descriptions from the original server options (before resolver
            // collapses variants) so the model combo can show them as tooltips.
            for (SessionConfigSelectOption o : options) {
                if (o.description() != null && !o.description().isEmpty()) {
                    configDescriptions.put("model:" + o.value(), o.description());
                }
            }
            // The dropdown lists models lower-cased and alphabetically sorted, so the
            // order is stable and case-insensitive regardless of the server's ordering.
            // Only the display name changes — the value stays the server's model id.
            List<ConfigItem> rows = new ArrayList<>(modelResolver.getModelVariants().size());
            for (Map.Entry<String, List<ConfigItem>> entry : modelResolver.getModelVariants().entrySet()) {
                List<ConfigItem> variants = entry.getValue();
                ConfigItem item = new ConfigItem(variants.get(0).baseName().toLowerCase(Locale.ROOT), entry.getKey());
                rows.add(item);
                for (ConfigItem v : variants) {
                    if (v.value().equalsIgnoreCase(valueToSelect)) {
                        selected = item;
                        break;
                    }
                }
            }
            rows.sort(Comparator.comparing(ConfigItem::name));
            for (ConfigItem row : rows) {
                combo.addItem(row);
            }
        } else {
            boolean hasModelVariants = !modelResolver.getModelVariants().isEmpty();
            boolean isThinking = category != null && (category.contains("thinking") || category.contains("thought"));
            for (SessionConfigSelectOption o : options) {
                // When model has variants that encode thinking level, skip
                // "default"/"None"/empty options — GPT models need a real level.
                if (isThinking && hasModelVariants && isDefaultOrEmptyOption(o)) continue;
                ConfigItem item = new ConfigItem(o.name(), o.value());
                combo.addItem(item);
                if (o.description() != null && !o.description().isEmpty()) {
                    configDescriptions.put(category + ":" + o.value(), o.description());
                }
                if (o.value() != null && valueToSelect != null && o.value().equalsIgnoreCase(valueToSelect)) {
                    selected = item;
                }
            }
        }
        return selected;
    }

    /**
     * Merges the models a fresh config update omitted back into the combo, then
     * re-sorts. The dropdown must never shrink while a session is open:
     * {@code config_option_update} (SSE) can carry a subset of what
     * {@code session/load} reported, and replacing the list wholesale made models
     * vanish until a manual reload.
     *
     * <p>{@code populateComboBox} has already added and sorted the incoming rows, so
     * the merge appends the missing ones and re-sorts the union. Returns the item to
     * select: the incoming pick when the fresh options contained it, otherwise the
     * merged entry matching {@code valueToSelect}, otherwise {@code null} so the
     * caller falls back to the first row.
     */
    static ConfigItem mergeModelItems(JComboBox<ConfigItem> combo, List<ConfigItem> previous,
            ConfigItem incomingPick, String valueToSelect) {
        List<ConfigItem> all = new ArrayList<>(combo.getItemCount() + previous.size());
        for (int i = 0; i < combo.getItemCount(); i++) {
            all.add(combo.getItemAt(i));
        }
        for (ConfigItem old : previous) {
            boolean known = old.value() != null && all.stream()
                    .anyMatch(c -> old.value().equals(c.value()));
            if (!known) {
                all.add(old);
            }
        }
        all.sort(Comparator.comparing(ConfigItem::name));
        ConfigItem pick = incomingPick;
        if (pick == null && valueToSelect != null) {
            for (ConfigItem c : all) {
                if (valueToSelect.equals(c.value())) {
                    pick = c;
                    break;
                }
            }
        }
        combo.removeAllItems();
        for (ConfigItem c : all) {
            combo.addItem(c);
        }
        return pick;
    }

    private void postProcessModel(JComboBox<ConfigItem> combo, ConfigItem selected) {
        combo.setEditable(false);
        tabNameUpdater.accept(buildTabLabel());
    }

    /** Returns the static fallback hint for the given combo category. */
    private String comboFallbackHint(String category) {
        if ("mode".equals(category)) return modeFallbackHint();
        if (isThinkingCategory(category)) return NbBundle.getMessage(UIBundle.class, "HINT_Thinking");
        return null;
    }

    /** Returns the appropriate static fallback hint for the mode/agent combo. */
    private String modeFallbackHint() {
        String key = agentSupportsSessionSetMode() ? "HINT_Mode" : "HINT_Agent";
        return NbBundle.getMessage(UIBundle.class, key);
    }

    /** Sets the combo tooltip to the description of the currently selected option, falling back to {@code fallback}. */
    private void updateComboTooltip(JComboBox<ConfigItem> combo, String category, String fallback) {
        ConfigItem item = (ConfigItem) combo.getSelectedItem();
        if (item == null || item.value() == null) {
            combo.setToolTipText(fallback);
            return;
        }
        String desc = configDescriptions.get(category + ":" + item.value());
        combo.setToolTipText(desc != null && !desc.isEmpty() ? desc : fallback);
    }

    /** Repopulate thinking combo with only the variants supported by the selected model. */
    private void repopulateThinkingForModel(String modelValue) {
        if (thinkingConfigOption == null) return;
        Map<String, List<ConfigItem>> variants = modelResolver.getModelVariants();
        if (variants.isEmpty()) return;

        // Find the base model ID and its variants
        String baseId = null;
        for (Map.Entry<String, List<ConfigItem>> entry : variants.entrySet()) {
            for (ConfigItem v : entry.getValue()) {
                if (v.value().equalsIgnoreCase(modelValue)) {
                    baseId = entry.getKey();
                    break;
                }
            }
            if (baseId != null) break;
        }
        if (baseId == null) return;

        List<ConfigItem> modelVariants = variants.get(baseId);
        if (modelVariants == null || modelVariants.isEmpty()) return;

        // Only offer effort levels the server's effort option actually accepts,
        // so we never send a value the server rejects ("effort not found: X").
        Set<String> validEffort = new HashSet<>();
        if (thinkingConfigOption.options() != null) {
            for (SessionConfigSelectOption o : thinkingConfigOption.options()) {
                if (o.value() != null && !o.value().isEmpty()) {
                    validEffort.add(o.value().toLowerCase(Locale.ROOT));
                }
            }
        }

        // Remember current selection
        ConfigItem prevSelection = (ConfigItem) thinkingCombo.getSelectedItem();
        String prevValue = prevSelection != null ? prevSelection.value() : null;

        thinkingCombo.removeAllItems();

        // Add variant names as effort levels (skip "default"); the value sent to
        // the server must be a valid effort option value, not the full provider/model id.
        // Only offer a variant name when the server's effort option is known and lists
        // it as a valid value. If the effort option is unknown (empty validEffort), do
        // NOT offer variant names — sending one would make the server reject it with
        // "effort not found: X", which surfaces as an exception in the notifications.
        ConfigItem selected = null;
        for (ConfigItem v : modelVariants) {
            if ("default".equalsIgnoreCase(v.name()) || v.name().isEmpty()) continue;
            String level = v.name();
            if (validEffort.isEmpty() || !validEffort.contains(level.toLowerCase(Locale.ROOT))) {
                continue;
            }
            ConfigItem item = new ConfigItem(level, level);
            thinkingCombo.addItem(item);
            if (prevValue != null && level.equalsIgnoreCase(prevValue)) {
                selected = item;
            }
        }

        // If no variant suffix maps to a valid effort level, fall back to the
        // server-declared effort options so the combo is never empty and only
        // valid values are sent.
        if (thinkingCombo.getItemCount() == 0
                && thinkingConfigOption != null && thinkingConfigOption.options() != null) {
            for (SessionConfigSelectOption o : thinkingConfigOption.options()) {
                String val = o.value();
                if (val == null || val.isEmpty() || "default".equalsIgnoreCase(val)) continue;
                ConfigItem item = new ConfigItem(o.name(), val);
                thinkingCombo.addItem(item);
                if (prevValue != null && val.equalsIgnoreCase(prevValue)) {
                    selected = item;
                }
            }
        }

        if (selected != null) {
            thinkingCombo.setSelectedItem(selected);
        } else if (thinkingCombo.getItemCount() > 0) {
            thinkingCombo.setSelectedIndex(0);
        }
        this.thinkingEnabled = thinkingCombo.getItemCount() > 0;
        applyEnabledState();
        updateComboTooltip(thinkingCombo, "thinking", comboFallbackHint("thinking"));
    }

    private boolean autoHideOnClose = false;
    private Runnable autoHideCallback;

    public void setAutoHideOnClose(boolean autoHide, Runnable callback) {
        this.autoHideOnClose = autoHide;
        this.autoHideCallback = callback;
    }

    private void checkAutoHide() {
        if (autoHideOnClose) {
            autoHideOnClose = false;
            Runnable cb = autoHideCallback;
            autoHideCallback = null;
            if (cb != null) {
                SwingUtilities.invokeLater(cb);
            }
        }
    }

    private void setupConfigCombo(JComboBox<ConfigItem> combo) {
        Font btnFont = UIManager.getFont("Button.font");
        if (btnFont != null) {
            combo.setFont(btnFont);
        }

        final Object[] prePopupSelection = {null};

        combo.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE && combo.isPopupVisible()) {
                    e.consume();
                    if (prePopupSelection[0] != null) {
                        combo.setSelectedItem(prePopupSelection[0]);
                    }
                    combo.setPopupVisible(false);
                }
            }
        });

        combo.addActionListener(e -> {
            if (isUpdatingConfigControls) return;
            ConfigItem item = (ConfigItem) combo.getSelectedItem();
            if (item != null) {
                if (combo == modelCombo) {
                    modelResolver.setLastSelectedModelId(item.value());
                }
            }
            if (combo == modeCombo) {
                updateComboTooltip(combo, "mode", comboFallbackHint("mode"));
            } else if (combo == modelCombo) {
                updateComboTooltip(combo, "model", null);
            } else if (combo == thinkingCombo) {
                updateComboTooltip(combo, "thinking", comboFallbackHint("thinking"));
            }
            tabNameUpdater.accept(buildTabLabel());
        });
        combo.addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                prePopupSelection[0] = combo.getSelectedItem();
            }

            @Override
            public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
                if (isUpdatingConfigControls) return;

                ConfigItem selected = resolveComboSelection(combo, combo.getSelectedItem());
                // Never send the id captured when the listener was installed: it can belong to
                // the previous session/harness ("effort" before goose's "thinking_effort").
                // Resolved live; null means this session declared no such option.
                String sendConfigId = configIdFor(combo);
                if (selected != null && sendConfigId != null
                        && sessionService.get().getCurrentSessionId() != null) {
                    String currentId = sessionService.get().getCurrentSessionId();
                    String prevModelId = combo == modelCombo ? modelResolver.getLastSelectedModelId() : null;
                    LOG.fine("Config update: {0}={1} for session {2}", new Object[]{sendConfigId, selected.value(), currentId});
                    if (combo == modeCombo && agentSupportsSessionSetMode()) {
                        sessionService.get().setSessionMode(currentId, selected.value())
                            .exceptionally(ex -> {
                                LOG.warn("Failed to set mode {0}: {1}", selected.value(), ExceptionUtils.getMessage(ex));
                                return null;
                            });
                    } else if (combo == modelCombo && agentSupportsSessionSetModel()) {
                        // Mirrors triggerComboSelection: Hermes-style agents must
                        // receive the switch via session/set_model; set_config_option
                        // silently stores it without switching.
                        sessionService.get().setSessionModel(currentId, selected.value())
                            .exceptionally(ex -> {
                                LOG.warn("Failed to set model {0}: {1}", selected.value(), ExceptionUtils.getMessage(ex));
                                restorePreviousComboSelection(combo, prePopupSelection[0], prevModelId);
                                return null;
                            });
                    } else {
                        sessionService.get().setSessionConfigOption(currentId, sendConfigId, selected.value())
                            .exceptionally(ex -> {
                                LOG.warn("Failed to set config {0}: {1}", sendConfigId, ExceptionUtils.getMessage(ex));
                                restorePreviousComboSelection(combo, prePopupSelection[0], prevModelId);
                                return null;
                            });
                    }
                }

                if (combo == modelCombo) {
                    // Repopulate thinking combo with variants for the selected model
                    if (selected != null) {
                        repopulateThinkingForModel(selected.value());
                    }
                    if (onModelSelectedCallback != null) {
                        onModelSelectedCallback.run();
                    }
                } else if (combo == modeCombo && onModeSelectedCallback != null) {
                    onModeSelectedCallback.run();
                } else if (combo == thinkingCombo && onThinkingSelectedCallback != null) {
                    onThinkingSelectedCallback.run();
                }

                checkAutoHide();
            }

            @Override
            public void popupMenuCanceled(PopupMenuEvent e) {
                if (prePopupSelection[0] != null) {
                    combo.setSelectedItem(prePopupSelection[0]);
                }
                checkAutoHide();
            }
        });
    }

    private static ConfigItem resolveComboSelection(JComboBox<ConfigItem> combo, Object selected) {
        if (selected instanceof ConfigItem item) {
            return item;
        } else if (selected instanceof String val) {
            for (int i = 0; i < combo.getItemCount(); i++) {
                ConfigItem current = combo.getItemAt(i);
                if (current.value().equalsIgnoreCase(val) || current.name().equalsIgnoreCase(val)) {
                    combo.setSelectedItem(current);
                    return current;
                }
            }
        }
        return null;
    }

    /**
     * Builds the tab label from current combo selections.
     * Format: "model - agent" without the provider name.
     * The agent name is rendered in bold blue using HTML.
     */
    private String buildTabLabel() {
        String model = null;
        String agent = null;

        if (modelCombo.getSelectedItem() instanceof ConfigItem m) {
            // Skip the placeholder item (empty value) used when model selection is
            // unavailable; it must not surface as the tab's model name.
            model = (m.value() == null || m.value().isEmpty()) ? null : m.name();
            // Remove provider prefix if present (e.g., "Google: gemini-pro" -> "gemini-pro")
            if (model != null) {
                int colonIdx = model.indexOf(':');
                if (colonIdx != -1 && colonIdx < model.length() - 1) {
                    model = model.substring(colonIdx + 1).trim();
                } else {
                    int slashIdx = model.indexOf('/');
                    if (slashIdx != -1 && slashIdx < model.length() - 1) {
                        model = model.substring(slashIdx + 1).trim();
                    }
                }
            }
        }
        if (modeCombo.getSelectedItem() instanceof ConfigItem a) {
            agent = a.name();
        }

        if (model == null) return null;
        String agentDisplay = agent != null ? capitalize(agent) : null;
        if (agentDisplay != null) {
            return "<html>" + model + " - <font color='#3A7FBF'><b>" + agentDisplay + "</b></font>";
        }
        return model;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
    }

    /** Returns true if the option value is meaningless for models that need a real thinking level. */
    private static boolean isDefaultOrEmptyOption(SessionConfigSelectOption o) {
        if (o.value() == null || o.value().isBlank()) return true;
        String v = o.value().toLowerCase(Locale.ROOT);
        return "default".equals(v) || "none".equals(v);
    }



    public void setOnModelSelectedCallback(Runnable r) {
        this.onModelSelectedCallback = r;
    }

    public void setOnModeSelectedCallback(Runnable r) {
        this.onModeSelectedCallback = r;
    }

    public void setOnThinkingSelectedCallback(Runnable r) {
        this.onThinkingSelectedCallback = r;
    }

    /** Track whether a user message is being processed. */
    public void setProcessing(boolean processing) {
        this.processing = processing;
        SwingUtilities.invokeLater(this::applyEnabledState);
    }

    /** Apply the stored per-combo enabled flags gated by the processing state. */
    public void applyEnabledState() {
        modelCombo.setEnabled(modelEnabled && !processing);
        modeCombo.setEnabled(agentEnabled && !processing);
        thinkingCombo.setEnabled(thinkingEnabled && !processing);
        boolean enabled = booleanEnabled && !processing;
        for (JCheckBox toggle : booleanToggles.values()) {
            toggle.setEnabled(enabled);
        }
    }

    /** Rebuilds the boolean checkbox row from the latest config options. Runs on the EDT. */
    private void updateBooleanControls(List<SessionConfigOption> options) {
        booleanToggles.clear();
        booleanOptionsPanel.removeAll();
        if (options != null) {
            for (SessionConfigOption opt : options) {
                if (!opt.isBoolean() || nonBlank(opt.id()) == null) {
                    continue;
                }
                String id = opt.id();
                String label = opt.name() != null && !opt.name().isBlank() ? opt.name() : id;
                JCheckBox toggle = new JCheckBox(label, opt.currentBooleanValue());
                toggle.setOpaque(false);
                toggle.setToolTipText(opt.description());
                toggle.addActionListener(e -> {
                    if (isUpdatingConfigControls) {
                        return;
                    }
                    boolean value = toggle.isSelected();
                    String currentId = sessionService.get().getCurrentSessionId();
                    if (currentId == null) {
                        return;
                    }
                    LOG.fine("Config update: {0}={1} for session {2}",
                            new Object[]{id, value, currentId});
                    sessionService.get().setSessionConfigOption(currentId, id, value)
                            .exceptionally(ex -> {
                                LOG.warn("Failed to set config {0}: {1}", id, ExceptionUtils.getMessage(ex));
                                SwingUtilities.invokeLater(() -> {
                                    isUpdatingConfigControls = true;
                                    try {
                                        toggle.setSelected(!value);
                                    } finally {
                                        isUpdatingConfigControls = false;
                                    }
                                });
                                return null;
                            });
                });
                booleanToggles.put(id, toggle);
                booleanOptionsPanel.add(toggle);
            }
        }
        booleanEnabled = !booleanToggles.isEmpty();
        booleanOptionsPanel.setVisible(booleanEnabled);
        if (booleanEnabled) {
            if (booleanOptionsPanel.getParent() != configPanel) {
                GridBagConstraints bgc = new GridBagConstraints();
                bgc.gridx = 0;
                bgc.gridy = 1;
                bgc.gridwidth = 4;
                bgc.weightx = 1.0;
                bgc.fill = GridBagConstraints.HORIZONTAL;
                bgc.insets = new Insets(2, 0, 0, 0);
                configPanel.add(booleanOptionsPanel, bgc);
            }
        } else if (booleanOptionsPanel.getParent() != null) {
            Container parent = booleanOptionsPanel.getParent();
            parent.remove(booleanOptionsPanel);
        }
        configPanel.revalidate();
        configPanel.repaint();
    }

    /** Drops the previous session's boolean toggles and their ids. */
    private void clearBooleanControls() {
        booleanToggles.clear();
        booleanOptionsPanel.removeAll();
        booleanEnabled = false;
        booleanOptionsPanel.setVisible(false);
        if (booleanOptionsPanel.getParent() != null) {
            Container parent = booleanOptionsPanel.getParent();
            parent.remove(booleanOptionsPanel);
        }
        configPanel.revalidate();
        configPanel.repaint();
    }

    /** Test seam: the boolean option id to its checkbox. */
    Map<String, JCheckBox> getBooleanToggles() {
        return booleanToggles;
    }

    /** Test seam: whether the boolean checkbox row is currently exposed. */
    JPanel getBooleanOptionsPanel() {
        return booleanOptionsPanel;
    }

}
