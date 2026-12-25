package github.anandb.netbeans.ui.components.assistant;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Dialog;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.BiConsumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

import github.anandb.netbeans.support.AppLinks;
import github.anandb.netbeans.support.BrowserUtils;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.FitEditorPane;
import github.anandb.netbeans.ui.rendering.HtmlContentPreparer;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Non-modal dialog displaying rendered release notes between the installed version and the latest
 * published version, with quick actions to open the full changelog or download the update.
 */
public final class ReleaseNotesDialog extends JDialog {

    private static final long serialVersionUID = 1L;
    private static final Dimension DEFAULT_SIZE = new Dimension(720, 560);
    private static final Dimension MIN_SIZE = new Dimension(520, 360);
    private static ReleaseNotesDialog currentInstance;

    private ReleaseNotesDialog(Window owner, String currentVersion, String latestVersion,
            String markdown, BiConsumer<String, String> onUrlCopied) {
        super(owner, UIUtils.msg("TITLE_ReleaseNotes"), Dialog.ModalityType.MODELESS);
        setResizable(true);
        initComponents(currentVersion, latestVersion, markdown, onUrlCopied);
        setSize(DEFAULT_SIZE);
        setMinimumSize(MIN_SIZE);
        setLocationRelativeTo(owner);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                if (currentInstance == ReleaseNotesDialog.this) {
                    currentInstance = null;
                }
            }
        });
    }

    /** Shows release notes between {@code currentVersion} and {@code latestVersion}. */
    public static void show(Component parent, String currentVersion, String latestVersion,
            String markdown, BiConsumer<String, String> onUrlCopied) {
        if (currentInstance != null && currentInstance.isDisplayable()) {
            currentInstance.dispose();
        }
        Window owner = resolveOwner(parent);
        currentInstance = new ReleaseNotesDialog(
                owner, currentVersion, latestVersion, markdown, onUrlCopied);
        currentInstance.setVisible(true);
    }

    /** Resolves any ancestor window (frame or dialog) as the dialog owner, or null when none. */
    static Window resolveOwner(Component parent) {
        if (parent instanceof Window window) {
            return window;
        }
        return parent == null ? null : SwingUtilities.getWindowAncestor(parent);
    }

    private void initComponents(String currentVersion, String latestVersion,
            String markdown, BiConsumer<String, String> onUrlCopied) {
        ColorTheme theme = ThemeManager.getCurrentTheme();

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(new EmptyBorder(18, 22, 16, 22));

        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setOpaque(false);

        JLabel titleLabel = new JLabel(UIUtils.msg("LBL_ReleaseNotesTitle",
                currentVersion, latestVersion));
        titleLabel.setFont(titleLabel.getFont().deriveFont(
                Font.BOLD, titleLabel.getFont().getSize() + 3f));
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(titleLabel);
        header.add(Box.createVerticalStrut(4));

        JLabel subtitleLabel = new JLabel(UIUtils.msg("LBL_ReleaseNotesSubtitle",
                currentVersion, latestVersion));
        if (theme.mutedForeground() != null) {
            subtitleLabel.setForeground(theme.mutedForeground());
        }
        subtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(subtitleLabel);
        root.add(header, BorderLayout.NORTH);

        String html = HtmlContentPreparer.prepareHtml(markdown, theme, "assistant", false);
        FitEditorPane contentPane = FitEditorPane.createHtmlPane(
                html, theme.sunkenBackground(), "assistant", false);
        contentPane.setBorder(new EmptyBorder(12, 16, 16, 16));
        contentPane.setCaretPosition(0);

        JScrollPane scrollPane = new JScrollPane(contentPane);
        if (theme.sunkenBackground() != null) {
            scrollPane.getViewport().setBackground(theme.sunkenBackground());
            scrollPane.getViewport().setOpaque(true);
        }
        Color borderColor = theme.bubbleBorder() != null ? theme.bubbleBorder() : Color.LIGHT_GRAY;
        scrollPane.setBorder(BorderFactory.createLineBorder(borderColor));
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        root.add(scrollPane, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.setOpaque(false);

        JButton changelogBtn = new JButton(UIUtils.msg("BTN_OpenFullChangelog"));
        changelogBtn.addActionListener(e -> BrowserUtils.openOrCopyUrl(
                AppLinks.changelogUrl(), "STATUS_ChangelogUrlCopied", onUrlCopied));
        footer.add(changelogBtn, BorderLayout.WEST);

        JPanel rightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        rightButtons.setOpaque(false);

        JButton downloadBtn = new JButton(UIUtils.msg("BTN_DownloadUpdate", latestVersion));
        downloadBtn.addActionListener(e -> BrowserUtils.openOrCopyUrl(
                AppLinks.nbmDownloadUrl(latestVersion), "STATUS_DownloadUrlCopied", onUrlCopied));
        rightButtons.add(downloadBtn);

        JButton closeBtn = new JButton(UIUtils.msg("BTN_Close"));
        closeBtn.addActionListener(e -> dispose());
        rightButtons.add(closeBtn);
        footer.add(rightButtons, BorderLayout.EAST);

        root.add(footer, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(closeBtn);
        getRootPane().registerKeyboardAction(
                e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }
}
