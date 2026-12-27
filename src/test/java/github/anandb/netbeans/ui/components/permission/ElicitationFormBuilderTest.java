package github.anandb.netbeans.ui.components.permission;


import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationSchema;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import github.anandb.netbeans.ui.TestUiUtils;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(EdtTestMethodExtension.class)
class ElicitationFormBuilderTest {

    @BeforeEach
    void setUp() {
        TestUiUtils.setupTestUIManager();
    }

    private static ElicitationRequest request(ElicitationProperty... properties) {
        Map<String, ElicitationProperty> map = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        for (ElicitationProperty property : properties) {
            map.put(property.key(), property);
            if (property.required()) {
                required.add(property.key());
            }
        }
        return new ElicitationRequest("form", "sess", null, null, "Prompt",
                new ElicitationSchema("Title", "Description", required, map));
    }

    private static ElicitationProperty property(String key, PropertyType type, boolean required,
            Object defaultValue, List<EnumOption> options) {
        return new ElicitationProperty(key, type, key, null, required, defaultValue, options,
                null, null, null, null, null, null, null, null);
    }

    private static ElicitationProperty choice(boolean required, int count) {
        List<EnumOption> options = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            options.add(new EnumOption("v" + i, "Option " + i, null));
        }
        return property("choice", PropertyType.SINGLE_SELECT, required, null, options);
    }

    private static <T extends Component> T find(Component root, Class<T> type) {
        if (type.isInstance(root)) {
            return type.cast(root);
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static List<JCheckBox> findCheckBoxes(Component root) {
        List<JCheckBox> boxes = new ArrayList<>();
        collectCheckBoxes(root, boxes);
        return boxes;
    }

    private static void collectCheckBoxes(Component root, List<JCheckBox> out) {
        if (root instanceof JCheckBox box) {
            out.add(box);
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectCheckBoxes(child, out);
            }
        }
    }

    private static JCheckBox boxTitled(List<JCheckBox> boxes, String text) {
        return boxes.stream().filter(box -> text.equals(box.getText())).findFirst().orElse(null);
    }

    @Test
    void singleRequiredChoiceOfAtMostSixOptionsIsOneClick() {
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(choice(true, 6)));

        assertTrue(builder.isSingleChoiceFastPath());
        assertEquals(6, builder.fastPathOptions().size());
        assertEquals("choice", builder.singleProperty().key());
    }

    @Test
    void moreThanSixChoicesUseTheFormPath() {
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(choice(true, 7)));

        assertFalse(builder.isSingleChoiceFastPath());
    }

    @Test
    void optionalSingleChoiceIsNotOneClick() {
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(choice(false, 2)));

        assertFalse(builder.isSingleChoiceFastPath());
    }

    @Test
    void requiredTextStartsInvalidAndBecomesValid() {
        ElicitationProperty name = new ElicitationProperty("name", PropertyType.STRING,
                "Name", null, true, null, List.of(), 3, null, null, null, null, null, null, null);
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(name));
        JComponent form = builder.build();

        assertFalse(builder.isValid());
        JTextArea input = find(form, JTextArea.class);
        assertNotNull(input, "an unbounded string renders as a multiline field");

        input.setText("ab");
        assertFalse(builder.isValid());

        input.setText("abc");
        assertTrue(builder.isValid());
        assertEquals(Map.of("name", "abc"), builder.values());
    }

    @Test
    void agentSuppliedPatternIsNeverExecuted() {
        // ADR 0049: an agent regex run per keystroke on the EDT can backtrack exponentially, so
        // the client does not match it at all; the agent validates the answer it receives.
        ElicitationProperty name = new ElicitationProperty("name", PropertyType.STRING,
                "Name", null, true, null, List.of(), null, null, "(a+)+$", null,
                null, null, null, null);
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(name));
        JTextArea area = find(builder.build(), JTextArea.class);
        assertNotNull(area);

        area.setText("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaab");
        assertTrue(builder.isValid(), "the pattern must not be matched, and must not hang");
    }

    @Test
    void multilineFieldBindsShiftEnterToNewline() {
        ElicitationProperty name = property("name", PropertyType.STRING, true, null, List.of());
        JComponent form = new ElicitationFormBuilder(request(name)).build();
        JTextArea area = find(form, JTextArea.class);
        assertNotNull(area);

        assertEquals("submitElicitationForm", area.getInputMap().get(
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0)));
        assertEquals("insert-break", area.getInputMap().get(
                KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK)),
                "Enter submits, so Shift+Enter has to be bound explicitly to keep newlines");
    }

    @Test
    void requiredSelectIsNotPreAnswered() {
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(choice(true, 8)));
        JComboBox<?> combo = find(builder.build(), JComboBox.class);
        assertNotNull(combo);

        assertFalse(builder.isValid(),
                "the first option must not count as an answer the moment the form opens");
        assertNull(builder.values().get("choice"));

        combo.setSelectedIndex(1);
        assertTrue(builder.isValid());
        assertEquals("v0", builder.values().get("choice"));
    }

    @Test
    void optionalSelectCanStayUnanswered() {
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(choice(false, 3)));
        builder.build();

        assertTrue(builder.isValid());
        assertFalse(builder.values().containsKey("choice"),
                "the placeholder is not a value, so it stays out of the answer");
    }

    @Test
    void numberFieldRejectsNonFiniteValues() {
        ElicitationProperty ratio = property("ratio", PropertyType.NUMBER, true, null, List.of());
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(ratio));
        JTextField input = find(builder.build(), JTextField.class);
        assertNotNull(input);

        input.setText("1e999");
        assertFalse(builder.isValid(), "an overflowing literal is Infinity, which JSON cannot carry");
        input.setText("NaN");
        assertFalse(builder.isValid());
        input.setText("Infinity");
        assertFalse(builder.isValid());

        input.setText("1.5");
        assertTrue(builder.isValid());
        assertEquals(1.5d, builder.values().get("ratio"));
    }

    @Test
    void formatValidationFollowsTheDeclaredFormat() {
        ElicitationProperty link = new ElicitationProperty("link", PropertyType.STRING,
                "Link", null, true, null, List.of(), null, 120, null, "uri",
                null, null, null, null);
        ElicitationFormBuilder uri = new ElicitationFormBuilder(request(link));
        JTextField input = find(uri.build(), JTextField.class);
        assertNotNull(input);
        input.setText("a/b");
        assertFalse(uri.isValid(), "format uri requires an absolute URI");
        input.setText("https://example.com/a");
        assertTrue(uri.isValid());

        ElicitationProperty when = new ElicitationProperty("when", PropertyType.STRING,
                "When", null, true, null, List.of(), null, 120, null, "date-time",
                null, null, null, null);
        ElicitationFormBuilder dateTime = new ElicitationFormBuilder(request(when));
        JTextField stamp = find(dateTime.build(), JTextField.class);
        assertNotNull(stamp);
        stamp.setText("2024-01-01T10:00:00");
        assertFalse(dateTime.isValid(), "RFC 3339 date-time needs an offset");
        stamp.setText("2024-01-01T10:00:00Z");
        assertTrue(dateTime.isValid());
    }

    @Test
    void integerRangeIsEnforcedAndValueIsTyped() {
        ElicitationProperty count = new ElicitationProperty("count", PropertyType.INTEGER,
                "Count", null, true, null, List.of(), null, null, null, null,
                1L, 10L, null, null);
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(count));
        JTextField input = find(builder.build(), JTextField.class);
        assertNotNull(input);

        assertFalse(builder.isValid(), "an empty required number is invalid");

        input.setText("not a number");
        assertFalse(builder.isValid());

        input.setText("0");
        assertFalse(builder.isValid(), "the minimum must be respected");

        input.setText("11");
        assertFalse(builder.isValid(), "the maximum must be respected");

        input.setText("5");
        assertTrue(builder.isValid());
        assertEquals(5L, builder.values().get("count"));
    }

    @Test
    void multiSelectHonoursMinItems() {
        List<EnumOption> options = List.of(
                new EnumOption("x", "X", null),
                new EnumOption("y", "Y", null),
                new EnumOption("z", "Z", null));
        ElicitationProperty tags = new ElicitationProperty("tags", PropertyType.MULTI_SELECT,
                "Tags", null, true, null, options, null, null, null, null,
                null, null, 2, 3);
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(tags));
        List<JCheckBox> boxes = findCheckBoxes(builder.build());
        assertEquals(3, boxes.size());

        assertFalse(builder.isValid(), "a required multi-select needs a selection");
        boxTitled(boxes, "X").doClick();
        assertFalse(builder.isValid(), "minItems=2 still fails with one selection");

        boxTitled(boxes, "Y").doClick();
        assertTrue(builder.isValid());
        assertEquals(List.of("x", "y"), builder.values().get("tags"));
    }

    @Test
    void booleanDefaultIsPartOfTheContent() {
        ElicitationProperty flag = property("flag", PropertyType.BOOLEAN, false,
                Boolean.TRUE, List.of());
        ElicitationFormBuilder builder = new ElicitationFormBuilder(request(flag));
        builder.build();

        assertTrue(builder.isValid());
        assertEquals(Boolean.TRUE, builder.values().get("flag"));
    }
}
