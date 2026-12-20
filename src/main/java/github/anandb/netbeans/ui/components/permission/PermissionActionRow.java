package github.anandb.netbeans.ui.components.permission;

import java.awt.Color;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;

import com.fasterxml.jackson.databind.JsonNode;

import org.openide.util.NbBundle;

import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.ButtonMnemonics;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/** Builds the Allow/Deny/Show Diff button row for a permission request. */
final class PermissionActionRow {

    @FunctionalInterface
    interface ResultSink {
        void fire(String statusText, boolean allowed, String optionId);
    }

    private final JPanel buttonPanel;
    private final Runnable slideClose;
    private final Runnable stopWobble;
    private final ResultSink resultSink;

    PermissionActionRow(JPanel buttonPanel, Runnable slideClose, Runnable stopWobble, ResultSink resultSink) {
        this.buttonPanel = buttonPanel;
        this.slideClose = slideClose;
        this.stopWobble = stopWobble;
        this.resultSink = resultSink;
    }

    /**
     * Rebuilds the row for {@code options} and returns the allow shortcut action, or
     * {@code null} when the options contain no allow action.
     */
    Runnable build(JsonNode options, CompletableFuture<String> responseFuture,
            List<FileChange> currentFileChanges) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        Runnable allowAction = null;

        // Show Diff button — secondary style, does not dismiss the prompt
        if (currentFileChanges != null && !currentFileChanges.isEmpty()) {
            JButton showDiffBtn = createButton(NbBundle.getMessage(UIBundle.class, "BTN_ShowDiff"), null, null, null);
            ButtonMnemonics.apply(showDiffBtn, 'D');
            showDiffBtn.addActionListener(e -> {
                stopWobble.run();
                PermissionRequestPanel.openDiffView(currentFileChanges);
            });
            buttonPanel.add(showDiffBtn);
        }

        if (options != null && options.isArray() && !options.isEmpty()) {
            for (PermissionOption.Choice choice : PermissionOption.choices(options)) {
                PermissionOption po = choice.option();
                char mnemonic = choice.mnemonic();

                JButton btn;
                if (po.kind().contains("allow")) {
                    btn = createButton(po.name(), theme.permissionGrantFg(),
                            theme.permissionGrantBg(), theme.permissionGrantBorder());
                    applyMnemonic(btn, mnemonic);
                    if (po.name().toLowerCase(Locale.ROOT).contains("always")) {
                        btn.setToolTipText(NbBundle.getMessage(UIBundle.class, "HINT_AlwaysAllow"));
                    }
                    // Ctrl+Alt+A is labelled "Allow Once", so it must answer the first
                    // allow option (the plain/once one). Taking the last would turn the
                    // shortcut into a permanent policy change — Devin's last allow
                    // option is "Yes, switch to bypass mode".
                    if (allowAction == null) {
                        allowAction = () -> {
                            responseFuture.complete(po.id());
                            slideClose.run();
                            resultSink.fire(po.name(), true, po.id());
                        };
                    }
                } else if (po.kind().contains("reject") || po.kind().contains("deny")) {
                    btn = createButton(po.name(), theme.permissionDenyFg(),
                            theme.permissionDenyBg(), theme.permissionDenyBorder());
                    applyMnemonic(btn, mnemonic);
                } else {
                    btn = createButton(po.name(), null, null, null);
                }
                btn.addActionListener(e -> {
                    responseFuture.complete(po.id());
                    boolean allowed = po.kind().contains("allow");
                    String statusText = po.name();
                    slideClose.run();
                    resultSink.fire(statusText, allowed, po.id());
                });
                buttonPanel.add(btn);
            }
        } else {
            JButton denyBtn = createButton(
                    NbBundle.getMessage(UIBundle.class, "BTN_Deny"),
                    theme.permissionDenyFg(), theme.permissionDenyBg(),
                    theme.permissionDenyBorder());
            ButtonMnemonics.apply(denyBtn, 'R');
            JButton allowBtn = createButton(
                    NbBundle.getMessage(UIBundle.class, "BTN_Allow"),
                    theme.permissionGrantFg(), theme.permissionGrantBg(),
                    theme.permissionGrantBorder());
            ButtonMnemonics.apply(allowBtn, 'A');
            allowAction = () -> {
                responseFuture.complete("allow");
                slideClose.run();
                resultSink.fire(NbBundle.getMessage(UIBundle.class, "MSG_PermissionGranted"), true, "allow");
            };
            Runnable allow = allowAction;

            allowBtn.addActionListener(e -> allow.run());

            denyBtn.addActionListener(e -> {
                responseFuture.complete("reject");
                slideClose.run();
                resultSink.fire(NbBundle.getMessage(UIBundle.class, "MSG_PermissionDenied"), false, "reject");
            });

            buttonPanel.add(denyBtn);
            buttonPanel.add(allowBtn);
        }
        return allowAction;
    }

    /** Applies a row mnemonic; options with an unknown kind get none. */
    private static void applyMnemonic(JButton btn, char mnemonic) {
        ButtonMnemonics.apply(btn, mnemonic);
    }

    /** Creates a styled button. Pass null for any color to use defaults. */
    static JButton createButton(String text, Color fg, Color bg, Color border) {
        JButton btn = new JButton(text);
        btn.setFocusPainted(false);
        if (fg != null) btn.setForeground(fg);
        if (bg != null) btn.setBackground(bg);
        if (border != null) btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(border, 1),
                BorderFactory.createEmptyBorder(4, 12, 4, 12)));
        return btn;
    }
}
