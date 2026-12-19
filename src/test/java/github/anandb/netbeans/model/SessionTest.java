package github.anandb.netbeans.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTest {

    @Test
    void testSessionCreation() {
        Session session = new Session("id123", "Title", "/path/to/cwd",
                null, null, null, null, null, null);
        assertEquals("id123", session.id());
        assertEquals("Title", session.title());
        assertEquals("/path/to/cwd", session.cwd());
        assertEquals("/path/to/cwd", session.effectiveDirectory());
    }

    @Test
    void directoryAliasDeserializesIntoEffectiveDirectory() throws Exception {
        Session session = new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                "{\"sessionId\":\"1\",\"title\":\"T\",\"directory\":\"/some/dir\"}",
                Session.class);
        assertEquals("/some/dir", session.cwd());
        assertEquals("/some/dir", session.effectiveDirectory());
    }

    @Test
    void cwdWinsWhenPayloadHasBothCwdAndDirectory() throws Exception {
        Session session = new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                "{\"sessionId\":\"1\",\"title\":\"T\",\"cwd\":\"/cwd\",\"directory\":\"/dir\"}",
                Session.class);
        assertEquals("/cwd", session.cwd());
    }

    @Test
    void testSessionConfigOption() {
        SessionConfigOption option = new SessionConfigOption("opt1", "label", "desc", "category", "text", "val", null);
        assertEquals("opt1", option.id());
        assertEquals("category", option.category());
        assertEquals("label", option.name());
        assertEquals("desc", option.description());
        assertEquals("val", option.currentValue());
        assertNull(option.options());
    }

    @Test
    void blankCategoryIsInferredFromAStandardOptionId() {
        // Junie reports its agent mode as {"id":"mode"} without a category; the id is the
        // only signal ConfigPanelController has to bind the mode combo.
        assertEquals("mode", new SessionConfigOption("mode", "Mode", null, null,
                "select", "default", null).category());
        assertEquals("model", new SessionConfigOption("model", "Model", null, "",
                "select", "m1", null).category());
        assertEquals("mode", new SessionConfigOption("mode", "Mode", null, "mode",
                "select", "default", null).category());
        assertNull(new SessionConfigOption("brave_mode", "Brave Mode", null, null,
                "select", "brave-auto", null).category());
    }

    @Test
    void groupedModelOptionsAreFlattenedToLeaves() throws Exception {
        // Junie's model option groups rows by provider: {group, name, options:[...]}.
        String json = """
                {"id":"model","name":"Model","category":"model","type":"select",
                 "currentValue":"v1:12:jetbrains-ai:junie-lite",
                 "options":[{"group":"jetbrains-ai","name":"JetBrains AI","options":[
                    {"value":"v1:12:jetbrains-ai:junie-lite","name":"Lite","description":""},
                    {"value":"v1:12:jetbrains-ai:gpt-6-luna","name":"Luna","description":""}]}]}
                """;
        SessionConfigOption option = new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(json, SessionConfigOption.class);
        assertEquals(List.of("v1:12:jetbrains-ai:junie-lite", "v1:12:jetbrains-ai:gpt-6-luna"),
                option.options().stream().map(SessionConfigSelectOption::value).toList());
    }

    @Test
    void booleanConfigOptionReadsBooleanCurrentValue() throws Exception {
        SessionConfigOption option = new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                "{\"id\":\"fast\",\"name\":\"Fast mode\",\"description\":\"Use faster replies\","
                        + "\"category\":\"speed\",\"type\":\"boolean\",\"currentValue\":true}",
                SessionConfigOption.class);
        assertTrue(option.isBoolean());
        assertTrue(option.currentBooleanValue());
        assertNull(option.options());
        SessionConfigOption off = new SessionConfigOption("fast", "Fast mode", null, "speed",
                "boolean", "false", null);
        assertFalse(off.currentBooleanValue());
    }

    @Test
    void categoryLessModeOptionKeepsItsIdAsTheCategory() {
        SessionConfigOption option = new SessionConfigOption("mode", "Mode", null, null,
                "select", "default", null);
        assertEquals("mode", option.category());
    }

    @Test
    void projectNameUsesTheEffectiveDirectory() {
        assertEquals("proj", new Session("1", "T", "/work/proj", null, null, null,
                null, null, null).projectName());
        assertEquals("proj", new Session("2", "T", "/work/proj/", null, null, null,
                null, null, null).projectName());
        assertNull(new Session("3", "T", " ", null, null, null, null, null, null)
                .projectName());
        assertNull(new Session("4", "T", null, null, null, null, null, null, null)
                .projectName());
    }

    @Test
    void withModelsAndModesKeepsSessionIdentity() {
        Session session = new Session("id", "Title", "/cwd", "parent", "now",
                null, null, null, null);
        ModelsInfo models = new ModelsInfo(List.of(), "model-1");
        ModesInfo modes = new ModesInfo(List.of(), "mode-1");

        Session copy = session.withModelsAndModes(models, modes);

        assertEquals(session.id(), copy.id());
        assertEquals(session.title(), copy.title());
        assertEquals(session.cwd(), copy.cwd());
        assertEquals(session.parentID(), copy.parentID());
        assertEquals(session.updatedAt(), copy.updatedAt());
        assertEquals(models, copy.models());
        assertEquals(modes, copy.modes());
    }
}
