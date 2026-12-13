package github.anandb.netbeans.ui.permission;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import github.anandb.netbeans.model.ElicitationRecords.Action;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationOutcome;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationProperty;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationRequest;
import github.anandb.netbeans.model.ElicitationRecords.ElicitationSchema;
import github.anandb.netbeans.model.ElicitationRecords.EnumOption;
import github.anandb.netbeans.model.ElicitationRecords.PropertyType;
import github.anandb.netbeans.support.ToolCallDiffParser.FileChange;
import github.anandb.netbeans.ui.TestUiUtils;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionRequestPanelElicitationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @BeforeEach
    void setUp() {
        TestUiUtils.setupTestUIManager();
    }

    private static ElicitationRequest singleChoiceRequest() {
        List<EnumOption> options = List.of(
                new EnumOption("a", "Option A", null),
                new EnumOption("b", "Option B", "The second option"));
        ElicitationProperty choice = new ElicitationProperty("choice",
                PropertyType.SINGLE_SELECT, "Choice", null, true, null, options,
                null, null, null, null, null, null, null, null);
        Map<String, ElicitationProperty> properties = new LinkedHashMap<>();
        properties.put("choice", choice);
        return new ElicitationRequest("form", "sess", null, null, "Pick one",
                new ElicitationSchema("Title", null, List.of("choice"), properties));
    }

    private static ElicitationRequest textRequest() {
        ElicitationProperty name = new ElicitationProperty("name", PropertyType.STRING,
                "Name", null, true, null, List.of(), 3, null, null, null,
                null, null, null, null);
        Map<String, ElicitationProperty> properties = new LinkedHashMap<>();
        properties.put("name", name);
        return new ElicitationRequest("form", "sess", null, null, "Your name",
                new ElicitationSchema("Title", null, List.of("name"), properties));
    }

    private static List<JButton> buttons(Component root) {
        List<JButton> buttons = new ArrayList<>();
        collectButtons(root, buttons);
        return buttons;
    }

    private static void collectButtons(Component root, List<JButton> out) {
        if (root instanceof JButton button) {
            out.add(button);
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectButtons(child, out);
            }
        }
    }

    private static ElicitationRequest urlRequest() {
        return ElicitationRequest.url("sess", null, "12", "github-oauth-001",
                "https://agent.example.com/connect?elicitationId=github-oauth-001",
                "Please authorize access to your repositories.");
    }

    @Test
    void urlModeShowsTheAddressWithoutASubmitButton() throws Exception {
        PermissionRequestPanel panel = new PermissionRequestPanel();
        AtomicReference<String> resultText = new AtomicReference<>();
        panel.setOnResult((text, allowed, optionId) -> resultText.set(text));
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEdt(() -> panel.showElicitation(urlRequest(), response));

        JTextArea link = find(panel, JTextArea.class);
        assertNotNull(link, "the address itself must be visible and selectable");
        assertTrue(link.getText().contains("https://agent.example.com/connect"));
        assertNull(buttonTitled(panel, "Submit"), "there is nothing to submit in url mode");
        assertNotNull(buttonTitled(panel, "Open"));
        assertNotNull(buttonTitled(panel, "Copy link"));

        JButton open = buttonTitled(panel, "Open");
        onEdt(open::doClick);

        ElicitationOutcome outcome = response.get(5, TimeUnit.SECONDS);
        assertEquals(Action.ACCEPT, outcome.action());
        assertTrue(outcome.content().isEmpty());
        assertTrue(resultText.get().startsWith("Answered: "),
                "the thread records that the link was accepted");
        onEdt(panel::removeNotify);
    }

    private static JButton buttonTitled(PermissionRequestPanel panel, String text) {
        return buttons(panel).stream()
                .filter(button -> text.equals(button.getText()))
                .findFirst().orElse(null);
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

    private static void onEdt(Runnable task) throws Exception {
        SwingUtilities.invokeAndWait(task);
    }

    @Test
    void singleChoiceRendersOneClickButtonsAndAcceptsTheClick() throws Exception {
        PermissionRequestPanel panel = new PermissionRequestPanel();
        AtomicReference<String> resultText = new AtomicReference<>();
        AtomicReference<Boolean> resultAllowed = new AtomicReference<>();
        panel.setOnResult((text, allowed, optionId) -> {
            resultText.set(text);
            resultAllowed.set(allowed);
        });
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEdt(() -> panel.showElicitation(singleChoiceRequest(), response));
        JButton optionB = buttonTitled(panel, "Option B");
        assertNotNull(optionB, "each option is a primary action button");
        assertNotNull(buttonTitled(panel, "Decline"));
        assertEquals("The second option", optionB.getToolTipText());

        onEdt(optionB::doClick);
        ElicitationOutcome outcome = response.get(5, TimeUnit.SECONDS);

        assertEquals(Action.ACCEPT, outcome.action());
        assertEquals("b", outcome.content().get("choice"));
        assertEquals("Answered: Option B", resultText.get());
        assertEquals(Boolean.TRUE, resultAllowed.get());
        onEdt(panel::removeNotify);
    }

    @Test
    void generalFormKeepsSubmitDisabledUntilValid() throws Exception {
        PermissionRequestPanel panel = new PermissionRequestPanel();
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEdt(() -> panel.showElicitation(textRequest(), response));
        JButton submit = buttonTitled(panel, "Submit");
        assertNotNull(submit);
        assertFalse(submit.isEnabled(), "Submit must stay disabled while the required field is empty");

        JTextArea input = find(panel, JTextArea.class);
        assertNotNull(input);
        onEdt(() -> input.setText("ab"));
        assertFalse(submit.isEnabled(), "the minimum length must also gate Submit");

        onEdt(() -> input.setText("abc"));
        assertTrue(submit.isEnabled());
        onEdt(submit::doClick);

        ElicitationOutcome outcome = response.get(5, TimeUnit.SECONDS);
        assertEquals(Action.ACCEPT, outcome.action());
        assertEquals("abc", outcome.content().get("name"));
        onEdt(panel::removeNotify);
    }

    @Test
    void declineCompletesWithDecline() throws Exception {
        PermissionRequestPanel panel = new PermissionRequestPanel();
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEdt(() -> panel.showElicitation(singleChoiceRequest(), response));
        JButton decline = buttonTitled(panel, "Decline");
        assertNotNull(decline);
        onEdt(decline::doClick);

        assertEquals(Action.DECLINE, response.get(5, TimeUnit.SECONDS).action());
        onEdt(panel::removeNotify);
    }

    @Test
    void lateDiffLoadCannotReplaceAnElicitationForm() throws Exception {
        PermissionRequestPanel panel = new PermissionRequestPanel();
        CompletableFuture<String> permission = new CompletableFuture<>();
        CompletableFuture<ElicitationOutcome> elicitation = new CompletableFuture<>();
        ObjectNode toolCall = MAPPER.createObjectNode()
                .put("kind", "edit").put("title", "Write /tmp/notes.txt");

        // Both requests are shown in one EDT task, so the background diff load can only land
        // after the elicitation already owns the panel.
        AtomicReference<CompletableFuture<List<FileChange>>> loading = new AtomicReference<>();
        onEdt(() -> {
            panel.showRequest("Allow edit?", null, permission, toolCall);
            loading.set(panel.getFileChangesFuture());
            panel.showElicitation(singleChoiceRequest(), elicitation);
        });

        assertNotNull(loading.get(), "the permission queued an async diff load");
        loading.get().get(5, TimeUnit.SECONDS);
        onEdt(() -> { });
        onEdt(() -> { });

        assertNotNull(buttonTitled(panel, "Option A"),
                "the stale callback must not rebuild the button row for the previous request");
        assertNotNull(buttonTitled(panel, "Decline"));
        assertFalse(elicitation.isDone(), "the form is still waiting on the user");
        onEdt(panel::removeNotify);
    }

    @Test
    void dismissalCancelsThePendingElicitation() throws Exception {
        PermissionRequestPanel panel = new PermissionRequestPanel();
        CompletableFuture<ElicitationOutcome> response = new CompletableFuture<>();

        onEdt(() -> panel.showElicitation(singleChoiceRequest(), response));
        onEdt(panel::dismissActiveRequest);

        assertEquals(Action.CANCEL, response.get(5, TimeUnit.SECONDS).action());
        onEdt(panel::removeNotify);
    }
}
