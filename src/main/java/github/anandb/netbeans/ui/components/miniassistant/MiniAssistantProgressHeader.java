package github.anandb.netbeans.ui.components.miniassistant;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingConstants;
import javax.swing.Timer;

import org.openide.util.NbBundle;

import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.support.TurnTokenCounter;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.components.messagebubble.BubbleThemeApplier;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Header strip above the response pane: spinner, token count, elapsed time and stop button. */
final class MiniAssistantProgressHeader extends JPanel {

    private final JLabel tokenOverlay;
    private final JProgressBar spinnerBar;
    private final JLabel elapsedLabel;
    private final JLabel spinnerLabel;
    private final JButton stopBtn;
    private final JLabel statusLabel;
    private final Timer statusResetTimer;
    private final TurnTokenCounter tokenCounter = new TurnTokenCounter();
    private Timer tokenTimer;
    private Timer elapsedTimer;
    private long processingStartTime;
    private int maxTokenCountThisTurn;
    private boolean processing;

    MiniAssistantProgressHeader(Runnable stopAction) {
        super(new BorderLayout());
        setOpaque(false);

        spinnerBar = new JProgressBar();
        spinnerBar.setIndeterminate(true);
        spinnerBar.setPreferredSize(new Dimension(Integer.MAX_VALUE, 3));
        spinnerBar.setBorderPainted(false);
        spinnerBar.setVisible(false);

        tokenOverlay = new JLabel();
        tokenOverlay.setOpaque(false);
        tokenOverlay.setFont(ThemeManager.getMonospaceFont().deriveFont(10f));
        tokenOverlay.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        tokenOverlay.setVisible(true);
        tokenOverlay.setHorizontalAlignment(SwingConstants.RIGHT);

        elapsedLabel = new JLabel();
        elapsedLabel.setOpaque(false);
        elapsedLabel.setFont(ThemeManager.getMonospaceFont().deriveFont(10f));
        elapsedLabel.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 2));
        elapsedLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        elapsedLabel.setVisible(false);
        elapsedLabel.setHorizontalAlignment(SwingConstants.RIGHT);

        spinnerLabel = new JLabel();
        spinnerLabel.setOpaque(false);
        spinnerLabel.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        spinnerLabel.setVisible(false);

        stopBtn = new JButton();
        stopBtn.setOpaque(false);
        stopBtn.setBorderPainted(false);
        stopBtn.setContentAreaFilled(false);
        stopBtn.setFocusPainted(false);
        stopBtn.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 4));
        stopBtn.setCursor(new Cursor(Cursor.HAND_CURSOR));
        stopBtn.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_Stop"));
        stopBtn.setIcon(ThemeManager.getIcon("stop.svg", 16));
        stopBtn.setVisible(false);
        stopBtn.addActionListener(e -> stopAction.run());

        JPanel statusPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        statusPanel.setOpaque(false);
        statusPanel.add(spinnerLabel);
        statusPanel.add(elapsedLabel);
        statusPanel.add(stopBtn);

        statusLabel = new JLabel();
        statusLabel.setOpaque(false);
        statusLabel.setFont(ThemeManager.getMonospaceFont().deriveFont(10f));
        statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 2));
        statusLabel.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
        statusLabel.setHorizontalAlignment(SwingConstants.LEFT);
        statusLabel.setVisible(false);
        statusResetTimer = new Timer(1500, e -> statusLabel.setVisible(false));
        statusResetTimer.setRepeats(false);

        JPanel tokenRow = new JPanel(new BorderLayout());
        tokenRow.setOpaque(false);
        tokenRow.add(tokenOverlay, BorderLayout.WEST);
        tokenRow.add(statusLabel, BorderLayout.CENTER);
        tokenRow.add(statusPanel, BorderLayout.EAST);

        add(spinnerBar, BorderLayout.NORTH);
        add(tokenRow, BorderLayout.SOUTH);
    }

    void startTurn(boolean processing) {
        this.processing = processing;
        tokenCounter.reset();
        maxTokenCountThisTurn = 0;
        spinnerBar.setVisible(true);
        updateTokenOverlay();
        startTokenPolling();
        startElapsedTimer();
    }

    void stopTurn() {
        processing = false;
        stopTokenPolling();
        stopElapsedTimer();
        spinnerBar.setVisible(false);
    }

    void stopTimers() {
        stopElapsedTimer();
        stopTokenPolling();
        statusResetTimer.stop();
    }

    void addToken(ProcessedMessage msg) {
        tokenCounter.add(msg);
        updateTokenOverlay();
    }

    /** Shows a transient attachment message in the token row; auto-hides. */
    void flashStatus(String key, Object... args) {
        showStatus(NbBundle.getMessage(UIBundle.class, key, args));
    }

    void showStatus(String message) {
        statusLabel.setText(message);
        statusLabel.setVisible(true);
        statusResetTimer.restart();
    }

    void applyTheme(boolean processing) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        applyTokenOverlayColors(processing && maxTokenCountThisTurn > 0);
        elapsedLabel.setForeground(theme.mutedForeground());
        statusLabel.setForeground(theme.mutedForeground());
        if (stopBtn.isVisible()) {
            stopBtn.setIcon(ThemeManager.getIcon("stop.svg", 16));
        }
        if (spinnerLabel.isVisible()) {
            spinnerLabel.setIcon(ThemeManager.getIcon("spinner.svg", 16));
        }
    }

    private void startElapsedTimer() {
        processingStartTime = System.currentTimeMillis();
        spinnerLabel.setIcon(ThemeManager.getIcon("spinner.svg", 16));
        spinnerLabel.setVisible(true);
        elapsedLabel.setText("(0s)");
        elapsedLabel.setVisible(true);
        stopBtn.setVisible(true);
        if (elapsedTimer != null) {
            elapsedTimer.stop();
        }
        elapsedTimer = new Timer(1000, e -> {
            long elapsed = System.currentTimeMillis() - processingStartTime;
            elapsedLabel.setText("(" + BubbleThemeApplier.formatElapsed(elapsed) + ")");
        });
        elapsedTimer.start();
    }

    private void stopElapsedTimer() {
        if (elapsedTimer != null) {
            elapsedTimer.stop();
            elapsedTimer = null;
        }
        spinnerLabel.setVisible(false);
        spinnerLabel.setIcon(null);
        elapsedLabel.setVisible(false);
        stopBtn.setVisible(false);
    }

    private void setTokenOverlayVisible(boolean active, String text) {
        if (active && text != null && !text.isEmpty()) {
            if (!text.equals(tokenOverlay.getText())) {
                tokenOverlay.setText(text);
            }
            applyTokenOverlayColors(true);
        } else {
            tokenOverlay.setText("");
            applyTokenOverlayColors(false);
        }
    }

    private void applyTokenOverlayColors(boolean active) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        if (!active) {
            tokenOverlay.setOpaque(false);
            tokenOverlay.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            return;
        }
        tokenOverlay.setOpaque(true);
        tokenOverlay.setBackground(theme.sunkenBackground());
        tokenOverlay.setForeground(theme.foreground());
        tokenOverlay.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.bubbleBorder()),
                BorderFactory.createEmptyBorder(2, 6, 2, 6)
        ));
    }

    private void updateTokenOverlay() {
        int count = tokenCounter.count();
        if (count > maxTokenCountThisTurn) {
            maxTokenCountThisTurn = count;
        }
        int displayCount = Math.max(count, maxTokenCountThisTurn);
        if (displayCount > 0) {
            setTokenOverlayVisible(true, displayCount + " tokens received");
        } else if (!processing) {
            setTokenOverlayVisible(false, null);
        }
    }

    private void startTokenPolling() {
        stopTokenPolling();
        tokenTimer = new Timer(500, e -> updateTokenOverlay());
        tokenTimer.start();
    }

    private void stopTokenPolling() {
        if (tokenTimer != null) {
            tokenTimer.stop();
            tokenTimer = null;
        }
        maxTokenCountThisTurn = 0;
        setTokenOverlayVisible(false, null);
    }
}
