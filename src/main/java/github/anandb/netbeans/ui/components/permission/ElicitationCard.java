package github.anandb.netbeans.ui.components.permission;

import java.awt.Dimension;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

import org.openide.util.NbBundle;

import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.support.BrowserUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * One {@code elicitation/create} request as a pair of parts: the field panel (null when the
 * request is a single-choice fast path, and a URL block in URL mode) and the answer buttons.
 *
 * <p>Both surfaces that can show an interactive request — the sidebar
 * {@link PermissionRequestPanel} and the {@code MiniAssistantDialog} strip — place these
 * parts in their own hosts, so the schema validation, button labels and completion
 * semantics exist once. The card never completes the protocol future itself; it hands the
 * outcome to the handler its host installed, which knows how to close that surface.
 */
public final class ElicitationCard {

    /** How the host acts on a URL elicitation: open it in a browser, or copy the link. */
    public interface UrlActions {

        void open(String url);

        void copy(String url);

        /** The system browser and clipboard, with the browser falling back to the clipboard. */
        static UrlActions system() {
            return new UrlActions() {
                @Override
                public void open(String url) {
                    BrowserUtils.openOrCopyUrl(url, null, null);
                }

                @Override
                public void copy(String url) {
                    BrowserUtils.copyToClipboard(url);
                }
            };
        }
    }

    private final ElicitationRequest request;
    private final ElicitationFormBuilder builder;
    private final JComponent form;
    private final List<JButton> buttons = new ArrayList<>();
    private Consumer<ElicitationOutcome> outcomeHandler = outcome -> { };

    public ElicitationCard(ElicitationRequest request) {
        this(request, UrlActions.system());
    }

    public ElicitationCard(ElicitationRequest request, UrlActions urlActions) {
        this.request = request;
        if (request.isUrlMode()) {
            this.builder = null;
            this.form = urlBody(request.url());
            ColorTheme urlTheme = ThemeManager.getCurrentTheme();
            buttons.add(openButton(urlActions, request.url(), urlTheme));
            buttons.add(copyButton(urlActions, request.url(), urlTheme));
            buttons.add(declineButton(urlTheme));
            return;
        }
        this.builder = new ElicitationFormBuilder(request);
        boolean fastPath = builder.isSingleChoiceFastPath();
        this.form = fastPath ? null : builder.build();

        ColorTheme theme = ThemeManager.getCurrentTheme();
        if (fastPath) {
            ElicitationProperty only = builder.singleProperty();
            for (EnumOption option : builder.fastPathOptions()) {
                String label = option.title() != null && !option.title().isBlank()
                        ? option.title() : option.value();
                JButton button = PermissionRequestPanel.createButton(label,
                        theme.permissionGrantFg(), theme.permissionGrantBg(),
                        theme.permissionGrantBorder());
                if (option.description() != null) {
                    button.setToolTipText(option.description());
                }
                button.addActionListener(event -> answer(
                        ElicitationOutcome.accept(Map.of(only.key(), option.value()))));
                buttons.add(button);
            }
            buttons.add(declineButton(theme));
        } else {
            buttons.add(declineButton(theme));
            JButton submit = PermissionRequestPanel.createButton(
                    NbBundle.getMessage(UIBundle.class, "BTN_Submit"),
                    theme.permissionGrantFg(), theme.permissionGrantBg(),
                    theme.permissionGrantBorder());
            submit.addActionListener(event -> {
                Map<String, Object> values = builder.validatedValues();
                if (values != null) {
                    answer(ElicitationOutcome.accept(values));
                }
            });
            submit.setEnabled(builder.isValid());
            builder.addValidationListener(() -> submit.setEnabled(builder.isValid()));
            builder.setSubmitAction(submit::doClick);
            buttons.add(submit);
        }
    }

    /** The field panel, or {@code null} when the request renders as one-click buttons. */
    public JComponent form() {
        return form;
    }

    /** The answer buttons in display order; callers add them to their own button row. */
    public List<JButton> buttons() {
        return List.copyOf(buttons);
    }

    public boolean isSingleChoiceFastPath() {
        return form == null;
    }

    /** Installs the host's completion handler; called once per click. */
    public void setOutcomeHandler(Consumer<ElicitationOutcome> handler) {
        this.outcomeHandler = handler != null ? handler : outcome -> { };
    }

    /**
     * The URL-mode body: a caption and the address itself, selectable and wrapped so the
     * user can read the host before deciding. There is nothing to fill in, so no field
     * validation exists in this mode.
     */
    private JComponent urlBody(String url) {
        ColorTheme theme = ThemeManager.getCurrentTheme();
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));

        JLabel caption = new JLabel(
                NbBundle.getMessage(UIBundle.class, "MSG_ElicitationUrlCaption"));
        caption.setForeground(theme.mutedForeground());
        caption.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        body.add(caption);

        JTextArea link = new JTextArea(url != null ? url : "");
        link.setEditable(false);
        link.setLineWrap(true);
        link.setWrapStyleWord(false);
        link.setRows(2);
        link.setOpaque(false);
        link.setCaretPosition(0);
        link.setForeground(theme.permissionTitle());
        link.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        Font base = link.getFont();
        link.setFont(new Font(Font.MONOSPACED, Font.PLAIN, base != null ? base.getSize() : 12));
        link.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        Dimension preferred = link.getPreferredSize();
        link.setMaximumSize(new Dimension(Integer.MAX_VALUE, preferred.height));
        body.add(link);
        return body;
    }

    private JButton openButton(UrlActions actions, String url, ColorTheme theme) {
        JButton open = PermissionRequestPanel.createButton(
                NbBundle.getMessage(UIBundle.class, "BTN_Open"),
                theme.permissionGrantFg(), theme.permissionGrantBg(),
                theme.permissionGrantBorder());
        open.setToolTipText(url);
        open.addActionListener(event -> {
            actions.open(url);
            // Accept is consent to open the URL; the external flow itself is out of band.
            answer(ElicitationOutcome.accept(Map.of()));
        });
        return open;
    }

    private JButton copyButton(UrlActions actions, String url, ColorTheme theme) {
        JButton copy = PermissionRequestPanel.createButton(
                NbBundle.getMessage(UIBundle.class, "BTN_CopyLink"),
                theme.permissionAccent(), null, null);
        copy.setToolTipText(url);
        copy.addActionListener(event -> {
            actions.copy(url);
            answer(ElicitationOutcome.accept(Map.of()));
        });
        return copy;
    }

    private JButton declineButton(ColorTheme theme) {
        JButton decline = PermissionRequestPanel.createButton(
                NbBundle.getMessage(UIBundle.class, "BTN_Decline"),
                theme.permissionDenyFg(), theme.permissionDenyBg(),
                theme.permissionDenyBorder());
        decline.addActionListener(event -> answer(ElicitationOutcome.decline()));
        return decline;
    }

    private void answer(ElicitationOutcome outcome) {
        outcomeHandler.accept(outcome);
    }

    /**
     * Human-readable form of the accepted content, preferring option titles and capped at a
     * chat-line length. Shared so the sidebar and the mini strip word the result identically.
     */
    public static String summaryOf(ElicitationRequest request, ElicitationOutcome outcome) {
        if (request != null && request.isUrlMode()) {
            // URL accept carries no content: the answer is only consent to open the link.
            return NbBundle.getMessage(UIBundle.class, "MSG_ElicitationUrlAccepted");
        }
        List<String> parts = new ArrayList<>();
        Map<String, Object> content = outcome.content() != null ? outcome.content() : Map.of();
        for (Map.Entry<String, Object> entry : content.entrySet()) {
            ElicitationProperty property = request != null && request.schema() != null
                    ? request.schema().properties().get(entry.getKey()) : null;
            String display = String.valueOf(entry.getValue());
            if (property != null) {
                for (EnumOption option : property.options()) {
                    if (option.value().equals(display)) {
                        display = option.title() != null && !option.title().isBlank()
                                ? option.title() : option.value();
                        break;
                    }
                }
            }
            parts.add(display);
        }
        String joined = String.join(", ", parts);
        return joined.length() > 80 ? joined.substring(0, 77) + "\u2026" : joined;
    }
}
