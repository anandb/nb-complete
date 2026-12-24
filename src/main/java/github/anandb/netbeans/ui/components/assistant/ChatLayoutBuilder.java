package github.anandb.netbeans.ui.components.assistant;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.KeyboardFocusManager;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.nio.file.Path;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.KeyEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;

import org.openide.DialogDisplayer;
import org.openide.NotifyDescriptor;
import org.openide.util.ImageUtilities;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.AcpFsPolicy;
import github.anandb.netbeans.support.AgentUtils;
import github.anandb.netbeans.support.AppLinks;
import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.PermissionAutoAllow;
import github.anandb.netbeans.support.PluginSettings;
import github.anandb.netbeans.support.PreferenceKeys;
import github.anandb.netbeans.support.ShortcutUtils;
import github.anandb.netbeans.support.UserGuideOpener;
import github.anandb.netbeans.support.WireLogger;

import github.anandb.netbeans.contract.UpdateCheckerControl;
import github.anandb.netbeans.contract.UpdateCheckerControl.ReleaseNotesStatus;
import github.anandb.netbeans.contract.UpdateCheckerControl.UpdateCheckResult;
import github.anandb.netbeans.model.HarnessCatalog;
import github.anandb.netbeans.model.SessionItem;
import github.anandb.netbeans.support.BrowserUtils;
import javax.swing.JComponent;
import javax.swing.Timer;
import github.anandb.netbeans.ui.components.chat.MessageFilterManager;
import github.anandb.netbeans.ui.components.chat.ChatThreadPanel;
import github.anandb.netbeans.ui.components.composer.PlaceholderTextArea;
import github.anandb.netbeans.ui.components.composer.ShowHistoryAction;
import github.anandb.netbeans.ui.components.session.ConfigPanelController;
import github.anandb.netbeans.ui.components.session.SessionArchive;
import github.anandb.netbeans.ui.components.permission.PermissionRequestPanel;
import github.anandb.netbeans.ui.rendering.ThemeManager;
import github.anandb.netbeans.ui.rendering.RaisedIcon;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.components.options.KeyboardShortcutsDialog;
import github.anandb.netbeans.ui.components.stats.ContextUsageMeter;
import github.anandb.netbeans.ui.common.CircularSpinner;
import github.anandb.netbeans.ui.common.PulsingToggleButton;
import github.anandb.netbeans.ui.common.UIUtils;

// DSL-CONTROLLER: not a view — newSessionDebounceTimer (300ms) lives here per
// docs/agent/coding-rules.md. Construction body is the Phase 2 seam target (ChatLayoutSpec);
// the debounce timer stays imperative.
public final class ChatLayoutBuilder {

    /** Harness binary scan; a PATH/WSL probe must not hold a common-pool thread. */
    private static final RequestProcessor SCAN_RP = new RequestProcessor("ACP-HarnessScan", 1);

    private final AssistantTopComponent topComponent;
    private final ChatThreadPanel chatPanel;
    private final ConfigPanelController configPanelController;

    private UIUtils.WrappingComboBox<?> sessionDropdown;
    private JButton hideBtn;
    private JButton showHiddenBtn;
    private AttentionButton newSessionBtn;
    private JButton renameSessionBtn;
    private JButton toggleBlocksBtn;
    private JButton keepBtn;
    private JButton filterBtn;
    private JButton helpBtn;
    private JButton headerCollapseBtn;
    private JButton headerRestoreBtn;
    private AWTEventListener hoverRestoreListener;
    private JButton toggleOptionsBtn;
    private JLabel statusLabel;
    private JLabel versionLabel;
    private CwdLabel cwdLabel;
    private PlaceholderTextArea inputArea;
    private JScrollPane inputScrollPane;
    private JPanel header;
    private boolean headerCollapsed;
    private JButton sendBtn;
    private JButton stopBtn;
    private CircularSpinner startupSpinner;
    private JButton restartServerBtn;
    private JButton refreshBtn;
    private JButton exportBtn;
    private JPanel rightStatusPanel;

    private ContextUsageMeter contextUsageMeter;
    private PermissionRequestPanel permissionPanel;
    private PermissionRequestPanel configConfirmPanel;
    private final Timer newSessionDebounceTimer;

    ChatLayoutBuilder(AssistantTopComponent topComponent, ChatThreadPanel chatPanel,
            ConfigPanelController configPanelController) {
        this.topComponent = topComponent;
        this.chatPanel = chatPanel;
        this.configPanelController = configPanelController;
        this.newSessionDebounceTimer = new Timer(300, e -> fireNewSession());
        this.newSessionDebounceTimer.setRepeats(false);
    }

    /**
     * Ink width fraction of each header asset at its own viewBox size, measured by
     * rasterizing the SVG and taking the alpha bounding box (240 px render):
     * lock 0.75, help 0.717.
     * <p>
     * The line-art glyphs leave a lot of padding, so at the toolbar size their ink reads
     * narrower than the padlock's solid body. The padlock is drawn from these fractions so
     * its ink ends up as wide as the help glyph at the default toolbar size.
     */
    private static final double LOCK_INK_WIDTH = 0.75;
    private static final double HELP_INK_WIDTH = 0.717;

    private static int lockIconSize() {
        int base = PluginSettings.getToolbarIconSize();
        return Math.max(1, Math.round((float) (base * HELP_INK_WIDTH / LOCK_INK_WIDTH)));
    }

    /**
     * The padlock's ink fills its square box, so it is geometrically centered yet reads low —
     * the body outweighs the shackle. Lift it by ~8% of its own size for optical centering
     * with the help glyph.
     */
    private static int lockRisePx() {
        return Math.max(1, Math.round(lockIconSize() * 0.08f));
    }

    /**
     * Replaces the factory's full-size padlock with the smaller, optically raised one.
     * The factory sized the button from the original asset, so the preferred size is
     * recalculated after the swap.
     */
    private static void applyLockIcon(PulsingToggleButton button) {
        Icon lock = ThemeManager.getIcon("lock.svg", lockIconSize());
        if (lock == null) {
            return;
        }
        int rise = lockRisePx();
        button.setIcon(new RaisedIcon(lock, rise));
        Icon disabled = ImageUtilities.createDisabledIcon(lock);
        if (disabled != null) {
            button.setDisabledIcon(new RaisedIcon(disabled, rise));
        }
        UIUtils.recalcToolbarButtonSize(button);
    }

    JPanel buildHeader() {
        header = new JPanel(new BorderLayout());
        header.setBorder(new EmptyBorder(8, 12, 8, 12));

        JPanel topBar = new JPanel(new BorderLayout(8, 0));
        topBar.setOpaque(false);

        sessionDropdown = new UIUtils.WrappingComboBox<>();
        UIUtils.setAccessible(sessionDropdown,
                UIUtils.msg("ACR_SessionSelector"),
                UIUtils.msg("ACR_SessionSelectorDesc"));
        sessionDropdown.addActionListener(e -> {
            if (!sessionDropdown.isPopupVisible()) {
                Object sel = sessionDropdown.getSelectedItem();
                if (sel instanceof SessionItem item) {
                    sessionDropdown.setToolTipText(item.title());
                }
            }
        });

        // Right-click context menu on session dropdown — install via
        // componentPopupMenu so Swing's JComponent handles popup trigger
        sessionDropdown.setComponentPopupMenu(new JPopupMenu() {
            @Override
            public void show(Component invoker, int x, int y) {
                removeAll();
                Object sel = sessionDropdown.getSelectedItem();
                if (sel instanceof SessionItem item) {
                    String sessionId = item.session().id();
                    var tmpSc = PlatformBridge.sessionControl();

                    JMenuItem rename = UIUtils.createMenuItem("LBL_Rename", ev -> topComponent.renameCurrentSession());
                    add(rename);

                    JMenuItem fork = UIUtils.createMenuItem("LBL_ForkSession", ev -> topComponent.forkSession(sessionId));
                    var forkSc = PlatformBridge.sessionControl();
                    fork.setEnabled(forkSc != null && forkSc.canForkSession());
                    add(fork);

                    if (tmpSc != null) {
                        boolean hidden = tmpSc.isHidden(sessionId);
                        String archiveText = UIUtils.msg(hidden ? "LBL_Unarchive" : "LBL_Archive");
                        JMenuItem archive = UIUtils.createMenuItemWithText(archiveText, ev -> {
                            var archSc = PlatformBridge.sessionControl();
                            if (archSc == null) {
                                topComponent.setStatus("STATUS_ServiceUnavailable");
                                return;
                            }
                            SessionArchive.toggle(archSc, sessionId);
                        });
                        add(archive);

                        // Archive every session currently listed in the dropdown. Ids are
                        // captured up front because refreshSessions() rebuilds the items.
                        List<String> visibleIds = new ArrayList<>();
                        for (int i = 0; i < sessionDropdown.getItemCount(); i++) {
                            Object entry = sessionDropdown.getItemAt(i);
                            if (entry instanceof SessionItem it && it.session() != null) {
                                visibleIds.add(it.session().id());
                            }
                        }
                        List<String> otherIds = new ArrayList<>(visibleIds);
                        otherIds.remove(sessionId);

                        JMenuItem archiveAll = UIUtils.createMenuItem("LBL_ArchiveAll",
                                ev -> archiveSessions(visibleIds));
                        archiveAll.setEnabled(!visibleIds.isEmpty());
                        add(archiveAll);

                        // Keeps the session the user is looking at; archives every other one.
                        JMenuItem archiveOthers = UIUtils.createMenuItem("LBL_ArchiveOthers",
                                ev -> archiveSessions(otherIds));
                        archiveOthers.setEnabled(!otherIds.isEmpty());
                        add(archiveOthers);

                        // ACP session/delete: the row is gone for good, unlike archiving.
                        JMenuItem delete = UIUtils.createMenuItem("LBL_DeleteSession",
                                ev -> topComponent.deleteSession(sessionId));
                        delete.setEnabled(tmpSc.canDeleteSession());
                        add(delete);
                    }

                    addSeparator();

                    JMenuItem reload = UIUtils.createMenuItem("LBL_Reload", ev -> topComponent.reloadCurrentSession());
                    add(reload);
                }
                super.show(invoker, x, y);
            }
        });

        JPanel sessionControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        sessionControls.setOpaque(false);

        // Archive/Unarchive toggle for current session (debounced to prevent accidental double-click)
        final JButton[] hbRef = new JButton[1];
        JButton hb = UIUtils.createToolbarButton("archive.svg", UIUtils.msg("HINT_ArchiveSession"), e -> {
            JButton btn = hbRef[0];
            btn.setEnabled(false);
            Timer timer = new Timer(500, ev -> {
                btn.setEnabled(true);
            });
            timer.setRepeats(false);
            timer.start();
            var sc = PlatformBridge.sessionControl();
            if (sc == null) {
                btn.setEnabled(true);
                topComponent.setStatus("STATUS_ServiceUnavailable");
                return;
            }
            String sid = sc.getCurrentSessionId();
            if (sid != null) {
                SessionArchive.toggle(sc, sid);
            } else {
                btn.setEnabled(true);
            }
        });
        hbRef[0] = hb;
        hideBtn = hb;

        // Show/hidden sessions filter toggle
        final JButton[] shbRef = new JButton[1];
        JButton shb = UIUtils.createToolbarButton("show.svg", UIUtils.msg("HINT_ShowArchivedSessions"), e -> {
            boolean showing = !isShowingHidden();
            PluginSettings.setShowHiddenSessions(showing);
            shbRef[0].setIcon(ThemeManager.getIcon(showing ? "hide.svg" : "show.svg", PluginSettings.getToolbarIconSize()));
            shbRef[0].setToolTipText(showing
                ? UIUtils.msg("HINT_HideArchivedSessions")
                : UIUtils.msg("HINT_ShowArchivedSessions"));
            var sc = PlatformBridge.sessionControl();
            if (sc != null) {
                sc.refreshSessionList();
            } else {
                topComponent.setStatus("STATUS_ServiceUnavailable");
            }
        });
        shbRef[0] = shb;
        showHiddenBtn = shb;
        // Restore icon state from preference
        if (isShowingHidden()) {
            shb.setIcon(ThemeManager.getIcon("hide.svg", PluginSettings.getToolbarIconSize()));
            shb.setToolTipText(UIUtils.msg("HINT_HideArchivedSessions"));
        }

        newSessionBtn = UIUtils.createAttentionToolbarButton(
                "new.svg",
                PluginSettings.getToolbarIconSize(),
                UIUtils.msg("HINT_NewSession"),
                e -> newSessionDebounceTimer.restart()
        );
        String renameHint = UIUtils.msg("HINT_RenameSession");
        renameSessionBtn = UIUtils.createToolbarButton("rename.svg", renameHint, e -> topComponent.renameCurrentSession());
        refreshBtn = UIUtils.createToolbarButton("reload.svg",
                UIUtils.msg("HINT_ReloadConversation"), e -> {
            topComponent.reloadCurrentSession();
        });

        String exportHint = UIUtils.msg("HINT_ExportConversation");
        exportBtn = UIUtils.createToolbarButton("export.svg", exportHint, e -> {
            JPopupMenu exportPopup = new JPopupMenu();
            exportPopup.add(UIUtils.createMenuItem("LBL_ExportMarkDown",
                    ev -> topComponent.exportConversationAs("md")));
            exportPopup.add(UIUtils.createMenuItem("LBL_ExportHtml",
                    ev -> topComponent.exportConversationAs("html")));
            exportPopup.show(exportBtn, 0, exportBtn.getHeight());
        });
        String restartHint = UIUtils.msg("HINT_RestartServer");
        restartServerBtn = UIUtils.createToolbarButton("restart.svg", restartHint, e -> {
            topComponent.promptRestartServer();
        });

        JButton tb = UIUtils.createToolbarButton("expand.svg", UIUtils.msg("HINT_ExpandAll"), null);
        tb.addActionListener(e -> {
            boolean expanded = !chatPanel.isAllBlocksExpanded();
            chatPanel.toggleAllBlocks(expanded);
            String newState = expanded ? "collapse" : "expand";
            tb.putClientProperty("state", newState);
            tb.setToolTipText(expanded
                ? UIUtils.msg("HINT_CollapseAll")
                : UIUtils.msg("HINT_ExpandAll"));
            tb.setIcon(ThemeManager.getIcon(expanded ? "collapse.svg" : "expand.svg", PluginSettings.getToolbarIconSize()));
        });
        toggleBlocksBtn = tb;
        toggleBlocksBtn.putClientProperty("state", "expand");

        final boolean savedKeepState = PluginSettings.isKeepOlderMessages();
        chatPanel.setKeepOlderMessages(savedKeepState);
        JButton forgetBtn = UIUtils.createToolbarButton(savedKeepState ? "forget.svg" : "remember.svg",
                UIUtils.msg(savedKeepState ? "HINT_TruncateMessages" : "HINT_KeepMessages"), null);
        forgetBtn.addActionListener(e -> {
            boolean keep = !chatPanel.isKeepOlderMessages();
            chatPanel.setKeepOlderMessages(keep);
            PluginSettings.setKeepOlderMessages(keep);
            forgetBtn.setIcon(ThemeManager.getIcon(keep ? "forget.svg" : "remember.svg", PluginSettings.getToolbarIconSize()));
            forgetBtn.setToolTipText(keep
                ? UIUtils.msg("HINT_TruncateMessages")
                : UIUtils.msg("HINT_KeepMessages"));
        });
        keepBtn = forgetBtn;
        keepBtn.putClientProperty("state", savedKeepState ? "forget" : "remember");

        filterBtn = createFilterButton();

        sessionControls.add(hideBtn);
        sessionControls.add(newSessionBtn);
        sessionControls.add(renameSessionBtn);
        sessionControls.add(refreshBtn);
        sessionControls.add(keepBtn);
        sessionControls.add(toggleBlocksBtn);
        sessionControls.add(filterBtn);
        sessionControls.add(exportBtn);
        sessionControls.add(restartServerBtn);

        // Apply saved toolbar visibility
        applyToolbarVisibility();

        // Right-click context menu for toolbar customization — single shared
        // popup, rebuilt on each show so checkbox state syncs with prefs.
        JPopupMenu sharedPopup = newToolBarPopup();
        sessionControls.setComponentPopupMenu(sharedPopup);
        for (Component c : sessionControls.getComponents()) {
            if (c instanceof JComponent jc) {
                jc.setComponentPopupMenu(sharedPopup);
            }
        }

        JPanel dropdownWrapper = new JPanel(new BorderLayout(4, 0));
        dropdownWrapper.setOpaque(false);
        dropdownWrapper.add(showHiddenBtn, BorderLayout.WEST);
        dropdownWrapper.add(sessionDropdown, BorderLayout.CENTER);

        topBar.add(dropdownWrapper, BorderLayout.CENTER);
        topBar.add(sessionControls, BorderLayout.EAST);

        cwdLabel = new CwdLabel(key -> topComponent.setStatus(key));

        JPanel headerContent = new JPanel(new BorderLayout(0, 4));
        headerContent.setOpaque(false);

        JPanel cwdRow = new JPanel(new BorderLayout(4, 0));
        cwdRow.setOpaque(false);
        cwdRow.add(cwdLabel, BorderLayout.CENTER);

        String customGuideUrl = AppLinks.userGuideUrl();

        helpBtn = UIUtils.createToolbarButton("help.svg",
            UIUtils.msg("HINT_QuickstartGuide"), null);
        UIUtils.flattenButton(helpBtn);
        wireLeftAndRightClick(helpBtn, () -> showHelpPopup(customGuideUrl));

        headerCollapseBtn = UIUtils.createToolbarButton("arrow-up.svg",
                UIUtils.msg("HINT_CollapseHeader"), null);
        UIUtils.flattenButton(headerCollapseBtn);
        headerCollapseBtn.addActionListener(e -> toggleHeaderCollapsed());

        headerRestoreBtn = UIUtils.createToolbarButton("arrow-down.svg",
                UIUtils.msg("HINT_ExpandHeader"), null);
        UIUtils.flattenButton(headerRestoreBtn);
        headerRestoreBtn.setVisible(false);
        headerRestoreBtn.addActionListener(e -> toggleHeaderCollapsed());

        PulsingToggleButton breakModeBtn = UIUtils.createToggleToolbarButton("lock.svg", "take-break.svg",
                UIUtils.msg("HINT_BreakModeOff"));
        applyLockIcon(breakModeBtn);
        breakModeBtn.setSelected(PermissionAutoAllow.isEnabled());
        updateBreakModeTooltip(breakModeBtn);
        breakModeBtn.addActionListener(e -> onBreakModeToggled(breakModeBtn));

        JPanel rightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        rightButtons.setOpaque(false);
        rightButtons.add(breakModeBtn);
        rightButtons.add(helpBtn);
        rightButtons.add(headerCollapseBtn);
        cwdRow.add(rightButtons, BorderLayout.EAST);

        // Flash the help button until the user clicks on it
        String flashPending = PlatformBridge.prefStoreSafe()
                .get(PreferenceKeys.HELP_FLASH_PENDING, "false");
        if ("true".equals(flashPending)) {
            HelpButtonFlash.flash(helpBtn);
        }

        headerContent.add(cwdRow, BorderLayout.NORTH);
        headerContent.add(topBar, BorderLayout.SOUTH);

        permissionPanel = new PermissionRequestPanel();
        configConfirmPanel = new PermissionRequestPanel();

        header.add(headerContent, BorderLayout.CENTER);
        JPanel headerWrapper = new JPanel();
        headerWrapper.setLayout(new BoxLayout(headerWrapper, BoxLayout.Y_AXIS));
        headerWrapper.add(header);
        headerWrapper.add(permissionPanel);
        headerWrapper.add(configConfirmPanel);

        return headerWrapper;
    }

    JPanel buildBottomPanel() {
        JPanel bottomPanel = new JPanel(new BorderLayout());

        // GridBagLayout, not BorderLayout: the model/options cluster is
        // right-aligned and must not move. StatusController pins the status
        // label's preferred width while the spinner runs, so animation ticks
        // cannot resize this row.
        JPanel statusPanel = new JPanel(new GridBagLayout());
        statusPanel.setBorder(new EmptyBorder(4, 12, 4, 12));
        statusPanel.setOpaque(false);

        statusLabel = new JLabel(UIUtils.msg("STATUS_Ready"));
        statusLabel.setFont(statusLabel.getFont().deriveFont(12f));
        GridBagConstraints statusGbc = new GridBagConstraints();
        statusGbc.gridx = 0;
        statusGbc.gridy = 0;
        statusGbc.weightx = 0.0;
        statusGbc.fill = GridBagConstraints.NONE;
        statusGbc.anchor = GridBagConstraints.WEST;
        statusPanel.add(statusLabel, statusGbc);

        JPanel modelWrap = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                if (getParent() != null) {
                    int maxW = (int) (getParent().getWidth() * 0.70);
                    if (maxW > 0 && d.width > maxW) {
                        d = new Dimension(maxW, d.height);
                    }
                }
                return d;
            }
        };
        modelWrap.setOpaque(false);
        modelWrap.add(configPanelController.getModelCombo(), BorderLayout.CENTER);

        JPanel centerStatusPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        centerStatusPanel.setOpaque(false);
        // Context usage meter: persistent state, always visible — including when
        // the options panel is collapsed (which hides only the model combo and
        // its copy button). Left of the model dropdown.
        contextUsageMeter = new ContextUsageMeter();
        centerStatusPanel.add(contextUsageMeter);
        centerStatusPanel.add(modelWrap);
        centerStatusPanel.add(configPanelController.getCopyModelBtn());
        statusGbc.gridx = 1;
        statusGbc.weightx = 1.0;
        statusGbc.fill = GridBagConstraints.HORIZONTAL;
        statusPanel.add(centerStatusPanel, statusGbc);

        int tsz = PluginSettings.getToolbarIconSize();
        toggleOptionsBtn = UIUtils.createToolbarButton("settings.svg", tsz,
                UIUtils.msg("HINT_Options"), null);

        rightStatusPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        rightStatusPanel.setOpaque(false);

        rightStatusPanel.add(toggleOptionsBtn);

        statusGbc.gridx = 2;
        statusGbc.weightx = 0.0;
        statusGbc.fill = GridBagConstraints.VERTICAL;
        statusGbc.anchor = GridBagConstraints.EAST;
        statusPanel.add(rightStatusPanel, statusGbc);

        JPanel bottomNorth = new JPanel();
        bottomNorth.setLayout(new BoxLayout(bottomNorth, BoxLayout.Y_AXIS));
        bottomNorth.setOpaque(false);
        bottomNorth.add(statusPanel);
        bottomPanel.add(bottomNorth, BorderLayout.NORTH);

        inputArea = new PlaceholderTextArea(inputPlaceholderText());
        UIUtils.configureWrap(inputArea);
        inputArea.setBorder(new EmptyBorder(12, 12, 12, 12));
        inputArea.setRows(3);
        int chatFontSize = ThemeManager.getFont().getSize() - 2;
        inputArea.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN, chatFontSize + 2f));

        inputScrollPane = new JScrollPane(inputArea);
        // Prevent the input area from shrinking below its 2-row natural height,
        // otherwise a scrollbar appears when the split pane divider is dragged down.
        Dimension scrollMin = inputArea.getPreferredScrollableViewportSize();
        scrollMin.height += inputArea.getBorder().getBorderInsets(inputArea).top
                          + inputArea.getBorder().getBorderInsets(inputArea).bottom;
        inputScrollPane.setMinimumSize(scrollMin);

        JPanel inputMainPanel = new JPanel(new BorderLayout(0, 4));
        inputMainPanel.setOpaque(false);
        inputMainPanel.add(configPanelController.getComponent(), BorderLayout.NORTH);
        inputMainPanel.add(inputScrollPane, BorderLayout.CENTER);

        JPanel btnCard = UIUtils.createTransparentPanel(new CardLayout());
        String goText = UIUtils.msg("BTN_Go");
        sendBtn = UIUtils.createTextButton(goText, null, true);
        applyHarnessIcon(sendBtn, goText);
        String agentName = BinaryResolver.resolveDisplayName();
        String harnessLabel = agentName != null ? agentName : "Agent";
        sendBtn.setToolTipText(goText + " (" + harnessLabel + ")");
        sendBtn.setMnemonic(KeyEvent.VK_G);
        sendBtn.setDisplayedMnemonicIndex(0);
        String stopText = UIUtils.msg("BTN_Stop");
        stopBtn = UIUtils.createTextButton(stopText, null);
        stopBtn.setToolTipText(stopText + " (" + harnessLabel + ")");
        stopBtn.setPreferredSize(new Dimension(100, sendBtn.getPreferredSize().height));
        stopBtn.setMnemonic(KeyEvent.VK_S);
        stopBtn.setDisplayedMnemonicIndex(0);

        CircularSpinner spinner = new CircularSpinner(26);
        JPanel startupCard = new JPanel(new GridBagLayout());
        startupCard.setOpaque(false);
        startupCard.add(spinner);
        startupCard.setPreferredSize(stopBtn.getPreferredSize());
        startupSpinner = spinner;

        btnCard.add(sendBtn, "SEND");
        btnCard.add(stopBtn, "STOP");
        btnCard.add(startupCard, "STARTING");

        String version = AgentUtils.getVersion();
        String releasesUrl = "https://github.com/anandb/nb-complete/releases/tag/v" + version;
        versionLabel = new JLabel("<html><u>v" + version + "</u></html>");
        Font labelFont = UIManager.getFont("Label.font");
        versionLabel.setFont(versionLabel.getFont().deriveFont(labelFont != null ? labelFont.getSize() - 1f : 9f));
        versionLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        versionLabel.setHorizontalAlignment(SwingConstants.CENTER);
        versionLabel.setToolTipText(UIUtils.msg("LBL_ViewReleaseNotes"));
        versionLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        versionLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                BrowserUtils.openOrCopyUrl(releasesUrl, null, null);
            }
        });

        JPanel rightPanel = new JPanel();
        rightPanel.setLayout(new BoxLayout(rightPanel, BoxLayout.Y_AXIS));
        rightPanel.setOpaque(false);
        // Let the send/stop button card grow up to 2× its natural height
        // when the input area is enlarged via the split pane divider.
        int maxBtnH = btnCard.getPreferredSize().height * 2;
        btnCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, maxBtnH));
        btnCard.setAlignmentX(Component.CENTER_ALIGNMENT);
        rightPanel.add(btnCard);
        rightPanel.add(Box.createVerticalGlue());
        versionLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        rightPanel.add(versionLabel);

        inputMainPanel.add(rightPanel, BorderLayout.EAST);

        bottomPanel.add(inputMainPanel, BorderLayout.CENTER);

        return bottomPanel;
    }

    private JButton createFilterButton() {
        int tsz = PluginSettings.getToolbarIconSize();
        final JButton[] btnRef = new JButton[1];
        JButton btn = UIUtils.createToolbarButton("filter.svg", tsz,
                UIUtils.msg("HINT_FilterMessages"), e -> {
            JPopupMenu popup = new JPopupMenu();
            for (String type : MessageFilterManager.getEffectiveMessageTypes()) {
                JCheckBoxMenuItem item = new JCheckBoxMenuItem(type, !MessageFilterManager.isTypeHidden(type));
                item.addActionListener(ev -> {
                    MessageFilterManager.setTypeHidden(type, !item.isSelected());
                    chatPanel.applyTypeFilters();
                });
                popup.add(item);
            }
            popup.show(btnRef[0], 0, btnRef[0].getHeight());
        });
        btnRef[0] = btn;
        return btn;
    }

    private static boolean isDefaultVisible(String key) {
        return !PreferenceKeys.TOOLBAR_ARCHIVE.equals(key)
                && !PreferenceKeys.TOOLBAR_EXPAND_COLLAPSE.equals(key);
    }

    private JPopupMenu newToolBarPopup() {
        return new JPopupMenu() {
            @Override
            public void show(Component invoker, int x, int y) {
                removeAll();
                buildToolBarItems(this);
                super.show(invoker, x, y);
            }
        };
    }

    private void buildToolBarItems(JPopupMenu popup) {
        JCheckBoxMenuItem editItem = new JCheckBoxMenuItem(
                UIUtils.msg("CTL_EditToolBar"), true);
        editItem.setEnabled(false);
        popup.add(editItem);
        popup.addSeparator();

        Object[][] buttons = {
            {hideBtn, PreferenceKeys.TOOLBAR_ARCHIVE, "Archive"},
            {newSessionBtn, PreferenceKeys.TOOLBAR_NEW_SESSION, "New Session"},
            {renameSessionBtn, PreferenceKeys.TOOLBAR_RENAME_SESSION, "Rename Session"},
            {refreshBtn, PreferenceKeys.TOOLBAR_RELOAD, "Reload"},
            {keepBtn, PreferenceKeys.TOOLBAR_KEEP, "Hide Older/Show All"},
            {toggleBlocksBtn, PreferenceKeys.TOOLBAR_EXPAND_COLLAPSE, "Expand/Collapse All"},
            {filterBtn, PreferenceKeys.TOOLBAR_FILTER, "Filter"},
            {exportBtn, PreferenceKeys.TOOLBAR_EXPORT, "Export"},
            {restartServerBtn, PreferenceKeys.TOOLBAR_RESTART, "Restart Harness"},
        };

        for (Object[] entry : buttons) {
            JButton btn = (JButton) entry[0];
            String key = (String) entry[1];
            String label = (String) entry[2];
            boolean visible = PlatformBridge.prefStoreSafe()
                    .getBoolean(key, isDefaultVisible(key));
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(label, visible);
            item.addActionListener(e -> {
                PlatformBridge.prefStoreSafe()
                        .putBoolean(key, item.isSelected());
                btn.setVisible(item.isSelected());
            });
            popup.add(item);
        }
    }

    private void applyToolbarVisibility() {
        Object[][] btns = {
            {hideBtn, PreferenceKeys.TOOLBAR_ARCHIVE},
            {newSessionBtn, PreferenceKeys.TOOLBAR_NEW_SESSION},
            {renameSessionBtn, PreferenceKeys.TOOLBAR_RENAME_SESSION},
            {refreshBtn, PreferenceKeys.TOOLBAR_RELOAD},
            {keepBtn, PreferenceKeys.TOOLBAR_KEEP},
            {toggleBlocksBtn, PreferenceKeys.TOOLBAR_EXPAND_COLLAPSE},
            {filterBtn, PreferenceKeys.TOOLBAR_FILTER},
            {exportBtn, PreferenceKeys.TOOLBAR_EXPORT},
            {restartServerBtn, PreferenceKeys.TOOLBAR_RESTART},
        };
        for (Object[] pair : btns) {
            boolean visible = PlatformBridge.prefStoreSafe().getBoolean(
                (String) pair[1], isDefaultVisible((String) pair[1])
            );
            ((Component) pair[0]).setVisible(visible);
        }
    }

    @SuppressWarnings("unchecked")
    JComboBox<SessionItem> getSessionDropdown() {
        return (JComboBox<SessionItem>) sessionDropdown;
    }

    JButton getHideBtn() { return hideBtn; }

    private void fireNewSession() {
        topComponent.startNewSession(newSessionBtn);
    }

    JButton getNewSessionBtn() { return newSessionBtn; }

    JButton getRenameSessionBtn() { return renameSessionBtn; }

    JButton getToggleBlocksBtn() { return toggleBlocksBtn; }

    JButton getKeepBtn() { return keepBtn; }

    JButton getFilterBtn() { return filterBtn; }

    JButton getHelpBtn() { return helpBtn; }

    JButton getHeaderRestoreBtn() { return headerRestoreBtn; }

    JButton getToggleOptionsBtn() { return toggleOptionsBtn; }

    Action[] getActions(Action[] base) {
        Action toggleToolbars = new AbstractAction(
                UIUtils.msg("CTL_ToggleToolbars")) {
            @Override
            public void actionPerformed(ActionEvent e) {
                toggleHeaderCollapsed();
            }
        };
        if (base == null) {
            return new Action[] {toggleToolbars};
        }
        Action[] actions = Arrays.copyOf(base, base.length + 1);
        actions[base.length] = toggleToolbars;
        return actions;
    }

    void toggleHeaderCollapsed() {
        headerCollapsed = !headerCollapsed;
        header.setVisible(!headerCollapsed);
        headerRestoreBtn.setVisible(false);
        if (headerCollapsed) {
            installHoverRestore();
        } else {
            removeHoverRestore();
        }
        topComponent.revalidate();
        topComponent.repaint();
    }

    private void installHoverRestore() {
        if (hoverRestoreListener != null) {
            return;
        }
        hoverRestoreListener = event -> {
            if (!(event instanceof MouseEvent me)) {
                return;
            }
            int id = me.getID();
            if (id != MouseEvent.MOUSE_MOVED && id != MouseEvent.MOUSE_ENTERED
                    && id != MouseEvent.MOUSE_EXITED) {
                return;
            }
            if (!headerCollapsed || !topComponent.isShowing()) {
                setRestoreVisible(false);
                return;
            }
            PointerInfo pointer = MouseInfo.getPointerInfo();
            if (pointer == null) {
                setRestoreVisible(false);
                return;
            }
            Point p;
            try {
                Point global = pointer.getLocation();
                Point componentOrigin = topComponent.getLocationOnScreen();
                p = new Point(global.x - componentOrigin.x, global.y - componentOrigin.y);
            } catch (IllegalStateException ex) {
                setRestoreVisible(false);
                return;
            }
            Component parent = headerRestoreBtn.getParent();
            Rectangle zone;
            if (parent != null && parent.isShowing()) {
                Point origin = SwingUtilities.convertPoint(parent, 0, 0, topComponent);
                Dimension size = headerRestoreBtn.getPreferredSize();
                int width = Math.max(96, size.width + 48);
                zone = new Rectangle(origin.x + parent.getWidth() - width,
                        origin.y - 48, width, size.height + 60);
            } else {
                zone = new Rectangle(topComponent.getWidth() - 120, -48, 120, 80);
            }
            setRestoreVisible(zone.contains(p));
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(hoverRestoreListener,
                AWTEvent.MOUSE_MOTION_EVENT_MASK | AWTEvent.MOUSE_EVENT_MASK);
    }

    private void setRestoreVisible(boolean visible) {
        if (headerRestoreBtn.isVisible() == visible) {
            return;
        }
        headerRestoreBtn.setVisible(visible);
        if (visible) {
            headerRestoreBtn.revalidate();
            headerRestoreBtn.repaint();
        }
    }

    private void removeHoverRestore() {
        if (hoverRestoreListener != null) {
            Toolkit.getDefaultToolkit().removeAWTEventListener(hoverRestoreListener);
            hoverRestoreListener = null;
        }
        headerRestoreBtn.setVisible(false);
    }

    JLabel getStatusLabel() { return statusLabel; }

    JLabel getVersionLabel() { return versionLabel; }

    CwdLabel getCwdLabel() { return cwdLabel; }

    PlaceholderTextArea getInputArea() { return inputArea; }

    /** Builds the composer placeholder using the configured Show History shortcut (default Ctrl+R). */
    public static String inputPlaceholderText() {
        String shortcut = ShortcutUtils.resolveShortcut(ShowHistoryAction.ACTION_ID);
        if (shortcut == null || shortcut.isEmpty()) {
            shortcut = "Ctrl+R";
        }
        return UIUtils.msg("LBL_TypeMessage", shortcut);
    }

    JScrollPane getInputScrollPane() { return inputScrollPane; }

    PermissionRequestPanel getPermissionPanel() { return permissionPanel; }
    PermissionRequestPanel getConfigConfirmPanel() { return configConfirmPanel; }

    JButton getSendBtn() { return sendBtn; }

    CircularSpinner getStartupSpinner() { return startupSpinner; }

    /**
     * Shows the resolved harness's icon on the Go button with a small
     * "Go" label below it, when an icon exists for the harness. Falls back
     * to the plain text label when the harness has no known icon.
     */
    private void applyHarnessIcon(JButton btn, String text) {
        Icon icon = ThemeManager.getIcon(HarnessCatalog.harnessIconName(BinaryResolver.resolveBinaryName()), 42);
        if (icon == null) {
            btn.setPreferredSize(new Dimension(96, 80));
            return;
        }
        btn.setIcon(icon);
        btn.setDisabledIcon(ImageUtilities.createDisabledIcon(icon));
        btn.setText(text);
        btn.setVerticalTextPosition(SwingConstants.BOTTOM);
        btn.setHorizontalTextPosition(SwingConstants.CENTER);
        btn.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN, 12f));
        // Light top inset (~1/3 of the Go-label stack) so the icon isn't
        // shoved down. Grow the button if that stack is taller than 80px.
        int gap = btn.getIconTextGap();
        int textH = btn.getFontMetrics(btn.getFont()).getHeight();
        int bottom = 2;
        int top = Math.max(2, (bottom + textH + gap) / 3);
        btn.setMargin(new Insets(top, 12, bottom, 12));
        int height = top + icon.getIconHeight() + gap + textH + bottom;
        btn.setPreferredSize(new Dimension(96, Math.max(80, height)));
    }

    JButton getStopBtn() { return stopBtn; }

    JPanel getRightStatusPanel() { return rightStatusPanel; }

    ContextUsageMeter getContextUsageMeter() { return contextUsageMeter; }

    JButton getRestartServerBtn() { return restartServerBtn; }

    JButton getRefreshBtn() { return refreshBtn; }

    JButton getExportBtn() { return exportBtn; }

    /**
     * Applies the break-mode toggle. Arming it asks for confirmation first — the mode
     * approves every permission request with "allow once" and shows no prompt, so the
     * user must have seen that once. Releasing it never asks: going back to normal
     * handling is not the risky direction.
     */
    private void onBreakModeToggled(PulsingToggleButton btn) {
        if (btn.isSelected() && !confirmBreakMode()) {
            btn.setSelected(false);
            return;
        }
        PermissionAutoAllow.setEnabled(btn.isSelected());
        updateBreakModeTooltip(btn);
        if (btn.isSelected()) {
            // One confident beat on arming; the icon then stays still.
            btn.pulse();
            // Requests that arrived before arming would otherwise keep prompting and
            // surface their backlog one by one — answer them like any request in the mode.
            topComponent.autoAllowPendingPermissions();
        } else {
            btn.stopPulse();
        }
    }

    static String breakModeConfirmationMessage(AcpFsPolicy policy) {
        AcpFsPolicy effective = policy != null ? policy : AcpFsPolicy.DEFAULT;
        String labelKey = switch (effective) {
            case ALLOW -> "LBL_FsAllowShort";
            case READ_ANY_WRITE_PROJECT -> "LBL_FsReadExternalShort";
            case READ_ONLY -> "LBL_FsReadOnlyShort";
        };
        String effectKey = switch (effective) {
            case ALLOW -> "MSG_ConfirmBreakModeFsAllow";
            case READ_ANY_WRITE_PROJECT -> "MSG_ConfirmBreakModeFsReadExternal";
            case READ_ONLY -> "MSG_ConfirmBreakModeFsReadOnly";
        };
        String policyLabel = UIUtils.msg(labelKey);
        String policyEffect = UIUtils.msg(effectKey);
        return UIUtils.msg("MSG_ConfirmBreakMode", policyLabel, policyEffect);
    }

    private boolean confirmBreakMode() {
        // The dialog takes focus; after it closes, X11 focus ownership can stay with the
        // disposed dialog window, so key events are dropped until the user clicks again.
        // Remember the pre-dialog focus owner and put it back when focus was lost.
        KeyboardFocusManager kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        Component focusBefore = kfm.getFocusOwner();
        NotifyDescriptor.Confirmation confirm = new NotifyDescriptor.Confirmation(
                breakModeConfirmationMessage(PluginSettings.getAcpFsPolicy()),
                UIUtils.msg("TITLE_ConfirmBreakMode"),
                NotifyDescriptor.YES_NO_OPTION,
                NotifyDescriptor.WARNING_MESSAGE);
        boolean confirmed = DialogDisplayer.getDefault().notify(confirm) == NotifyDescriptor.YES_OPTION;
        restoreFocusAfterDialog(focusBefore);
        return confirmed;
    }

    /**
     * Fallback used when the bundled guide cannot be opened: the custom URL when one is
     * configured, otherwise a status message. There is no default remote URL.
     */
    private Runnable guideFallback(String customGuideUrl) {
        if (customGuideUrl != null && !customGuideUrl.isBlank()) {
            return () -> BrowserUtils.openOrCopyUrl(customGuideUrl,
                    "STATUS_QuickstartCopied", (url, key) -> topComponent.setStatus(key, url));
        }
        return () -> topComponent.setStatus("STATUS_UserGuideUnavailable");
    }

    /**
     * Restores keyboard focus after a modal dialog. Only acts when focus is genuinely lost
     * ({@code null} or a component in a window that is no longer showing); an intact focus
     * owner is left alone so the dialog's own focus restoration wins.
     */
    private void restoreFocusAfterDialog(Component focusBefore) {
        SwingUtilities.invokeLater(() -> {
            Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if (owner != null && owner.isShowing()) {
                return;
            }
            Component target = focusBefore != null && focusBefore.isShowing()
                    ? focusBefore : topComponent;
            target.requestFocusInWindow();
        });
    }

    private void updateBreakModeTooltip(JToggleButton btn) {
        String text = UIUtils.msg(btn.isSelected() ? "HINT_BreakModeOn" : "HINT_BreakModeOff");
        UIUtils.setToolTip(btn, text);
    }

    /**
     * Wires a toolbar button so both left-click (and keyboard activation via
     * {@link JButton#addActionListener}) and right-click popup triggers run {@code openMenu}.
     */
    static void wireLeftAndRightClick(JButton button, Runnable openMenu) {
        button.addActionListener(e -> openMenu.run());
        button.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (isRightClickPopupTrigger(button, e)) {
                    openMenu.run();
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (isRightClickPopupTrigger(button, e)) {
                    openMenu.run();
                }
            }
        });
    }

    private static boolean isRightClickPopupTrigger(JButton button, MouseEvent e) {
        return button.isEnabled() && e.isPopupTrigger() && !SwingUtilities.isLeftMouseButton(e);
    }

    private void showHelpPopup(String customGuideUrl) {
        HelpButtonFlash.stop(helpBtn);
        PlatformBridge.prefStoreSafe()
                .put(PreferenceKeys.HELP_FLASH_PENDING, "false");
        JPopupMenu helpPopup = new JPopupMenu();

        JMenuItem openGuideItem = UIUtils.createMenuItem("LBL_HelpOpenGuide",
                ev -> UserGuideOpener.open(guideFallback(customGuideUrl)));
        openGuideItem.setIcon(ThemeManager.getIcon("open-guide.svg", 16));
        helpPopup.add(openGuideItem);

        JMenuItem checkUpdatesItem = UIUtils.createMenuItem("LBL_HelpCheckUpdates", ev -> {
            UpdateCheckerControl updateChecker = PlatformBridge.serviceSafe(UpdateCheckerControl.class);
            if (updateChecker == null) {
                topComponent.setStatus("STATUS_UpdateCheckerUnavailable");
            } else {
                topComponent.setStatus("STATUS_CheckingForUpdates");
                updateChecker.checkNow().whenComplete((result, error) ->
                    SwingUtilities.invokeLater(() -> {
                        if (error != null || result == null
                                || result == UpdateCheckResult.CHECK_FAILED) {
                            topComponent.setStatus("STATUS_UpdateCheckFailed");
                        } else if (result == UpdateCheckResult.UPDATE_AVAILABLE) {
                            topComponent.setStatus("STATUS_UpdateAvailable");
                        } else if (result == UpdateCheckResult.UPDATE_SKIPPED) {
                            topComponent.setStatus("STATUS_UpdateVersionSkipped");
                        } else {
                            DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(
                                    UIUtils.msg("STATUS_NoUpdatesAvailable"),
                                    NotifyDescriptor.INFORMATION_MESSAGE));
                        }
                    }));
            }
        });
        helpPopup.add(checkUpdatesItem);

        JMenuItem whatsMissingItem = UIUtils.createMenuItem("LBL_HelpWhatsMissing", ev -> {
            UpdateCheckerControl updateChecker = PlatformBridge.serviceSafe(UpdateCheckerControl.class);
            if (updateChecker == null) {
                topComponent.setStatus("STATUS_UpdateCheckerUnavailable");
                return;
            }
            topComponent.setStatus("STATUS_CheckingForUpdates");
            updateChecker.fetchMissingReleaseNotes().whenComplete((result, error) ->
                SwingUtilities.invokeLater(() -> {
                    if (error != null || result == null
                            || result.status() == ReleaseNotesStatus.CHECK_FAILED) {
                        topComponent.setStatus("STATUS_UpdateCheckFailed");
                    } else if (result.status() == ReleaseNotesStatus.UP_TO_DATE) {
                        DialogDisplayer.getDefault().notify(new NotifyDescriptor.Message(
                                UIUtils.msg("STATUS_NoUpdatesAvailable"),
                                NotifyDescriptor.INFORMATION_MESSAGE));
                    } else if (result.status() == ReleaseNotesStatus.NOTES_AVAILABLE) {
                        ReleaseNotesDialog.show(topComponent, result.currentVersion(),
                                result.latestVersion(), result.markdown(),
                                (url, key) -> topComponent.setStatus(key, url));
                        topComponent.setStatus("STATUS_WhatsMissingOpened");
                    } else {
                        BrowserUtils.openOrCopyUrl(AppLinks.changelogUrl(),
                                "STATUS_ChangelogUrlCopied",
                                (url, key) -> topComponent.setStatus(key, url));
                        topComponent.setStatus("STATUS_WhatsMissingOpened");
                    }
                }));
        });
        whatsMissingItem.setIcon(ThemeManager.getIcon("release-notes.svg", 16));
        helpPopup.add(whatsMissingItem);

        helpPopup.add(UIUtils.createMenuItem("LBL_HelpKeyboardShortcuts",
                ev -> KeyboardShortcutsDialog.show(topComponent)));

        JMenuItem chooseAgentItem = UIUtils.createMenuItem("LBL_HelpChooseAgent", ev ->
            CompletableFuture.runAsync(() -> {
                List<BinaryResolver.FoundBinary> found = BinaryResolver.findAllKnownOnPath();
                topComponent.harnessChooser().show(found);
            }, SCAN_RP));
        chooseAgentItem.setIcon(ThemeManager.getIcon("run-harness.svg", 16));
        helpPopup.add(chooseAgentItem);

        helpPopup.addSeparator();
        Path wireLogDir = WireLogger.logDirectory();
        JMenuItem wireLogsItem = UIUtils.createMenuItem("LBL_OpenWireLogs",
                ev -> UIUtils.openInFileManager(wireLogDir));
        if (wireLogDir == null) {
            wireLogsItem.setEnabled(false);
            wireLogsItem.setToolTipText(UIUtils.msg("TT_OpenWireLogsNotConfigured"));
        }
        helpPopup.add(wireLogsItem);
        helpPopup.add(UIUtils.createMenuItem("CTL_ReportIssue", ev -> BrowserUtils.openOrCopyUrl(
                AppLinks.issuesUrl(), "STATUS_IssueUrlCopied", (url, key) -> topComponent.setStatus(key, url))));

        JMenuItem starOnGitHubItem = UIUtils.createMenuItem("CTL_StarOnGitHub", ev -> BrowserUtils.openOrCopyUrl(
                AppLinks.projectUrl(), "STATUS_ProjectUrlCopied", (url, key) -> topComponent.setStatus(key, url)));
        starOnGitHubItem.setIcon(ThemeManager.getIcon("star.svg", 16));
        helpPopup.add(starOnGitHubItem);

        helpPopup.show(helpBtn, 0, helpBtn.getHeight());
    }

    /** Stops the debounce timer and removes the hover listener. */
    void cleanup() {
        newSessionDebounceTimer.stop();
        removeHoverRestore();
    }

    public static boolean isShowingHidden() {
        return PluginSettings.isShowHiddenSessions();
    }

    /** Hides the given sessions and refreshes the picker once. */
    private void archiveSessions(List<String> sessionIds) {
        var archSc = PlatformBridge.sessionControl();
        if (archSc == null) {
            topComponent.setStatus("STATUS_ServiceUnavailable");
            return;
        }
        archSc.setHiddenBulk(sessionIds, true);
        archSc.refreshSessions();
    }

}
