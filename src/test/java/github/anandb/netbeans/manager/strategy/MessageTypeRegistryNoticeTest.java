package github.anandb.netbeans.manager.strategy;

import static github.anandb.netbeans.json.Json.jsonRpc;
import static github.anandb.netbeans.json.Json.obj;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.logging.Level;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import github.anandb.netbeans.contract.UIHandler;
import github.anandb.netbeans.json.MapperSupplier;
import github.anandb.netbeans.json.ObjectBuilder;
import github.anandb.netbeans.model.MessageType;
import github.anandb.netbeans.model.ProcessedMessage;
import github.anandb.netbeans.model.SessionUpdate;

/**
 * Standard ACP notice updates: rendered as notice bubbles with severity, title and
 * plain-text description, never dropped as chatter or reclassified as tool text.
 */
class MessageTypeRegistryNoticeTest {

    private static final ObjectMapper MAPPER = MapperSupplier.get();

    private UIHandler handler;
    private MessageTypeRegistry registry;

    @BeforeEach
    void setUp() {
        handler = mock(UIHandler.class);
        registry = new MessageTypeRegistry();
        MessageTypeRegistry.invalidateSession("s1");
    }

    @Test
    void noticeBecomesANoticeBubbleWithItsSeverity() {
        registry.handle(notice("s1", "warning", "MCP server unavailable",
                "Optional, continuing with available tools."), handler);

        ProcessedMessage pm = captureDisplayed();
        assertEquals(MessageType.notice, pm.messageType());
        assertEquals(Level.WARNING, pm.severity());
        assertEquals("**MCP server unavailable**\n\nOptional, continuing with available tools.",
                pm.text());
        assertEquals("MCP server unavailable\n\nOptional, continuing with available tools.",
                pm.rawText());
    }

    @Test
    void severitiesMapToExpectedLevels() {
        registry.handle(notice("s1", "info", "Info", null), handler);
        assertEquals(Level.INFO, captureDisplayed().severity());

        registry.handle(notice("s1", " WARNING ", "Warn", null), handler);
        assertEquals(Level.WARNING, captureDisplayed().severity());

        registry.handle(notice("s1", "warn", "Short warn", null), handler);
        assertEquals(Level.WARNING, captureDisplayed().severity());

        registry.handle(notice("s1", "error", "Err", null), handler);
        assertEquals(Level.SEVERE, captureDisplayed().severity());

        registry.handle(notice("s1", "SEVERE", "Severe", null), handler);
        assertEquals(Level.SEVERE, captureDisplayed().severity());
    }

    @Test
    void missingAndUnknownSeveritiesRenderAsInfo() {
        registry.handle(notice("s1", null, "No severity", null), handler);
        assertEquals(Level.INFO, captureDisplayed().severity());

        registry.handle(notice("s1", "   ", "Blank severity", null), handler);
        assertEquals(Level.INFO, captureDisplayed().severity());

        registry.handle(notice("s1", "_future", "Custom severity", null), handler);
        assertEquals(Level.INFO, captureDisplayed().severity());

        registry.handle(notice("s1", "off", "Off severity", null), handler);
        assertEquals(Level.INFO, captureDisplayed().severity());
    }

    @Test
    void descriptionIsPlainTextEscapedNotMarkdown() {
        registry.handle(notice("s1", "info", "Heads up",
                "**Plain text**, not Markdown.\nWork continues."), handler);

        String text = captureDisplayed().text();
        assertTrue(text.contains("\\*\\*Plain text\\*\\*, not Markdown."), text);
        assertFalse(text.contains("**Plain text**"), "description markdown must be escaped");
    }

    @Test
    void titleOnlyAndDescriptionOnlyAreBothRendered() {
        registry.handle(notice("s1", "info", "Only title", null), handler);
        assertEquals("**Only title**", captureDisplayed().text());

        registry.handle(notice("s1", "error", null, "Only description"), handler);
        assertEquals("Only description", captureDisplayed().text());
    }

    @Test
    void blankNoticeIsIgnored() {
        registry.handle(notice("s1", "info", " ", null), handler);
        verify(handler, never()).displayMessage(any());
    }

    @Test
    void noticeIsNotReclassifiedByToolHeuristics() {
        registry.handle(notice("s1", "info", "DCP Sweep", null), handler);

        assertEquals(MessageType.notice, captureDisplayed().messageType());
    }

    private ProcessedMessage captureDisplayed() {
        ArgumentCaptor<ProcessedMessage> captor = ArgumentCaptor.forClass(ProcessedMessage.class);
        verify(handler, atLeastOnce()).displayMessage(captor.capture());
        return captor.getValue();
    }

    private static SessionUpdate notice(String sessionId, String severity, String title,
                                        String description) {
        ObjectBuilder update = obj("sessionUpdate", "notice");
        if (severity != null) {
            update.put("severity", severity);
        }
        if (title != null) {
            update.put("title", title);
        }
        if (description != null) {
            update.put("description", description);
        }
        var root = jsonRpc("session/update")
                .put("params", obj("sessionId", sessionId).put("update", update));
        return MAPPER.convertValue(root, SessionUpdate.class);
    }
}
