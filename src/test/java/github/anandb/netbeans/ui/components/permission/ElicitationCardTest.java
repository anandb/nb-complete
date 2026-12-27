package github.anandb.netbeans.ui.components.permission;


import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.JButton;
import javax.swing.JTextField;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationSchema;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import github.anandb.netbeans.ui.EdtTestMethodExtension;
import github.anandb.netbeans.ui.TestUiUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The card is the only place the elicitation UI is wired, so the sidebar panel
 * inherits whatever these assertions pin down.
 */
@ExtendWith(EdtTestMethodExtension.class)
class ElicitationCardTest {

    @BeforeEach
    void setUp() {
        TestUiUtils.setupTestUIManager();
    }

    @Test
    void fastPathAnswersWithTheChosenOptionValue() {
        ElicitationCard card = new ElicitationCard(choiceRequest(true, 2));
        List<ElicitationOutcome> outcomes = new ArrayList<>();
        card.setOutcomeHandler(outcomes::add);

        assertNull(card.form(), "one required choice renders as buttons, not fields");
        assertTrue(card.isSingleChoiceFastPath());
        assertEquals(3, card.buttons().size(), "two options plus Decline");

        card.buttons().get(1).doClick();

        assertEquals(1, outcomes.size());
        assertEquals(Action.ACCEPT, outcomes.get(0).action());
        assertEquals(Map.of("choice", "v1"), outcomes.get(0).content());
    }

    @Test
    void declineIsTheLastButtonOnBothPaths() {
        ElicitationCard fast = new ElicitationCard(choiceRequest(true, 2));
        List<ElicitationOutcome> fastOutcomes = new ArrayList<>();
        fast.setOutcomeHandler(fastOutcomes::add);
        fast.buttons().get(fast.buttons().size() - 1).doClick();
        assertEquals(Action.DECLINE, fastOutcomes.get(0).action());

        ElicitationCard form = new ElicitationCard(textRequest());
        List<ElicitationOutcome> formOutcomes = new ArrayList<>();
        form.setOutcomeHandler(formOutcomes::add);
        form.buttons().get(0).doClick();
        assertEquals(Action.DECLINE, formOutcomes.get(0).action());
    }

    @Test
    void optionalSingleChoiceIsAFormNotButtons() {
        ElicitationCard card = new ElicitationCard(choiceRequest(false, 2));
        assertNotNull(card.form(), "an optional choice can be left empty, so it needs a control");
        assertFalse(card.isSingleChoiceFastPath());
    }

    @Test
    void formKeepsSubmitDisabledUntilTheRequiredFieldIsFilled() {
        ElicitationCard card = new ElicitationCard(textRequest());
        List<ElicitationOutcome> outcomes = new ArrayList<>();
        card.setOutcomeHandler(outcomes::add);

        assertNotNull(card.form());
        List<JButton> buttons = card.buttons();
        assertEquals(2, buttons.size(), "Decline and Submit");
        JButton submit = buttons.get(1);
        assertFalse(submit.isEnabled(), "an empty required field must not be submittable");

        JTextField field = find(card.form(), JTextField.class).get(0);
        field.setText("Ada");

        assertTrue(submit.isEnabled());
        submit.doClick();

        assertEquals(1, outcomes.size());
        assertEquals(Action.ACCEPT, outcomes.get(0).action());
        assertEquals(Map.of("name", "Ada"), outcomes.get(0).content());
    }

    @Test
    void summaryPrefersOptionTitlesAndCapsTheLine() {
        assertEquals("Option 1", ElicitationCard.summaryOf(choiceRequest(true, 2),
                ElicitationOutcome.accept(Map.of("choice", "v1"))));

        String longAnswer = "x".repeat(120);
        String summary = ElicitationCard.summaryOf(textRequest(),
                ElicitationOutcome.accept(Map.of("name", longAnswer)));
        assertEquals(78, summary.length(), "77 characters plus the ellipsis");
        assertTrue(summary.endsWith("\u2026"));
    }

    private static final class RecordingUrlActions implements ElicitationCard.UrlActions {

        private final List<String> calls = new ArrayList<>();

        @Override
        public void open(String url) {
            calls.add("open " + url);
        }

        @Override
        public void copy(String url) {
            calls.add("copy " + url);
        }
    }

    private static ElicitationRequest urlRequest() {
        return ElicitationRequest.url("sess", null, "12", "github-oauth-001",
                "https://agent.example.com/connect?elicitationId=github-oauth-001",
                "Please authorize access to your repositories.");
    }

    @Test
    void urlModeOpensOnlyAfterAnExplicitClick() {
        RecordingUrlActions actions = new RecordingUrlActions();
        ElicitationCard card = new ElicitationCard(urlRequest(), actions);
        List<ElicitationOutcome> outcomes = new ArrayList<>();
        card.setOutcomeHandler(outcomes::add);

        assertNotNull(card.form(), "url mode renders a body; it is not the one-click fast path");
        assertFalse(card.isSingleChoiceFastPath());
        assertEquals(3, card.buttons().size(), "Open, Copy link, Decline");
        assertEquals(List.of(), actions.calls, "nothing opens before the user clicks");
        assertEquals(List.of(), outcomes, "and nothing is answered either");

        card.buttons().get(0).doClick();

        assertEquals(List.of("open https://agent.example.com/connect?elicitationId=github-oauth-001"),
                actions.calls);
        assertEquals(1, outcomes.size());
        assertEquals(Action.ACCEPT, outcomes.get(0).action());
        assertTrue(outcomes.get(0).content().isEmpty(), "url accept carries no content");
    }

    @Test
    void copyingTheLinkAnswersWithoutOpeningAnything() {
        RecordingUrlActions actions = new RecordingUrlActions();
        ElicitationCard card = new ElicitationCard(urlRequest(), actions);
        List<ElicitationOutcome> outcomes = new ArrayList<>();
        card.setOutcomeHandler(outcomes::add);

        card.buttons().get(1).doClick();

        assertEquals(List.of("copy https://agent.example.com/connect?elicitationId=github-oauth-001"),
                actions.calls);
        assertEquals(Action.ACCEPT, outcomes.get(0).action());
    }

    @Test
    void urlModeDeclinesAndReadsAsAnAnsweredLink() {
        ElicitationCard card = new ElicitationCard(urlRequest(), new RecordingUrlActions());
        List<ElicitationOutcome> outcomes = new ArrayList<>();
        card.setOutcomeHandler(outcomes::add);

        card.buttons().get(2).doClick();

        assertEquals(Action.DECLINE, outcomes.get(0).action());

        String summary = ElicitationCard.summaryOf(urlRequest(),
                ElicitationOutcome.accept(Map.of()));
        assertFalse(summary.isBlank(), "the breadcrumb must say something");
        assertFalse(summary.contains("null"));
    }

    private static ElicitationRequest choiceRequest(boolean required, int optionCount) {
        List<EnumOption> options = new ArrayList<>();
        for (int i = 0; i < optionCount; i++) {
            options.add(new EnumOption("v" + i, "Option " + i, null));
        }
        ElicitationProperty choice = new ElicitationProperty("choice",
                PropertyType.SINGLE_SELECT, "Choice", null, required, null, options,
                null, null, null, null, null, null, null, null);
        return request(choice);
    }

    private static ElicitationRequest textRequest() {
        ElicitationProperty name = new ElicitationProperty("name", PropertyType.STRING,
                "Name", null, true, null, List.of(), null, 120, null, null,
                null, null, null, null);
        return request(name);
    }

    private static ElicitationRequest request(ElicitationProperty property) {
        Map<String, ElicitationProperty> properties = new LinkedHashMap<>();
        properties.put(property.key(), property);
        return new ElicitationRequest("form", "session", null, null, "Fill this in",
                new ElicitationSchema("Title", null, List.of(property.key()), properties));
    }

    private static <T extends Component> List<T> find(Container root, Class<T> type) {
        List<T> found = new ArrayList<>();
        collect(root, type, found);
        return found;
    }

    private static <T extends Component> void collect(Container root, Class<T> type, List<T> found) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof Container container) {
                collect(container, type, found);
            }
        }
    }
}
