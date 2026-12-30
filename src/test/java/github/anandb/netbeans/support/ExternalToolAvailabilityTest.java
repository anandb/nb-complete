package github.anandb.netbeans.support;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.ExternalToolAvailability.RendererStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalToolAvailabilityTest {

    @Test
    void detectReportsAllFalseWhenNoOptionalToolsExist() {
        RendererStatus status = ExternalToolAvailability.detect(name -> null);

        assertEquals(new RendererStatus(false, false, false, false, false), status);
        String line = ExternalToolAvailability.formatPreambleLine(status);
        assertTrue(line.contains("installed: PNG/JPEG/GIF/BMP."));
        assertTrue(line.contains("Not installed:"));
        assertTrue(line.contains("SVG"));
        assertTrue(line.contains("WebP"));
        assertTrue(line.contains("Graphviz"));
        assertTrue(line.contains("gnuplot"));
        assertTrue(line.contains("LaTeX"));
    }

    @Test
    void detectReportsAllTrueAndOmitsMissingClauseWhenAllPresent() {
        Set<String> present = Set.of("rsvg-convert", "dwebp", "dot", "gnuplot", "latex", "dvipng");
        RendererStatus status = ExternalToolAvailability.detect(
                name -> present.contains(name) ? "/usr/bin/" + name : null);

        assertEquals(new RendererStatus(true, true, true, true, true), status);
        String line = ExternalToolAvailability.formatPreambleLine(status);
        assertEquals("IDE inline renderers — installed: PNG/JPEG/GIF/BMP, SVG, WebP, Graphviz, gnuplot, LaTeX.",
                line);
    }

    @Test
    void detectHandlesFallbackChainsAndRequiresBothLatexBinaries() {
        AtomicInteger magickLookups = new AtomicInteger();
        Map<String, String> tools = Map.of(
                "magick", "/usr/bin/magick",
                "neato", "/usr/bin/neato",
                "latex", "/usr/bin/latex");

        RendererStatus status = ExternalToolAvailability.detect(name -> {
            if ("magick".equals(name)) {
                magickLookups.incrementAndGet();
            }
            return tools.get(name);
        });

        assertTrue(status.svg(), "ImageMagick covers SVG");
        assertTrue(status.webp(), "ImageMagick covers WebP");
        assertTrue(status.graphviz(), "any Graphviz engine satisfies Graphviz");
        assertFalse(status.gnuplot());
        assertFalse(status.latex(), "latex without dvipng must not count as available");
        assertEquals(1, magickLookups.get(), "shared binary lookup should be cached within one detect() call");
    }

    @Test
    void defaultTemplateIsFullyInlinedWithConditionalSections() {
        String template = PluginSettings.getDefaultPreamble();

        assertTrue(template.contains("# Critical Rules"));
        assertTrue(template.contains("harness = \"claude\""));
        assertTrue(template.contains("Images:"));
        assertTrue(template.contains("## Technical Documentation Prompt"));
        assertTrue(template.contains("# AI Agent Workflow"));
        assertTrue(template.contains("wsl = \"hosted\""));
        assertTrue(template.contains("graphics_tool_availability"));
    }
}
