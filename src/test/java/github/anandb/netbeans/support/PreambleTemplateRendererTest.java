package github.anandb.netbeans.support;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreambleTemplateRendererTest {

    private static final PreambleTemplateRenderer.Context CONTEXT =
            new PreambleTemplateRenderer.Context("claude", "linux", "");

    private static final String RENDERER_LINE = "IDE inline renderers — installed: PNG/JPEG/GIF/BMP.";

    @Test
    void defaultTemplateRendersAllSectionsInOrderForSelectedHarnessOnly() throws Exception {
        String template = AgentUtils.readResource("preamble.md");

        String rendered = PreambleTemplateRenderer.render(template,
                new PreambleTemplateRenderer.Context("claude", "linux", ""),
                () -> RENDERER_LINE);

        int criticalRules = rendered.indexOf("NEVER automatically commit");
        int harness = rendered.indexOf("# Claude Code Specific Rules");
        int guidelines = rendered.indexOf("# IDE Assistant Guidelines");
        int rendererLine = rendered.indexOf(RENDERER_LINE);
        int image = rendered.indexOf("Images:");
        assertTrue(criticalRules >= 0);
        assertTrue(harness > criticalRules);
        assertTrue(guidelines > harness);
        assertTrue(rendererLine > guidelines);
        assertTrue(image > rendererLine);
        assertFalse(rendered.contains("# Goose Specific Rules"));
        assertFalse(rendered.contains("# OpenCode Specific Rules"));
        assertFalse(rendered.contains("<!--"));
    }

    @Test
    void unknownHarnessReceivesGlobalOperationalGuardrails() throws Exception {
        String template = AgentUtils.readResource("preamble.md");

        String rendered = PreambleTemplateRenderer.render(template,
                new PreambleTemplateRenderer.Context("", "linux", ""),
                () -> RENDERER_LINE);

        assertTrue(rendered.contains("Non-interactive shell:"));
        assertTrue(rendered.contains("Scoped search:"));
        assertTrue(rendered.contains("Dedicated file tools:"));
        assertTrue(rendered.contains("Permission and policy boundaries:"));
        assertTrue(rendered.contains("Clickable file links:"));
        assertFalse(rendered.contains("Specific Rules"));
    }

    @Test
    void topCommentDocumentsVariableValuesAndIsStrippedFromOutput() throws Exception {
        String template = AgentUtils.readResource("preamble.md");

        assertTrue(template.contains("harness - selected harness id"));
        assertTrue(template.contains("platform - windows_wsl, windows, linux or mac"));
        assertTrue(template.contains("wsl - \"hosted\" when"));
        assertTrue(template.contains("graphics_tool_availability - detected IDE inline renderer"));

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");
        assertFalse(rendered.contains("Variables available"));
        assertFalse(rendered.contains("windows_wsl, windows, linux or mac"));
    }

    @Test
    void conditionalFormsEvaluateAgainstVariables() {
        String template = """
                <!-- global -->
                ALWAYS
                <!-- has(harness) -->
                HAS_HARNESS
                <!-- has(graphics_tool_availability) -->
                HAS_HINTS
                <!-- harness = "claude" -->
                IS_CLAUDE
                <!-- harness != "claude" -->
                NOT_CLAUDE
                <!-- platform contains "lin" -->
                PLATFORM_CONTAINS_LIN
                <!-- wsl = "hosted" -->
                WSL_HOSTED
                """;

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");

        assertEquals("ALWAYS\n\nHAS_HARNESS\n\nIS_CLAUDE\n\nPLATFORM_CONTAINS_LIN", rendered);
    }

    @Test
    void envAccessIsRefusedInSubstitutionsAndVerbatimInConditionals() {
        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("{{env(\"PATH\")}}", CONTEXT, () -> ""));
        assertTrue(ex.getMessage().contains("env"), ex.getMessage());

        String rendered = PreambleTemplateRenderer.render(
                "<!-- has(env(\"PATH\")) -->\nkept", CONTEXT, () -> "unused");

        assertEquals("<!-- has(env(\"PATH\")) -->\nkept", rendered);
    }

    @Test
    void ordinaryCommentsPassVerbatimWithoutEndingGatedBlock() {
        String template = """
                <!-- harness = "claude" -->
                CLAUDE
                <!-- a plain explanatory note -->
                STILL_CLAUDE
                <!-- harness = "goose" -->
                GOOSE
                """;

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");

        assertEquals("CLAUDE\n<!-- a plain explanatory note -->\nSTILL_CLAUDE", rendered);
    }

    @Test
    void wslHostedAndNativeSelectDifferentInlineBlocks() throws Exception {
        String template = AgentUtils.readResource("preamble.md");

        String hosted = PreambleTemplateRenderer.render(template,
                new PreambleTemplateRenderer.Context("claude", "windows_wsl", "hosted"), () -> "");
        String nativeWsl = PreambleTemplateRenderer.render(template,
                new PreambleTemplateRenderer.Context("claude", "windows_wsl", "native"), () -> "");

        assertTrue(hosted.contains("Default to native Windows tooling"));
        assertFalse(hosted.contains("You are a Linux binary"));
        assertTrue(nativeWsl.contains("You are a Linux binary"));
        assertFalse(nativeWsl.contains("Default to native Windows tooling"));
    }

    @Test
    void hintsSupplierSkippedWhenTemplateDoesNotReferenceIt() {
        String rendered = PreambleTemplateRenderer.render("plain text", CONTEXT, () -> {
            throw new IllegalStateException("probe must not run");
        });

        assertEquals("plain text", rendered);
    }

    @Test
    void malformedDirectiveCommentsPassVerbatim() {
        String rendered = PreambleTemplateRenderer.render(
                "text\n<!-- harness = -->\nmore", CONTEXT, () -> "");

        assertEquals("text\n<!-- harness = -->\nmore", rendered);
    }

    @Test
    void unknownVariableSurfacesError() {
        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("{{missing_var}}", CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("missing_var"), ex.getMessage());
        assertTrue(ex.getMessage().contains("line 1"), ex.getMessage());
    }

    @Test
    void unknownVariableInExcludedBranchStillSurfacesAtParseTime() {
        String template = "<!-- harness = \"goose\" -->\n{{missing_var}}";

        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render(template, CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("missing_var"), ex.getMessage());
        assertTrue(ex.getMessage().contains("line 2"), ex.getMessage());
    }

    @Test
    void unknownVariableBehindFalseConditionStillSurfacesAtParseTime() {
        String template = "<!-- harness = \"goose\" -->\n<!-- has(missing_var) -->\ncontent";

        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render(template, CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("missing_var"), ex.getMessage());
        assertTrue(ex.getMessage().contains("line 2"), ex.getMessage());
    }

    @Test
    void commentWithTrailingTextPassesVerbatimWithoutSwallowingFollowingLines() {
        String rendered = PreambleTemplateRenderer.render(
                "<!-- a note --> trailing text\nkept", CONTEXT, () -> "");

        assertEquals("<!-- a note --> trailing text\nkept", rendered);
    }

    @Test
    void directivesInsideFencesAreNotExecuted() {
        String template = "```\n<!-- harness = \"goose\" -->\n{{missing_var}}\n```\nkept";

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");

        assertEquals(template, rendered);
    }

    @Test
    void ordinaryMultiLineCommentPassesVerbatim() {
        String rendered = PreambleTemplateRenderer.render(
                "before\n<!-- multi\nline note -->\nafter", CONTEXT, () -> "");

        assertEquals("before\n<!-- multi\nline note -->\nafter", rendered);
    }

    @Test
    void unclosedCommentSurfacesErrorInsteadOfSwallowingTemplate() {
        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("before\n<!-- never closed\nafter", CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("Unclosed"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2"), ex.getMessage());
    }

    @Test
    void graphicsProbeRunsEagerlyWhenNameAppearsAnywhere() {
        AtomicInteger probes = new AtomicInteger();
        String template = "<!--\ngraphics_tool_availability is documented here\n-->\nplain\n"
                + "<!-- harness = \"goose\" -->\n{{graphics_tool_availability}}";

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> {
            probes.incrementAndGet();
            return RENDERER_LINE;
        });

        assertEquals("plain", rendered);
        assertEquals(1, probes.get());
    }

    @Test
    void graphicsProbeRunsOnceWhenReferencedTwice() {
        AtomicInteger probes = new AtomicInteger();
        String template = "<!-- has(graphics_tool_availability) -->\n"
                + "{{graphics_tool_availability}}\n{{graphics_tool_availability}}";

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> {
            probes.incrementAndGet();
            return RENDERER_LINE;
        });

        assertEquals(RENDERER_LINE + "\n" + RENDERER_LINE, rendered);
        assertEquals(1, probes.get());
    }

    @Test
    void graphicsProbeFailureDegradesToEmptyHints() {
        String template = "<!-- global -->\nplain\n"
                + "<!-- has(graphics_tool_availability) -->\n{{graphics_tool_availability}}";

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> {
            throw new IllegalStateException("probe unavailable");
        });

        assertEquals("plain", rendered);
    }

    @Test
    void leadingBomIsStrippedBeforeParsing() {
        String rendered = PreambleTemplateRenderer.render(
                "\uFEFF<!--\ndocumentation header\n-->\n<!-- global -->\nkept", CONTEXT, () -> "");

        assertEquals("kept", rendered);
    }

    @Test
    void blankTemplateRendersEmpty() {
        assertEquals("", PreambleTemplateRenderer.render("", CONTEXT, () -> RENDERER_LINE));
    }
}
