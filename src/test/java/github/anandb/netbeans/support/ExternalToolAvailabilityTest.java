package github.anandb.netbeans.support;

import java.util.List;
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

        assertEquals(new RendererStatus(false, false, false, false, false, false), status);
        String line = ExternalToolAvailability.formatPreambleLine(status);
        assertTrue(line.contains("installed: PNG/JPEG/GIF/BMP."));
        assertTrue(line.contains("Not installed:"));
        assertTrue(line.contains("SVG"));
        assertTrue(line.contains("WebP"));
        assertTrue(line.contains("Graphviz"));
        assertTrue(line.contains("gnuplot"));
        assertTrue(line.contains("LaTeX (latex+dvipng) or MathJax (tex2svg)"));
        assertFalse(line.contains(", MathJax (tex2svg)"),
                "missing clause must combine the math alternatives: " + line);
    }

    @Test
    void detectReportsAllTrueAndOmitsMissingClauseWhenAllPresent() {
        Set<String> present = Set.of(
                "rsvg-convert", "dwebp", "dot", "gnuplot", "latex", "dvipng", "tex2svg");
        RendererStatus status = ExternalToolAvailability.detect(
                name -> present.contains(name) ? "/usr/bin/" + name : null);

        assertEquals(new RendererStatus(true, true, true, true, true, true), status);
        String line = ExternalToolAvailability.formatPreambleLine(status);
        assertEquals("IDE inline renderers — installed: PNG/JPEG/GIF/BMP, SVG, WebP, Graphviz,"
                        + " gnuplot, LaTeX, MathJax.",
                line);
    }

    @Test
    void eitherMathRendererSatisfiesTheMathCapabilityWithoutReportingTheOtherMissing() {
        Set<String> latexOnly = Set.of(
                "rsvg-convert", "dwebp", "dot", "gnuplot", "latex", "dvipng");
        RendererStatus withLatex = ExternalToolAvailability.detect(
                name -> latexOnly.contains(name) ? "/usr/bin/" + name : null);
        String latexLine = ExternalToolAvailability.formatPreambleLine(withLatex);
        assertEquals("IDE inline renderers — installed: PNG/JPEG/GIF/BMP, SVG, WebP, Graphviz,"
                + " gnuplot, LaTeX.", latexLine);

        List<ExternalToolAvailability.ToolStatus> latexTools =
                ExternalToolAvailability.detectTools(
                        name -> latexOnly.contains(name) ? "/usr/bin/" + name : null);
        assertEquals(5, latexTools.size(), "missing MathJax must be hidden when LaTeX is present");
        assertTrue(latexTools.stream().noneMatch(t -> t.capability().equals("MathJax")));

        Set<String> mathjaxOnly = Set.of("rsvg-convert", "tex2svg");
        RendererStatus withMathJax = ExternalToolAvailability.detect(
                name -> mathjaxOnly.contains(name) ? "/usr/bin/" + name : null);
        String mathJaxLine = ExternalToolAvailability.formatPreambleLine(withMathJax);
        assertTrue(mathJaxLine.contains("installed: PNG/JPEG/GIF/BMP, SVG, MathJax."), mathJaxLine);
        assertFalse(mathJaxLine.contains("LaTeX"), mathJaxLine);

        List<ExternalToolAvailability.ToolStatus> mathJaxTools =
                ExternalToolAvailability.detectTools(
                        name -> mathjaxOnly.contains(name) ? "/usr/bin/" + name : null);
        assertEquals(5, mathJaxTools.size(), "missing LaTeX must be hidden when MathJax is present");
        assertTrue(mathJaxTools.stream().noneMatch(t -> t.capability().equals("LaTeX")));
        assertTrue(mathJaxTools.contains(
                new ExternalToolAvailability.ToolStatus("MathJax", "tex2svg", true)));
    }

    @Test
    void mathJaxNeedsAnSvgRasterizer() {
        Map<String, String> tools = Map.of("tex2svg", "/usr/bin/tex2svg");

        RendererStatus status = ExternalToolAvailability.detect(name -> tools.get(name));

        assertFalse(status.mathjax(), "tex2svg without an SVG rasterizer cannot render");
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
    void detectToolsReportsEachCapabilityWithItsFoundOrMissingTool() {
        Map<String, String> tools = Map.of(
                "rsvg-convert", "/usr/bin/rsvg-convert",
                "dwebp", "/usr/bin/dwebp",
                "neato", "/usr/bin/neato",
                "gnuplot", "/usr/bin/gnuplot",
                "latex", "/usr/bin/latex",
                "dvipng", "/usr/bin/dvipng");
        List<ExternalToolAvailability.ToolStatus> statuses = ExternalToolAvailability.detectTools(
                name -> tools.get(name));

        assertEquals(5, statuses.size(), "missing MathJax is hidden while LaTeX is available");
        assertEquals(new ExternalToolAvailability.ToolStatus("SVG", "rsvg-convert", true), statuses.get(0));
        assertEquals(new ExternalToolAvailability.ToolStatus("WebP", "dwebp", true), statuses.get(1));
        assertEquals(new ExternalToolAvailability.ToolStatus("Graphviz", "neato", true), statuses.get(2));
        assertEquals(new ExternalToolAvailability.ToolStatus("gnuplot", "gnuplot", true), statuses.get(3));
        assertEquals("SVG (rsvg-convert)", statuses.get(0).displayText());
        assertEquals(new ExternalToolAvailability.ToolStatus("LaTeX", "latex + dvipng", true),
                statuses.get(4));
        assertEquals("LaTeX (latex + dvipng)", statuses.get(4).displayText());
    }

    @Test
    void detectToolsNamesMissingToolChains() {
        List<ExternalToolAvailability.ToolStatus> statuses =
                ExternalToolAvailability.detectTools(name -> null);

        assertEquals(6, statuses.size());
        assertEquals(new ExternalToolAvailability.ToolStatus("SVG",
                "rsvg-convert / inkscape / ImageMagick", false), statuses.get(0));
        assertEquals(new ExternalToolAvailability.ToolStatus("WebP",
                "dwebp / ImageMagick", false), statuses.get(1));
        assertEquals(new ExternalToolAvailability.ToolStatus("MathJax",
                "tex2svg + SVG rasterizer", false), statuses.get(5));
        assertEquals("WebP (dwebp / ImageMagick)", statuses.get(1).displayText());
        assertTrue(statuses.stream().noneMatch(ExternalToolAvailability.ToolStatus::found));
    }

    @Test
    void detectToolsShowsMathJaxInsteadOfLatexWhenOnlyMathJaxIsPresent() {
        Map<String, String> tools = Map.of(
                "tex2svg", "/usr/bin/tex2svg",
                "inkscape", "/usr/bin/inkscape");

        List<ExternalToolAvailability.ToolStatus> statuses =
                ExternalToolAvailability.detectTools(name -> tools.get(name));

        assertEquals(5, statuses.size());
        assertEquals(new ExternalToolAvailability.ToolStatus("SVG", "inkscape", true), statuses.get(0));
        assertTrue(statuses.stream().noneMatch(t -> t.capability().equals("LaTeX")));
        assertEquals(new ExternalToolAvailability.ToolStatus("MathJax", "tex2svg", true), statuses.get(4));
        assertEquals("MathJax (tex2svg)", statuses.get(4).displayText());
    }

    @Test
    void defaultTemplateIsFullyInlinedWithConditionalSections() {
        String template = PluginSettings.getDefaultPreamble();

        assertTrue(template.contains("# Critical Rules"));
        assertTrue(template.contains("{{#harness_claude}}"));
        assertTrue(template.contains("Images:"));
        assertTrue(template.contains("# IDE Assistant Guidelines"));
        assertTrue(template.contains("{{#wsl_hosted}}"));
        assertTrue(template.contains("graphics_tool_availability"));
    }
}
