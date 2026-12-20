package github.anandb.netbeans.ui.components.chat;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.text.NumberFormat;
import java.util.concurrent.TimeUnit;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.border.EmptyBorder;

import org.openide.util.NbBundle;

import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Slim top banner docked at {@link BorderLayout#NORTH} of {@link ChatThreadPanel},
 * directly below the toolbar and above the message viewport (never overlaid on bubbles).
 * Shows a progress bar and a throttled live token/render counter during session load.
 */
final class SessionLoadingBar extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final int BAR_HEIGHT = 4;
    private static final long TOKEN_UPDATE_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(80);

    private final JProgressBar progressBar;
    private final JLabel titleLabel;
    private final JLabel detailLabel;

    private boolean buffering;
    private long lastTokenUpdateNanos;
    private int lastRenderedTokens = -1;

    SessionLoadingBar() {
        super(new BorderLayout());
        ColorTheme theme = ThemeManager.getCurrentTheme();
        setOpaque(true);
        setBackground(theme.base2());
        Color borderColor = theme.bubbleBorder() != null ? theme.bubbleBorder() : theme.sunkenBackground();
        setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, borderColor));
        setVisible(false);

        progressBar = new JProgressBar(0, 100);
        progressBar.setValue(0);
        progressBar.setBorderPainted(false);
        progressBar.setStringPainted(false);
        progressBar.setFocusable(false);
        progressBar.setPreferredSize(new Dimension(0, BAR_HEIGHT));
        progressBar.setBackground(theme.sunkenBackground());
        progressBar.setForeground(theme.accent());
        add(progressBar, BorderLayout.NORTH);

        Font baseFont = ThemeManager.getFont();
        float smallSize = Math.max(10f, baseFont.getSize() - 1f);

        titleLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_LoadingSession"));
        titleLabel.setForeground(theme.foreground());
        titleLabel.setFont(baseFont.deriveFont(Font.BOLD, smallSize));

        detailLabel = new JLabel(NbBundle.getMessage(UIBundle.class, "LBL_LoadingSessionWaiting"));
        detailLabel.setForeground(theme.secondary2());
        detailLabel.setFont(baseFont.deriveFont(Font.PLAIN, smallSize));

        JPanel statusRow = new JPanel(new BorderLayout(8, 0));
        statusRow.setOpaque(false);
        statusRow.setBorder(new EmptyBorder(4, 12, 4, 12));
        statusRow.add(titleLabel, BorderLayout.WEST);
        statusRow.add(detailLabel, BorderLayout.EAST);
        add(statusRow, BorderLayout.CENTER);
    }

    /** Shows the top bar in indeterminate buffering mode. Must be called on the EDT. */
    void showBuffering() {
        buffering = true;
        lastRenderedTokens = -1;
        lastTokenUpdateNanos = 0L;
        titleLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_LoadingSession"));
        detailLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_LoadingSessionWaiting"));
        progressBar.setIndeterminate(true);
        setVisible(true);
    }

    /** Updates the token counter while buffering, throttled to avoid repaint storms. EDT only. */
    void updateBufferedTokens(int tokens) {
        if (!isVisible() || !buffering || tokens <= 0 || tokens == lastRenderedTokens) {
            return;
        }
        long now = System.nanoTime();
        if (lastRenderedTokens > 0 && (now - lastTokenUpdateNanos) < TOKEN_UPDATE_INTERVAL_NANOS) {
            return;
        }
        lastTokenUpdateNanos = now;
        lastRenderedTokens = tokens;
        detailLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_LoadingSessionTokens",
                NumberFormat.getIntegerInstance().format(tokens)));
    }

    /** Updates determinate progress when not actively buffering a replay stream. EDT only. */
    void setProgress(int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        if (buffering) {
            // Keep the indeterminate animation + token counter live during replay.
            setVisible(true);
            return;
        }
        progressBar.setIndeterminate(false);
        progressBar.setMaximum(100);
        progressBar.setValue(clamped);
        setVisible(true);
    }

    /** Switches the top bar to determinate rendering progress. EDT only. */
    void showRendering(int rendered, int total) {
        if (total <= 0) {
            return;
        }
        buffering = false;
        int clamped = Math.max(0, Math.min(rendered, total));
        titleLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_RenderingSession"));
        progressBar.setIndeterminate(false);
        progressBar.setMaximum(total);
        progressBar.setValue(clamped);
        detailLabel.setText(NbBundle.getMessage(UIBundle.class, "LBL_RenderingSessionCount",
                clamped, total));
        setVisible(true);
    }

    /** Hides the top bar and stops the indeterminate progress animation. EDT only. */
    void hideBar() {
        buffering = false;
        progressBar.setIndeterminate(false);
        progressBar.setValue(0);
        setVisible(false);
    }

    /** Exposed for tests verifying the displayed status text. */
    String detailText() {
        return detailLabel.getText();
    }

    /** Exposed for tests verifying determinate/indeterminate state. */
    boolean isIndeterminate() {
        return progressBar.isIndeterminate();
    }

    @Override
    public void removeNotify() {
        progressBar.setIndeterminate(false);
        super.removeNotify();
    }
}
