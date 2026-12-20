package github.anandb.netbeans.ui.components.permission;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;

import org.openide.util.NbBundle;

import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import github.anandb.netbeans.ui.UIBundle;
import github.anandb.netbeans.ui.common.UIUtils;
import github.anandb.netbeans.ui.rendering.ColorTheme;
import github.anandb.netbeans.ui.rendering.ThemeManager;

/**
 * Builds and validates the Swing form for one {@code elicitation/create} request.
 *
 * <p>Pure presentation: no protocol, no I/O. The caller supplies the answer handling; this
 * class only reports whether the fields satisfy the requested schema and hands back typed
 * values so the router can serialize the ACP {@code accept} content. The schema's
 * {@code pattern} is parsed but never matched here — see ADR 0049.
 */
final class ElicitationFormBuilder {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private static final EnumOption NO_SELECTION = new EnumOption("", "", "");

    private final ElicitationRequest request;
    private final Map<String, Field> fields = new LinkedHashMap<>();
    private final List<Runnable> validationListeners = new ArrayList<>();
    private final JPanel form = new JPanel();
    private final JLabel hintLabel = new JLabel(" ");
    private Runnable submitAction = () -> { };

    ElicitationFormBuilder(ElicitationRequest request) {
        this.request = request;
    }

    /** True when a one-property required single select should be rendered as 1-click buttons. */
    boolean isSingleChoiceFastPath() {
        ElicitationProperty only = singleProperty();
        return only != null
                && only.type() == PropertyType.SINGLE_SELECT
                && only.required()
                && !only.options().isEmpty()
                && only.options().size() <= 6;
    }

    ElicitationProperty singleProperty() {
        Map<String, ElicitationProperty> properties = properties();
        if (properties.size() != 1) {
            return null;
        }
        return properties.values().iterator().next();
    }

    List<EnumOption> fastPathOptions() {
        ElicitationProperty only = singleProperty();
        return only != null ? only.options() : List.of();
    }

    void setSubmitAction(Runnable submitAction) {
        this.submitAction = submitAction != null ? submitAction : () -> { };
    }

    void addValidationListener(Runnable listener) {
        if (listener != null) {
            validationListeners.add(listener);
        }
    }

    /** Builds the field rows and the inline validation hint. */
    JComponent build() {
        fields.clear();
        form.removeAll();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setOpaque(false);
        form.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));

        for (ElicitationProperty property : properties().values()) {
            Field field = createField(property);
            if (field == null) {
                continue;
            }
            fields.put(property.key(), field);
            form.add(buildFieldRow(property, field.component()));
            form.add(Box.createVerticalStrut(8));
        }

        ColorTheme theme = ThemeManager.getCurrentTheme();
        hintLabel.setForeground(theme.permissionDenyFg());
        hintLabel.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
        hintLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        hintLabel.setVisible(false);
        form.add(hintLabel);

        for (Field field : fields.values()) {
            field.notifyOnChange(this::refreshValidation);
        }
        refreshValidation();
        return form;
    }

    /** True when every required field and constraint currently passes. */
    boolean isValid() {
        return validationError() == null;
    }

    /** Typed values for the {@code accept} content, omitting fields the user left empty. */
    Map<String, Object> values() {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Field field : fields.values()) {
            if (field.hasValue()) {
                values.put(field.property.key(), field.value());
            }
        }
        return values;
    }

    /** Values when the form is valid, otherwise {@code null}. */
    Map<String, Object> validatedValues() {
        return isValid() ? values() : null;
    }

    private void refreshValidation() {
        String error = validationError();
        hintLabel.setText(error == null ? " " : error);
        hintLabel.setVisible(error != null);
        for (Runnable listener : validationListeners) {
            listener.run();
        }
    }

    private void fireSubmit() {
        if (isValid()) {
            submitAction.run();
        }
    }

    private String validationError() {
        Map<String, ElicitationProperty> properties = properties();
        for (Map.Entry<String, ElicitationProperty> entry : properties.entrySet()) {
            Field field = fields.get(entry.getKey());
            if (field == null) {
                continue;
            }
            String error = field.error();
            if (error != null) {
                return error;
            }
        }
        return null;
    }

    private Map<String, ElicitationProperty> properties() {
        return request != null && request.schema() != null
                ? request.schema().properties() : Map.of();
    }

    private JComponent buildFieldRow(ElicitationProperty property, JComponent input) {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.Y_AXIS));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        String labelText = property.title() != null && !property.title().isBlank()
                ? property.title() : property.key();
        JLabel label = new JLabel(labelText);
        label.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
        label.setForeground(ThemeManager.getCurrentTheme().permissionTitle());
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.add(label);

        if (property.description() != null && !property.description().isBlank()) {
            JLabel description = new JLabel(property.description());
            description.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
            description.setForeground(ThemeManager.getCurrentTheme().mutedForeground());
            description.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.add(description);
        }

        input.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.add(input);
        return row;
    }

    private Field createField(ElicitationProperty property) {
        switch (property.type()) {
            case STRING:
                return new StringField(property);
            case SINGLE_SELECT:
                return new SingleSelectField(property);
            case BOOLEAN:
                return new BooleanField(property);
            case INTEGER:
                return new NumericField(property, true);
            case NUMBER:
                return new NumericField(property, false);
            case MULTI_SELECT:
                return new MultiSelectField(property);
            default:
                return null;
        }
    }

    private static String message(String key, Object... args) {
        return NbBundle.getMessage(UIBundle.class, key, args);
    }

    private static String requiredMessage() {
        return message("MSG_ElicitationRequired");
    }

    private abstract class Field {
        final ElicitationProperty property;
        private final List<Runnable> changeListeners = new ArrayList<>();

        Field(ElicitationProperty property) {
            this.property = property;
        }

        abstract JComponent component();

        abstract Object value();

        abstract boolean hasValue();

        abstract String error();

        final void notifyOnChange(Runnable listener) {
            changeListeners.add(listener);
        }

        final void fireChange() {
            for (Runnable listener : changeListeners) {
                listener.run();
            }
        }
    }

    private final class StringField extends Field {
        private final JComponent component;
        private final JTextComponent input;

        StringField(ElicitationProperty property) {
            super(property);
            String initial = property.defaultValue() instanceof String text ? text : "";
            boolean multiline = property.maxLength() == null || property.maxLength() > 120;
            if (multiline) {
                JTextArea area = new JTextArea(initial, 3, 24);
                UIUtils.configureWrap(area);
                area.getInputMap().put(
                        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "submitElicitationForm");
                // Enter now submits, so the newline keystroke must be bound explicitly instead of
                // relying on the default keymap to still insert one.
                area.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,
                        InputEvent.SHIFT_DOWN_MASK), "insert-break");
                area.getActionMap().put("submitElicitationForm", new AbstractAction() {
                    @Override
                    public void actionPerformed(ActionEvent event) {
                        fireSubmit();
                    }
                });
                JScrollPane scroll = new JScrollPane(area);
                scroll.setPreferredSize(new Dimension(320, 64));
                scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 96));
                input = area;
                component = scroll;
            } else {
                JTextField textField = new JTextField(initial);
                textField.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                        textField.getPreferredSize().height));
                input = textField;
                component = textField;
            }
            input.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent event) {
                    fireChange();
                }

                @Override
                public void removeUpdate(DocumentEvent event) {
                    fireChange();
                }

                @Override
                public void changedUpdate(DocumentEvent event) {
                    fireChange();
                }
            });
        }

        @Override
        JComponent component() {
            return component;
        }

        @Override
        Object value() {
            String text = input.getText();
            return text == null || text.isBlank() ? null : text;
        }

        @Override
        boolean hasValue() {
            String text = input.getText();
            return text != null && !text.isBlank();
        }

        @Override
        String error() {
            String text = input.getText() != null ? input.getText() : "";
            if (text.isBlank()) {
                return property.required() ? requiredMessage() : null;
            }
            // The schema's `pattern` is deliberately not matched here: an agent-supplied regular
            // expression run on every keystroke can backtrack exponentially and freeze the IDE,
            // and the agent validates the answer anyway (ADR 0049).
            if (property.minLength() != null && text.length() < property.minLength()) {
                return message("MSG_ElicitationMinLength", property.minLength());
            }
            if (property.maxLength() != null && text.length() > property.maxLength()) {
                return message("MSG_ElicitationMaxLength", property.maxLength());
            }
            return formatError(text);
        }

        private String formatError(String text) {
            String format = property.format();
            if (format == null) {
                return null;
            }
            switch (format) {
                case "email":
                    return EMAIL_PATTERN.matcher(text).matches()
                            ? null : message("MSG_ElicitationEmail");
                case "uri":
                    try {
                        // JSON Schema `uri` means an absolute URI, not any parseable reference.
                        return new URI(text).isAbsolute()
                                ? null : message("MSG_ElicitationUri");
                    } catch (URISyntaxException ex) {
                        return message("MSG_ElicitationUri");
                    }
                case "date":
                    try {
                        LocalDate.parse(text);
                        return null;
                    } catch (DateTimeParseException ex) {
                        return message("MSG_ElicitationDate");
                    }
                case "date-time":
                    return isDateTime(text) ? null : message("MSG_ElicitationDate");
                default:
                    return null;
            }
        }
    }

    private final class SingleSelectField extends Field {
        private final JComboBox<EnumOption> combo;

        SingleSelectField(ElicitationProperty property) {
            super(property);
            DefaultComboBoxModel<EnumOption> model = new DefaultComboBoxModel<>();
            // The placeholder is always first: DefaultComboBoxModel selects the first element it
            // is given, so omitting it for a required field would pre-answer the question with
            // options[0] and enable Submit the moment the form opened.
            model.addElement(NO_SELECTION);
            for (EnumOption option : property.options()) {
                model.addElement(option);
            }
            combo = new JComboBox<>(model);
            combo.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                    combo.getPreferredSize().height));
            combo.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value,
                        int index, boolean isSelected, boolean cellHasFocus) {
                    super.getListCellRendererComponent(
                            list, value, index, isSelected, cellHasFocus);
                    if (value instanceof EnumOption option) {
                        setText(option.title() != null && !option.title().isBlank()
                                ? option.title() : option.value());
                        setToolTipText(option.description());
                    }
                    return this;
                }
            });
            if (property.defaultValue() != null) {
                String defaultValue = String.valueOf(property.defaultValue());
                for (EnumOption option : property.options()) {
                    if (option.value().equals(defaultValue)) {
                        combo.setSelectedItem(option);
                        break;
                    }
                }
            }
            combo.addActionListener(event -> fireChange());
        }

        @Override
        JComponent component() {
            return combo;
        }

        @Override
        Object value() {
            EnumOption selected = (EnumOption) combo.getSelectedItem();
            return selected == null || selected.value().isEmpty() ? null : selected.value();
        }

        @Override
        boolean hasValue() {
            return value() != null;
        }

        @Override
        String error() {
            return property.required() && value() == null ? requiredMessage() : null;
        }
    }

    private final class BooleanField extends Field {
        private final JCheckBox checkBox;

        BooleanField(ElicitationProperty property) {
            super(property);
            boolean selected = Boolean.TRUE.equals(property.defaultValue());
            checkBox = new JCheckBox("", selected);
            checkBox.setOpaque(false);
            checkBox.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
            checkBox.addItemListener(event -> fireChange());
        }

        @Override
        JComponent component() {
            return checkBox;
        }

        @Override
        Object value() {
            return checkBox.isSelected();
        }

        @Override
        boolean hasValue() {
            return true;
        }

        @Override
        String error() {
            return null;
        }
    }

    private final class NumericField extends Field {
        private final JTextField input;
        private final boolean integer;

        NumericField(ElicitationProperty property, boolean integer) {
            super(property);
            this.integer = integer;
            String initial = "";
            if (property.defaultValue() instanceof Number number) {
                initial = integer ? String.valueOf(number.longValue())
                        : String.valueOf(number.doubleValue());
            }
            input = new JTextField(initial, 12);
            input.setMaximumSize(new Dimension(Integer.MAX_VALUE,
                    input.getPreferredSize().height));
            input.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent event) {
                    fireChange();
                }

                @Override
                public void removeUpdate(DocumentEvent event) {
                    fireChange();
                }

                @Override
                public void changedUpdate(DocumentEvent event) {
                    fireChange();
                }
            });
        }

        @Override
        JComponent component() {
            return input;
        }

        @Override
        Object value() {
            Number number = parseNumber();
            return number;
        }

        @Override
        boolean hasValue() {
            return input.getText() != null && !input.getText().isBlank();
        }

        @Override
        String error() {
            String text = input.getText();
            if (text == null || text.isBlank()) {
                return property.required() ? requiredMessage() : null;
            }
            Number number = parseNumber();
            if (number == null) {
                return message("MSG_ElicitationNumber");
            }
            if (property.minimum() != null
                    && number.doubleValue() < property.minimum().doubleValue()) {
                return message("MSG_ElicitationMinimum", property.minimum());
            }
            if (property.maximum() != null
                    && number.doubleValue() > property.maximum().doubleValue()) {
                return message("MSG_ElicitationMaximum", property.maximum());
            }
            return null;
        }

        private Number parseNumber() {
            String text = input.getText();
            if (text == null || text.isBlank()) {
                return null;
            }
            try {
                if (integer) {
                    return Long.parseLong(text.trim());
                }
                double parsed = Double.parseDouble(text.trim());
                // Double.parseDouble also accepts "NaN", "Infinity" and an overflowing literal;
                // none of them exist in JSON, and the schema declared a number.
                return Double.isFinite(parsed) ? parsed : null;
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }

    private final class MultiSelectField extends Field {
        private final JPanel panel = new JPanel();
        private final Map<String, JCheckBox> boxes = new LinkedHashMap<>();

        MultiSelectField(ElicitationProperty property) {
            super(property);
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setOpaque(false);
            List<?> defaults = property.defaultValue() instanceof List<?> list ? list : List.of();
            for (EnumOption option : property.options()) {
                JCheckBox box = new JCheckBox(
                        option.title() != null && !option.title().isBlank()
                                ? option.title() : option.value(),
                        defaults.contains(option.value()));
                box.setToolTipText(option.description());
                box.setOpaque(false);
                box.setFont(ThemeManager.getFont().deriveFont(Font.PLAIN));
                box.addItemListener(event -> fireChange());
                boxes.put(option.value(), box);
                panel.add(box);
            }
        }

        @Override
        JComponent component() {
            return panel;
        }

        @Override
        Object value() {
            List<String> selected = selectedValues();
            return selected.isEmpty() ? null : selected;
        }

        @Override
        boolean hasValue() {
            return !selectedValues().isEmpty();
        }

        @Override
        String error() {
            List<String> selected = selectedValues();
            if (selected.isEmpty()) {
                return property.required() ? requiredMessage() : null;
            }
            if (property.minItems() != null && selected.size() < property.minItems()) {
                return message("MSG_ElicitationMinItems", property.minItems());
            }
            if (property.maxItems() != null && selected.size() > property.maxItems()) {
                return message("MSG_ElicitationMaxItems", property.maxItems());
            }
            return null;
        }

        private List<String> selectedValues() {
            List<String> selected = new ArrayList<>();
            for (Map.Entry<String, JCheckBox> entry : boxes.entrySet()) {
                if (entry.getValue().isSelected()) {
                    selected.add(entry.getKey());
                }
            }
            return selected;
        }
    }

    /** RFC 3339 date-time: an offset (or {@code Z}) is required, unlike a bare local timestamp. */
    private static boolean isDateTime(String text) {
        try {
            OffsetDateTime.parse(text);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }
}
