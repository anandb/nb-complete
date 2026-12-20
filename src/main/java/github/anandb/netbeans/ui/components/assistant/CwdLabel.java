package github.anandb.netbeans.ui.components.assistant;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.function.Consumer;

import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

import org.openide.util.NbBundle;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.platform.PlatformBridge;
import github.anandb.netbeans.ui.platform.SessionService;

/**
 * Header path label: shows the current session's working directory (elided to the
 * available width, full path in the tooltip) and offers locate-in-file-manager plus
 * live working-directory change from its context menu.
 */
final class CwdLabel extends JLabel {

    private static final long serialVersionUID = 1L;

    private final SessionService sessionService = PlatformBridge.sessionServiceSafe();
    private final Consumer<String> setStatus;

    CwdLabel(Consumer<String> setStatus) {
        super("");
        this.setStatus = setStatus;
        setFont(getFont().deriveFont(Font.BOLD));
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                showContextMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showContextMenu(e);
            }
        });
    }

    void updatePath(String path) {
        SwingUtilities.invokeLater(() -> {
            String effectivePath = path;

            if (effectivePath == null || effectivePath.isEmpty()) {
                effectivePath = sessionService.get().getCurrentSessionDirectory();
            }

            if (effectivePath == null || effectivePath.isEmpty()) {
                setText("");
                setToolTipText(null);
            } else {
                FontMetrics fm = getFontMetrics(getFont());
                int availableWidth = getWidth() - 10;
                String displayPath = effectivePath;

                if (availableWidth > 30 && fm.stringWidth(effectivePath) > availableWidth) {
                    while (displayPath.length() > 5 && fm.stringWidth("..." + displayPath) > availableWidth) {
                        displayPath = displayPath.substring(1);
                    }
                    displayPath = "..." + displayPath;
                }
                setText(displayPath);
                setToolTipText(effectivePath);
            }
        });
    }

    private void showContextMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        String cwd = getToolTipText();
        if (cwd == null || cwd.isEmpty()) return;

        JPopupMenu popup = new JPopupMenu();
        JMenuItem locateItem = UIUtils.createMenuItem("CTL_LocateInSystem",
                ev -> UIUtils.openInFileManager(Path.of(cwd)));
        popup.add(locateItem);

        // Live cwd move for a harness that supports it: no restart, no terminated sessions.
        JMenuItem changeDir = UIUtils.createMenuItem("LBL_ChangeWorkingDir", ev -> changeWorkingDirectory(cwd));
        changeDir.setEnabled(sessionService.get().canChangeWorkingDirectory());
        popup.add(changeDir);

        popup.show(this, e.getX(), e.getY());
    }

    /** Picks a directory and moves the current session there without restarting the harness. */
    private void changeWorkingDirectory(String currentCwd) {
        String sessionId = sessionService.get().getCurrentSessionId();
        if (sessionId == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser(currentCwd);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle(NbBundle.getMessage(UIBundle.class, "TITLE_ChangeWorkingDir"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION
                || chooser.getSelectedFile() == null) {
            return;
        }
        String directory = chooser.getSelectedFile().getAbsolutePath();
        String targetSession = sessionId;
        sessionService.get().changeWorkingDirectory(targetSession, directory).thenAccept(changed ->
                SwingUtilities.invokeLater(() -> {
                    if (!changed) {
                        setStatus.accept("STATUS_WorkingDirUnsupported");
                        return;
                    }
                    if (targetSession.equals(sessionService.get().getCurrentSessionId())) {
                        updatePath(directory);
                    }
                    setStatus.accept("STATUS_WorkingDirChanged");
                }));
    }
}
