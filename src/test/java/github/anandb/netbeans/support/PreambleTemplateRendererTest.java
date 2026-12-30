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
        assertFalse(rendered.contains("{{"));
        assertFalse(rendered.contains("harness_claude"));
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
        assertTrue(template.contains("platform - windows_wsl, windows, mac or linux"));
        assertTrue(template.contains("wsl - \"hosted\" when"));
        assertTrue(template.contains("graphics_tool_availability - detected IDE inline renderer"));

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");
        assertFalse(rendered.contains("Variables available"));
        assertFalse(rendered.contains("windows_wsl, windows, mac or linux"));
    }

    @Test
    void conditionalFormsEvaluateAgainstVariables() {
        String template = """
                ALWAYS
                {{#harness}}
                HAS_HARNESS
                {{/harness}}
                {{#graphics_tool_availability}}
                HAS_HINTS
                {{/graphics_tool_availability}}
                {{#harness_claude}}
                IS_CLAUDE
                {{/harness_claude}}
                {{^harness_claude}}
                NOT_CLAUDE
                {{/harness_claude}}
                {{#platform_linux}}
                PLATFORM_LINUX
                {{/platform_linux}}
                {{#wsl_hosted}}
                WSL_HOSTED
                {{/wsl_hosted}}
                """;

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");

        assertEquals("ALWAYS\nHAS_HARNESS\nIS_CLAUDE\nPLATFORM_LINUX", rendered);
    }

    @Test
    void envAccessIsRefusedInSubstitutionsAndSections() {
        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("{{env}}", CONTEXT, () -> ""));
        assertTrue(ex.getMessage().contains("env"), ex.getMessage());

        PreambleTemplateException sectionEx = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("{{#env}}\nkept\n{{/env}}", CONTEXT, () -> "unused"));
        assertTrue(sectionEx.getMessage().contains("env"), sectionEx.getMessage());
    }

    @Test
    void commentsAreStrippedWithoutEndingGatedBlock() {
        String template = """
                {{#harness_claude}}
                CLAUDE
                {{! a plain explanatory note }}
                STILL_CLAUDE
                {{/harness_claude}}
                {{#harness_goose}}
                GOOSE
                {{/harness_goose}}
                """;

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> "");

        assertEquals("CLAUDE\nSTILL_CLAUDE", rendered);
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
    void unclosedSectionSurfacesErrorInsteadOfSwallowingTemplate() {
        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("{{#harness_claude}}\nnever closed", CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("harness_claude") || ex.getMessage().contains("section"),
                ex.getMessage());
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
        String template = "{{#harness_goose}}\n{{missing_var}}\n{{/harness_goose}}";

        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render(template, CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("missing_var"), ex.getMessage());
        assertTrue(ex.getMessage().contains("line 2"), ex.getMessage());
    }

    @Test
    void unknownVariableBehindFalseConditionStillSurfacesAtParseTime() {
        String template = "{{#harness_goose}}\n{{#missing_var}}\ncontent\n{{/missing_var}}\n{{/harness_goose}}";

        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render(template, CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("missing_var"), ex.getMessage());
        assertTrue(ex.getMessage().contains("line 2"), ex.getMessage());
    }

    @Test
    void inlineSectionRendersInline() {
        String rendered = PreambleTemplateRenderer.render(
                "{{#harness_claude}}CLAUDE{{/harness_claude}}", CONTEXT, () -> "");

        assertEquals("CLAUDE", rendered);
    }

    @Test
    void partialsAreRefused() {
        PreambleTemplateException ex = assertThrows(PreambleTemplateException.class,
                () -> PreambleTemplateRenderer.render("{{>somefile}}", CONTEXT, () -> ""));

        assertTrue(ex.getMessage().contains("Partials"), ex.getMessage());
    }

    @Test
    void multiLineCommentIsStripped() {
        String rendered = PreambleTemplateRenderer.render(
                "before\n{{! multi\nline note }}\nafter", CONTEXT, () -> "");

        assertEquals("before\nafter", rendered);
    }

    @Test
    void graphicsProbeRunsEagerlyWhenNameAppearsAnywhere() {
        AtomicInteger probes = new AtomicInteger();
        String template = "{{! graphics_tool_availability is documented here }}\nplain\n"
                + "{{#harness_goose}}\n{{graphics_tool_availability}}\n{{/harness_goose}}";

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
        String template = "{{#graphics_tool_availability}}\n"
                + "{{graphics_tool_availability}}\n{{/graphics_tool_availability}}\n{{graphics_tool_availability}}";

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> {
            probes.incrementAndGet();
            return RENDERER_LINE;
        });

        assertEquals(RENDERER_LINE + "\n" + RENDERER_LINE, rendered);
        assertEquals(1, probes.get());
    }

    @Test
    void graphicsProbeFailureDegradesToEmptyHints() {
        String template = "plain\n{{#graphics_tool_availability}}\n"
                + "{{graphics_tool_availability}}\n{{/graphics_tool_availability}}";

        String rendered = PreambleTemplateRenderer.render(template, CONTEXT, () -> {
            throw new IllegalStateException("probe unavailable");
        });

        assertEquals("plain", rendered);
    }

    @Test
    void valuesRenderUnescaped() {
        String rendered = PreambleTemplateRenderer.render(
                "{{graphics_tool_availability}}", CONTEXT, () -> "a <b> & c");

        assertEquals("a <b> & c", rendered);
    }

    @Test
    void crlfTemplateRendersLikeLfTemplate() {
        String rendered = PreambleTemplateRenderer.render(
                "{{#harness_claude}}\r\nCLAUDE\r\n{{/harness_claude}}", CONTEXT, () -> "");

        assertEquals("CLAUDE", rendered);
    }

    @Test
    void leadingBomIsStrippedBeforeParsing() {
        String rendered = PreambleTemplateRenderer.render(
                "\uFEFF{{! documentation header }}\nkept", CONTEXT, () -> "");

        assertEquals("kept", rendered);
    }

    @Test
    void blankTemplateRendersEmpty() {
        assertEquals("", PreambleTemplateRenderer.render("", CONTEXT, () -> RENDERER_LINE));
    }
}
