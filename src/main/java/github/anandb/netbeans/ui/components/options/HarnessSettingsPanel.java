package github.anandb.netbeans.ui.components.options;

import java.awt.Component;
import java.util.Locale;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.ListCellRenderer;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import org.openide.util.RequestProcessor;

import github.anandb.netbeans.model.Harness;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.Effect;
import github.anandb.netbeans.support.HarnessSelection;
import github.anandb.netbeans.support.AdminPrefs;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Service page: executable path, process arguments, harness choice, WSL discovery,
 * path validation and the message saving directory.
 */
final class HarnessSettingsPanel {

    /** WSL probes spawn a process each, so they run here rather than on the EDT. */
    private static final RequestProcessor DISCOVERY_RP =
            new RequestProcessor("ACP-Options-BinaryDiscovery", 1); // NOI18N

    private final Runnable onChange;
    private final JPanel page;
    private JComboBox<String> pathCombo;
    private JLabel pathErrorLabel;
    private JButton browseButton;
    private JTextField argsField;
    private JLabel argsHintLabel;
    private JCheckBox useWslCheckbox;
    private JComboBox<HarnessSelection.Selection> harnessCombo;
    private JLabel harnessHintLabel;
    private JButton harnessUseDetectedButton;
    private JPanel harnessHintRow;
    private JTextField saveDirectoryField;
    private JButton saveDirectoryBrowseButton;

    /** Maps raw path → display label (e.g. "/usr/local/bin/opencode" → "/usr/local/bin/opencode (WSL)"). */
    private final Map<String, String> pathLabels = new LinkedHashMap<>();

    /** Invalidates a probe whose results would land after a newer {@link #load()}. */
    private volatile int wslDiscoveryGeneration;
    private boolean userEditedPath;

    /** Values shown by {@link #load()}; an untouched restart-scoped setting is never rewritten. */
    private String loadedExecutablePath;
    private String loadedProcessArguments;
    private String loadedHarnessId;
    private String loadedHarnessName;
    private boolean loadedUseWsl;

    HarnessSettingsPanel(Runnable onChange) {
        this.onChange = onChange;
        this.page = buildPage();
    }

    JPanel component() {
        return page;
    }

    JComboBox<HarnessSelection.Selection> harnessCombo() {
        return harnessCombo;
    }

    JLabel harnessHintLabel() {
        return harnessHintLabel;
    }

    private JPanel buildPage() {
        JPanel servicePanel = OptionsUiSupport.createSectionPanel("LBL_ServiceHeader");
        servicePanel.setLayout(new GridBagLayout());
        int row = 0;

        JLabel executableLabel = new JLabel(
                OptionsUiSupport.scopedLabel("LBL_ExecutablePath", Effect.IDE_RESTART));
        executableLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ExecutablePath"));
        servicePanel.add(executableLabel, UIUtils.createGbc(0, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        pathCombo = new JComboBox<>();
        pathCombo.setEditable(true);
        pathCombo.setRenderer(new PathComboRenderer());
        pathCombo.setToolTipText(OptionsUiSupport.tooltip("TT_ExecutablePath"));
        pathCombo.addActionListener(evt -> {
            if (pathCombo.isPopupVisible()) {
                userEditedPath = true;
                // Auto-fill launch args from catalog when user picks a known harness
                String path = getExecutablePath();
                String binName = BinaryResolver.binaryNameFromPath(path);
                Harness h = binName != null ? HarnessCatalog.byBinaryName(binName) : null;
                if (h != null) {
                    argsField.setText(h.launchArgs());
                }
                updateGeminiModelHint();
                onPathChanged();
            }
        });
        pathCombo.getEditor().getEditorComponent().addKeyListener(new KeyAdapter() {
            @Override
            public void keyReleased(KeyEvent evt) {
                userEditedPath = true;
                onPathChanged();
            }
        });
        servicePanel.add(pathCombo, UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5)));

        browseButton = new JButton();
        browseButton.setText(UIUtils.msg("BTN_Browse"));
        browseButton.setToolTipText(OptionsUiSupport.tooltip("TT_BrowseExecutable"));
        browseButton.addActionListener(evt -> browseButtonActionPerformed());
        servicePanel.add(browseButton, UIUtils.createGbc(2, row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 0)));

        pathErrorLabel = new JLabel();
        pathErrorLabel.setForeground(UIManager.getColor("Panel.foreground"));
        pathErrorLabel.setFont(pathErrorLabel.getFont().deriveFont(Font.ITALIC,
                pathErrorLabel.getFont().getSize() - 1f));
        // Hidden while empty: an invisible row must not open a gap the other rows do not have.
        pathErrorLabel.setVisible(false);
        GridBagConstraints errGbc = UIUtils.createGbc(1, ++row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5));
        errGbc.gridwidth = 2;
        errGbc.ipady = 0;
        servicePanel.add(pathErrorLabel, errGbc);

        JLabel argsLabel = new JLabel(
                OptionsUiSupport.scopedLabel("LBL_ProcessArguments", Effect.IDE_RESTART));
        argsLabel.setToolTipText(OptionsUiSupport.tooltip("TT_ProcessArguments"));
        servicePanel.add(argsLabel, UIUtils.createGbc(0, ++row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        argsField = new JTextField(40);
        argsField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyReleased(KeyEvent evt) {
                onChange.run();
            }
        });
        argsField.setToolTipText(OptionsUiSupport.tooltip("TT_ProcessArguments"));
        servicePanel.add(argsField, UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5)));

        argsHintLabel = new JLabel();
        argsHintLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        argsHintLabel.setFont(argsHintLabel.getFont().deriveFont(Font.ITALIC,
                argsHintLabel.getFont().getSize() - 1f));
        GridBagConstraints hintGbc = UIUtils.createGbc(1, ++row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5));
        hintGbc.gridwidth = 2;
        servicePanel.add(argsHintLabel, hintGbc);

        // A container launcher (docker/podman) can never name the harness inside the image,
        // so the user's explicit choice is the normal path there. Placed after the args
        // because those arguments belong to the launcher, not to the harness.
        harnessCombo = new JComboBox<>();
        AdminPrefs admin = AdminPrefs.current();
        // Auto-detect and the explicit Generic ACP fallback both resolve to
        // the unknown harness; in managed mode they appear only when the
        // admin permits Generic ACP.
        if (admin.isGenericAcpAllowed()) {
            harnessCombo.addItem(new HarnessSelection.Selection(HarnessCatalog.UNKNOWN, true));
            harnessCombo.addItem(new HarnessSelection.Selection(HarnessCatalog.UNKNOWN, false));
        }
        for (Harness harness : HarnessCatalog.sortedByName()) {
            if (admin.harnessAllowlist() == null || admin.harnessAllowlist().contains(harness.id())) {
                harnessCombo.addItem(new HarnessSelection.Selection(harness, false));
            }
        }
        harnessCombo.setRenderer(new HarnessChoiceRenderer());
        harnessCombo.setToolTipText(OptionsUiSupport.tooltip("TT_Harness"));
        if (admin.harnessAllowlist() != null) {
            harnessCombo.setEnabled(false);
            harnessCombo.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
        }
        harnessCombo.addActionListener(evt -> {
            refreshHarnessHint();
            updateGeminiModelHint();
            onChange.run();
        });
        JLabel harnessLabel = new JLabel(
                OptionsUiSupport.scopedLabel("LBL_Harness", Effect.IDE_RESTART));
        harnessLabel.setToolTipText(OptionsUiSupport.tooltip("TT_Harness"));
        harnessLabel.setLabelFor(harnessCombo);
        servicePanel.add(harnessLabel, UIUtils.createGbc(0, ++row, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));
        servicePanel.add(harnessCombo, UIUtils.createGbc(1, row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5)));

        harnessHintRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        harnessHintRow.setOpaque(false);
        harnessHintLabel = new JLabel();
        harnessHintLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        harnessHintLabel.setFont(harnessHintLabel.getFont()
                .deriveFont(Font.ITALIC, harnessHintLabel.getFont().getSize() - 1f));
        harnessUseDetectedButton = new JButton();
        UIUtils.flattenButton(harnessUseDetectedButton);
        harnessUseDetectedButton.setMargin(new Insets(0, 0, 0, 0));
        harnessUseDetectedButton.setForeground(UIManager.getColor("Label.foreground"));
        harnessUseDetectedButton.addActionListener(evt -> useDetectedHarness());
        harnessHintRow.add(harnessHintLabel);
        harnessHintRow.add(harnessUseDetectedButton);
        GridBagConstraints harnessHintGbc = UIUtils.createGbc(1, ++row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5));
        harnessHintGbc.gridwidth = 2;
        servicePanel.add(harnessHintRow, harnessHintGbc);

        useWslCheckbox = UIUtils.createCheckBox(
                OptionsUiSupport.scopedLabel("LBL_UseWsl", Effect.IDE_RESTART),
                OptionsUiSupport.tooltip("TT_UseWsl"), onChange);
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (isWindows) {
            GridBagConstraints gbcWsl = UIUtils.createGbc(0, ++row, 1.0, 0, GridBagConstraints.HORIZONTAL,
                    GridBagConstraints.WEST, new Insets(0, 12, 5, 0));
            gbcWsl.gridwidth = 3;
            servicePanel.add(useWslCheckbox, gbcWsl);
        }

        // --- Message Saving (its own group on the Assistant page) ---
        JPanel savePanel = OptionsUiSupport.createSectionPanel("LBL_SaveHeader");
        savePanel.setLayout(new GridBagLayout());
        JLabel saveDirLabel = UIUtils.createLabel(
                OptionsUiSupport.scopedLabel("LBL_SaveDirectory", Effect.IMMEDIATE),
                OptionsUiSupport.tooltip("TT_SaveDirectory"));
        savePanel.add(saveDirLabel, UIUtils.createGbc(0, 0, 0.0, 0, GridBagConstraints.NONE,
                GridBagConstraints.WEST, new Insets(0, 12, 5, 5)));

        saveDirectoryField = new JTextField(18);
        saveDirLabel.setLabelFor(saveDirectoryField);
        saveDirectoryField.setToolTipText(OptionsUiSupport.tooltip("TT_SaveDirectory"));
        saveDirectoryField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyReleased(KeyEvent evt) {
                onChange.run();
            }
        });
        savePanel.add(saveDirectoryField, UIUtils.createGbc(1, 0, 1.0, 0, GridBagConstraints.HORIZONTAL,
                GridBagConstraints.WEST, new Insets(0, 0, 5, 5)));

        saveDirectoryBrowseButton = new JButton();
        saveDirectoryBrowseButton.setText(UIUtils.msg("BTN_Browse"));
        saveDirectoryBrowseButton.setToolTipText(OptionsUiSupport.tooltip("TT_SaveDirectory"));
        saveDirectoryBrowseButton.addActionListener(evt -> saveDirectoryBrowseButtonActionPerformed());
        savePanel.add(saveDirectoryBrowseButton, UIUtils.createGbc(2, 0, 0.0, 0,
                GridBagConstraints.NONE, GridBagConstraints.WEST, new Insets(0, 0, 5, 0)));

        JPanel servicePage = new JPanel();
        servicePage.setOpaque(false);
        servicePage.setLayout(new BoxLayout(servicePage, BoxLayout.Y_AXIS));
        servicePage.add(servicePanel);
        servicePage.add(savePanel);
        return servicePage;
    }

    /** True when a probed binary name belongs to a harness the admin permits. */
    private static boolean isCandidatePermitted(String binaryName) {
        AdminPrefs admin = AdminPrefs.current();
        if (admin.harnessAllowlist() == null) {
            return true;
        }
        Harness detected = HarnessSelection.detect(binaryName);
        if (detected == HarnessCatalog.UNKNOWN) {
            return admin.isGenericAcpAllowed();
        }
        return admin.harnessAllowlist().contains(detected.id());
    }

    void load() {
        userEditedPath = false;
        String savedPath = PluginSettings.getExecutablePath();

        // Discover known binaries on PATH. Native probing only stats the filesystem; the
        // WSL probe spawns wsl.exe per name (up to 2 s each) and so runs off the EDT.
        boolean useWsl = BinaryResolver.isWslAvailable();
        String[] nativeCandidates = BinaryResolver.nativeHarnessNames();
        pathLabels.clear();
        pathCombo.removeAllItems();
        String detectedFirst = null;
        for (String name : nativeCandidates) {
            if (!isCandidatePermitted(name)) {
                continue;
            }
            String found = BinaryResolver.findOnPath(name);
            if (found != null) {
                String path = useWsl ? BinaryResolver.toWslPath(found) : found;
                pathCombo.addItem(path);
                pathLabels.put(path, path);
                if (detectedFirst == null) {
                    detectedFirst = path;
                }
            }
        }
        discoverWslBinariesAsync(useWsl);

        if (savedPath != null && !savedPath.isEmpty()) {
            // Convert Windows path to WSL mount path when WSL mode is on
            String matchPath = useWsl ? BinaryResolver.toWslPath(savedPath) : savedPath;
            boolean found = false;
            for (int i = 0; i < pathCombo.getItemCount(); i++) {
                if (matchPath.equals(pathCombo.getItemAt(i))) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                pathCombo.insertItemAt(matchPath, 0);
                pathLabels.put(matchPath, matchPath);
            }
            pathCombo.setSelectedItem(matchPath);
        } else if (detectedFirst != null && !AdminPrefs.current().isFailClosed()
                && !(PluginSettings.isExecutablePathLocked()
                        && PluginSettings.getExecutablePath().isBlank())) {
            pathCombo.setSelectedItem(detectedFirst);
        } else {
            pathCombo.getEditor().setItem("");
        }

        argsField.setText(PluginSettings.getProcessArguments());

        // Stored id wins when the path cannot explain it (custom binary or container
        // launcher); otherwise the state is Auto-detect with the path as the source.
        HarnessSelection.Selection storedChoice = HarnessSelection.resolve(
                PlatformBridge.prefStoreSafe().get(PreferenceKeys.ACP_HARNESS_ID, null),
                BinaryResolver.binaryNameFromPath(getExecutablePath()));
        if (AdminPrefs.current().harnessAllowlist() != null && !storedChoice.auto()) {
            Harness chosen = storedChoice.harness();
            boolean allowed = chosen == HarnessCatalog.UNKNOWN
                    ? AdminPrefs.current().isGenericAcpAllowed()
                    : AdminPrefs.current().harnessAllowlist().contains(chosen.id());
            if (!allowed) {
                storedChoice = new HarnessSelection.Selection(HarnessCatalog.UNKNOWN, true);
            }
        }
        if (PluginSettings.isLocked(PreferenceKeys.ACP_EXECUTABLE_PATH)) {
            pathCombo.setEnabled(false);
            pathCombo.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
            browseButton.setEnabled(false);
            browseButton.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
        }
        if (PluginSettings.isLocked(PreferenceKeys.PROCESS_ARGUMENTS)) {
            argsField.setEnabled(false);
            argsField.setToolTipText(UIUtils.msg("LBL_ManagedByAdministrator"));
        }
        if (storedChoice.auto()) {
            if (harnessCombo.getItemCount() > 0) {
                harnessCombo.setSelectedIndex(0);
            }
        } else {
            harnessCombo.setSelectedItem(storedChoice);
        }
        refreshHarnessHint();

        saveDirectoryField.setText(PluginSettings.getMessageSaveDirectory());
        useWslCheckbox.setSelected(PluginSettings.isUseWsl());
        updateGeminiModelHint();

        loadedExecutablePath = getExecutablePath();
        loadedProcessArguments = argsField.getText();
        loadedHarnessId = PlatformBridge.prefStoreSafe().get(PreferenceKeys.ACP_HARNESS_ID, "");
        loadedHarnessName = PlatformBridge.prefStoreSafe().get(PreferenceKeys.ACP_HARNESS_DISPLAY_NAME, "");
        loadedUseWsl = useWslCheckbox.isSelected();
    }

    void store() {
        String pathToSave = getExecutablePath();
        String argsToSave = argsField.getText();
        // Persist process settings only when they changed: an Appearance-only save must not
        // rewrite the binary path/args, which would fire the restart notification.
        if (!Objects.equals(pathToSave, loadedExecutablePath)) {
            PluginSettings.setExecutablePath(pathToSave);
        }
        if (!Objects.equals(argsToSave, loadedProcessArguments)) {
            PluginSettings.setProcessArguments(argsToSave);
        }
        // Only an explicit choice overrides binary detection for later launches.
        String binName = BinaryResolver.binaryNameFromPath(pathToSave);
        HarnessSelection.Selection choice = (HarnessSelection.Selection) harnessCombo.getSelectedItem();
        String harnessIdToSave = HarnessSelection.harnessId(choice, binName);
        String harnessNameToSave = HarnessSelection.displayName(choice, binName);
        if (!Objects.equals(harnessIdToSave, loadedHarnessId)) {
            PluginSettings.setConfiguredHarnessId(harnessIdToSave);
        }
        if (!Objects.equals(harnessNameToSave, loadedHarnessName)) {
            PluginSettings.setConfiguredHarnessDisplayName(harnessNameToSave);
        }
        PluginSettings.setMessageSaveDirectory(saveDirectoryField.getText());
        boolean useWslToSave = useWslCheckbox.isSelected();
        if (useWslToSave != loadedUseWsl) {
            PluginSettings.setUseWsl(useWslToSave);
        }
        loadedExecutablePath = pathToSave;
        loadedProcessArguments = argsToSave;
        loadedHarnessId = harnessIdToSave;
        loadedHarnessName = harnessNameToSave;
        loadedUseWsl = useWslToSave;
    }

    boolean valid() {
        if (!userEditedPath) {
            setPathError("");
            return true;
        }
        String path = getExecutablePath();
        if (isBlank(path)) {
            setPathError(UIUtils.msg("ERR_EmptyPath"));
            pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
            return false;
        }
        if (AdminPrefs.current().harnessAllowlist() != null) {
            String binary = BinaryResolver.binaryNameFromPath(path);
            boolean container = binary != null
                    && HarnessSelection.launcherKind(binary) == HarnessSelection.Launcher.CONTAINER;
            if (!container && !isCandidatePermitted(binary)) {
                setPathError(UIUtils.msg("LBL_ManagedByAdministrator"));
                pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
                return false;
            }
        }
        // WSL-internal paths (e.g. /usr/local/bin/goose) never exist on the
        // Windows filesystem. Accept them under the same condition the runtime
        // resolver uses (BinaryResolver.findExecutablePathOrNull) so the
        // options panel does not block valid WSL launches.
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (path.startsWith("/") && isWindows) {
            if (!BinaryResolver.isWslAvailable()) {
                setPathError(UIUtils.msg("ERR_WslNotAvailable"));
                pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
                return false;
            }
            setPathError("");
            return true;
        }
        File f = new File(path.trim());
        if (!f.exists()) {
            setPathError(UIUtils.msg("ERR_PathNotFound"));
            pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
            return false;
        }
        if (!f.isFile()) {
            setPathError(UIUtils.msg("ERR_PathNotFile"));
            pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
            return false;
        }
        if (!f.canExecute()) {
            setPathError(UIUtils.msg("ERR_PathNotExecutable"));
            pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
            return false;
        }
        if (isWindows) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".exe") && !lower.endsWith(".cmd") && !lower.endsWith(".bat")) {
                setPathError(UIUtils.msg("ERR_MissingExeExtension"));
                pathErrorLabel.setForeground(UIManager.getColor("Label.errorForeground"));
                return false;
            }
        }
        setPathError("");
        return true;
    }

    private void browseButtonActionPerformed() {
        JFileChooser chooser = new JFileChooser();
        String currentPath = getExecutablePath();
        if (!currentPath.isEmpty()) {
            File currentFile = new File(currentPath);
            if (currentFile.exists()) {
                chooser.setSelectedFile(currentFile);
            }
        }
        chooser.setDialogTitle(UIUtils.msg("TITLE_SelectExecutable"));
        if (chooser.showOpenDialog(page) == JFileChooser.APPROVE_OPTION) {
            userEditedPath = true;
            pathCombo.getEditor().setItem(chooser.getSelectedFile().getAbsolutePath());
            onPathChanged();
        }
    }

    private void saveDirectoryBrowseButtonActionPerformed() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle(UIUtils.msg("TITLE_SelectSaveDirectory"));
        String currentPath = saveDirectoryField.getText().trim();
        if (!currentPath.isEmpty()) {
            File currentDir = new File(currentPath);
            if (currentDir.isDirectory()) {
                chooser.setCurrentDirectory(currentDir);
            }
        }
        if (chooser.showOpenDialog(page) == JFileChooser.APPROVE_OPTION) {
            saveDirectoryField.setText(chooser.getSelectedFile().getAbsolutePath());
            onChange.run();
        }
    }

    private void discoverWslBinariesAsync(boolean useWsl) {
        int generation = ++wslDiscoveryGeneration;
        if (!useWsl) {
            return;
        }
        String[] candidates = BinaryResolver.linuxHarnessNames();
        DISCOVERY_RP.post(() -> {
            List<String> found = new ArrayList<>();
            for (String name : candidates) {
                if (generation != wslDiscoveryGeneration) {
                    return; // superseded by a newer load() — stop spawning wsl.exe
                }
                String path = BinaryResolver.findOnWslPath(name);
                if (path != null) {
                    found.add(path);
                }
            }
            if (!found.isEmpty()) {
                SwingUtilities.invokeLater(() -> applyWslCandidates(generation, found));
            }
        });
    }

    /** Appends asynchronously probed WSL binaries to the path combo, unless the state moved on. */
    private void applyWslCandidates(int generation, List<String> found) {
        if (generation != wslDiscoveryGeneration) {
            return; // a newer load() superseded this probe
        }
        Object previousSelection = pathCombo.getSelectedItem();
        Object editorItem = pathCombo.getEditor().getItem();
        String previousEditorText = editorItem != null ? editorItem.toString() : "";
        boolean selectionMade = userEditedPath || !isBlank(getExecutablePath());
        boolean added = false;
        for (String path : found) {
            if (pathLabels.containsKey(path)) {
                continue; // native + WSL can resolve to the same path
            }
            pathLabels.put(path, path + " (WSL)");
            pathCombo.addItem(path);
            added = true;
        }
        if (!added) {
            return;
        }
        if (selectionMade) {
            // DefaultComboBoxModel auto-selects the first item added to an empty model, which
            // replaces text the user is still typing: put the pre-probe value back.
            pathCombo.setSelectedItem(previousSelection != null ? previousSelection : previousEditorText);
            return;
        }
        // The first added item is now the selection; refresh the hint that depends on the path.
        updateGeminiModelHint();
        refreshHarnessHint();
    }

    private void updateGeminiModelHint() {
        Harness h = effectiveHarness();
        if (h != null && h.requiresModelInSettings()) {
            argsHintLabel.setText(UIUtils.msg("MSG_ModelRequiredInSettings", h.displayName()));
            argsHintLabel.setVisible(true);
        } else if (h != null && HarnessCatalog.GEMINI.id().equals(h.id())) {
            argsHintLabel.setText(UIUtils.msg("MSG_GeminiDefaultModel"));
            argsHintLabel.setVisible(true);
        } else {
            argsHintLabel.setText("");
            argsHintLabel.setVisible(false);
        }
    }

    /** Explicit harness choice when one is made, otherwise the harness detected from the path. */
    private Harness effectiveHarness() {
        if (harnessCombo.getSelectedItem()
                instanceof HarnessSelection.Selection selection && !selection.auto()) {
            return selection.harness();
        }
        return detectedHarness();
    }

    /** Harness detected from the current path, or {@link HarnessCatalog#UNKNOWN}. */
    private Harness detectedHarness() {
        return HarnessSelection.detect(BinaryResolver.binaryNameFromPath(getExecutablePath()));
    }

    /** Renders the Auto item with the current detection result inline. */
    private class HarnessChoiceRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            setToolTipText(null);
            if (value instanceof HarnessSelection.Selection selection) {
                setText(harnessChoiceLabel(selection));
                Harness harness = selection.harness();
                if (harness.hasLimitedSupport() && !harness.limitations().isBlank()) {
                    setToolTipText(harness.limitations());
                }
            }
            return this;
        }
    }

    /** Label for one combo entry; Auto names the detected harness when there is one. */
    private String harnessChoiceLabel(HarnessSelection.Selection selection) {
        if (!selection.auto()) {
            Harness harness = selection.harness();
            return harness.hasLimitedSupport()
                    ? UIUtils.msg("OPT_Harness_Limited", harness.displayName())
                    : harness.displayName();
        }
        Harness detected = detectedHarness();
        return detected == HarnessCatalog.UNKNOWN
                ? UIUtils.msg("OPT_Harness_AutoDetectUnknown")
                : UIUtils.msg("OPT_Harness_AutoDetect", detected.displayName());
    }

    /**
     * Rewrites the hint for the current path and selection. An explicit choice is never
     * replaced here; a mismatch is surfaced as a one-click switch instead.
     */
    private void refreshHarnessHint() {
        if (harnessCombo == null) {
            return;
        }
        String binaryName = BinaryResolver.binaryNameFromPath(getExecutablePath());
        Harness detected = HarnessSelection.detect(binaryName);
        HarnessSelection.Selection selection =
                (HarnessSelection.Selection) harnessCombo.getSelectedItem();
        boolean auto = selection == null || selection.auto();
        boolean conflict = !auto && detected != HarnessCatalog.UNKNOWN && detected != selection.harness();
        if (conflict) {
            harnessHintLabel.setText(UIUtils.msg("HLP_HarnessConflict",
                    detected.displayName(), selection.harness().displayName()));
            harnessUseDetectedButton.setText(UIUtils.msg("BTN_HarnessUseDetected", detected.displayName()));
        } else if (!auto) {
            harnessHintLabel.setText(UIUtils.msg("HLP_HarnessManual"));
        } else if (detected != HarnessCatalog.UNKNOWN) {
            harnessHintLabel.setText(UIUtils.msg("HLP_HarnessDetected"));
        } else if (HarnessSelection.launcherKind(binaryName) == HarnessSelection.Launcher.CONTAINER) {
            harnessHintLabel.setText(UIUtils.msg("HLP_HarnessContainer"));
        } else {
            harnessHintLabel.setText(UIUtils.msg("HLP_HarnessNotDetected"));
        }
        harnessUseDetectedButton.setVisible(conflict);
        harnessHintRow.revalidate();
        harnessCombo.repaint();
    }

    /** Conflict shortcut: trust the binary name and drop back to Auto-detect. */
    private void useDetectedHarness() {
        harnessCombo.setSelectedIndex(0);
        refreshHarnessHint();
        onChange.run();
    }

    /** Path field changed: re-run detection without touching an explicit harness choice. */
    private void onPathChanged() {
        refreshHarnessHint();
        // Auto mode derives the harness from the path, so the model hint
        // must track path edits too, not just combo selections.
        updateGeminiModelHint();
        onChange.run();
    }

    /** Returns the currently selected/entered executable path from the combo. */
    private String getExecutablePath() {
        Object item = pathCombo.getSelectedItem();
        return item != null ? item.toString().trim() : "";
    }

    /** An empty message hides its row, so the grid keeps one gap between every field row. */
    private void setPathError(String text) {
        pathErrorLabel.setText(text);
        pathErrorLabel.setVisible(!text.isEmpty());
    }

    /** Renderer that shows WSL suffix on WSL-native entries. */
    private class PathComboRenderer extends JLabel implements ListCellRenderer<String> {
        @Override
        public Component getListCellRendererComponent(JList<? extends String> list, String value,
                int index, boolean isSelected, boolean cellHasFocus) {
            setText(value != null ? pathLabels.getOrDefault(value, value) : "");
            setFont(list.getFont());
            if (isSelected) {
                setBackground(list.getSelectionBackground());
                setForeground(list.getSelectionForeground());
            } else {
                setBackground(list.getBackground());
                setForeground(list.getForeground());
            }
            setOpaque(true);
            return this;
        }
    }
}
