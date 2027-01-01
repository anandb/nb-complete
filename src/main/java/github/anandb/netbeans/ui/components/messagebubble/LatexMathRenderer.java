package github.anandb.netbeans.ui.components.messagebubble;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.openide.util.RequestProcessor;

import net.openhft.hashing.LongHashFunction;

import github.anandb.netbeans.support.BinaryResolver;
import github.anandb.netbeans.support.ExternalToolAvailability;
import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TempImageDir;

/**
 * Renders {@code $...$} and {@code $$...$$} formulas to PNG files with the user's
 * {@code latex} + {@code dvipng}, falling back to MathJax's {@code tex2svg} plus an SVG
 * rasterizer (all resolved through {@link BinaryResolver}), and returns the
 * markdown replaced by an inline {@code <img>}, so a formula sits inside its paragraph instead
 * of on a row of its own. Without the tools, or while a formula is still rendering, the caller
 * keeps the literal LaTeX text. Rendering and conversion run on a dedicated processor; only a
 * formula's cached file is read there, never on the EDT.
 */
final class LatexMathRenderer {

    private static final Logger LOG = Logger.from(LatexMathRenderer.class);
    private static final RequestProcessor RENDER_RP = new RequestProcessor("beanbot-chat-math", 2, true);

    /** One latex or dvipng invocation; a runaway formula is killed. */
    private static final long TIMEOUT_SECONDS = 5;

    /** Document point size; the dvipng dpi is scaled from the chat font size on top of it. */
    private static final int DOCUMENT_POINTS = 12;

    /** Page border in points; dvipng's tight crop handles the rest. */
    private static final int BORDER_POINTS = 4;

    /** Formulas render slightly larger than the chat text so sub/superscripts stay legible. */
    private static final float FONT_FACTOR = 1.1f;

    /** Bumped when the source template or cache layout changes. */
    private static final String CACHE_VERSION = "3";

    /** MathJax x-height (ex) as a fraction of the em size, matching TeX's Computer Modern. */
    private static final float MATHJAX_EX_RATIO = 0.43f;

    /** Root ex lengths such as {@code width="10.1ex"} and {@code vertical-align: -0.5ex}. */
    private static final Pattern EX_LENGTH = Pattern.compile(
            "([+-]?[0-9]+(?:\\.[0-9]+)?)ex\\b");

    /** Maximum cached rendered and failed formula entries retained in memory. */
    static final int MAX_CACHE_ENTRIES = 512;

    private static final LongHashFunction HASHER = LongHashFunction.xx();
    private static volatile Boolean available;

    /** Images rendered this session, by cache name -> on-disk PNG path; read on the EDT, written on the worker. */
    private static final Cache<String, Path> READY = Caffeine.newBuilder()
            .maximumSize(MAX_CACHE_ENTRIES)
            .build();
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    /** Weak waiter references so in-flight renders never pin detached MessageBubble trees. */
    private static final Map<String, List<WeakReference<Runnable>>> WAITERS = new ConcurrentHashMap<>();

    /** Formulas TeX rejected; retrying them on every repaint would spawn processes forever. */
    private static final Cache<String, Boolean> FAILED = Caffeine.newBuilder()
            .maximumSize(MAX_CACHE_ENTRIES)
            .build();

    private LatexMathRenderer() {}

    /**
     * True when LaTeX ({@code latex} + {@code dvipng}) or its MathJax fallback ({@code tex2svg}
     * plus an SVG rasterizer) is on PATH; cached for the session.
     */
    static boolean isAvailable() {
        Boolean cached = available;
        if (cached == null) {
            cached = selectRenderer() != null;
            available = cached;
        }
        return cached;
    }

    private enum Renderer { LATEX, MATHJAX }

    /** LaTeX wins when both are installed; MathJax is the fallback. */
    private static Renderer selectRenderer() {
        if (isLatexAvailable()) {
            return Renderer.LATEX;
        }
        return isMathJaxAvailable() ? Renderer.MATHJAX : null;
    }

    private static boolean isLatexAvailable() {
        return BinaryResolver.findToolOnPath("latex") != null
                && BinaryResolver.findToolOnPath("dvipng") != null;
    }

    private static boolean isMathJaxAvailable() {
        if (BinaryResolver.findToolOnPath(ExternalToolAvailability.MATHJAX_TOOL) == null) {
            return false;
        }
        for (String tool : ExternalToolAvailability.SVG_TOOLS) {
            if (BinaryResolver.findToolOnPath(tool) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * The markdown for one formula: an inline image when it is rendered, otherwise the literal
     * LaTeX. A missing image is rendered on the worker and {@code onReady} runs on the EDT when
     * it appears; a rejected formula is never retried.
     */
    static String markup(String latex, boolean display, int fontSize, Color color, Runnable onReady) {
        if (latex == null || latex.isBlank() || color == null || !isAvailable()) {
            return literal(latex, display);
        }
        String name = cacheName(latex, display, fontSize, color);
        Path readyFile = READY.getIfPresent(name);
        if (readyFile != null) {
            return image(readyFile, display);
        }
        if (FAILED.getIfPresent(name) == null) {
            if (onReady != null) {
                registerWaiter(name, onReady);
            }
            if (IN_FLIGHT.add(name)) {
                Path targetDir = TempImageDir.path();
                RENDER_RP.post(() -> render(name, latex, display, fontSize, color, targetDir));
            }
        }
        return literal(latex, display);
    }

    private static void registerWaiter(String name, Runnable onReady) {
        WAITERS.compute(name, (key, existing) -> {
            List<WeakReference<Runnable>> list = existing != null ? existing : new ArrayList<>(2);
            list.removeIf(ref -> {
                Runnable r = ref.get();
                return r == null || r == onReady;
            });
            list.add(new WeakReference<>(onReady));
            return list;
        });
    }

    private static void render(String name, String latex, boolean display, int fontSize,
                               Color color, Path targetDir) {
        long start = System.nanoTime();
        LOG.info("LaTeX: render start {0}", name);
        boolean ok = false;
        try {
            Path target = targetDir.resolve(name);
            BufferedImage image = renderImage(latex, display, fontSize, color, target);
            if (image != null) {
                READY.put(name, target);
                ok = true;
            }
        } catch (RuntimeException e) {
            LOG.warn("Couldn't render LaTeX: {0}", e.getMessage());
        } finally {
            IN_FLIGHT.remove(name);
            if (ok) {
                List<WeakReference<Runnable>> waiters = WAITERS.remove(name);
                int liveCount = 0;
                if (waiters != null) {
                    for (WeakReference<Runnable> ref : waiters) {
                        Runnable waiter = ref.get();
                        if (waiter != null) {
                            liveCount++;
                            SwingUtilities.invokeLater(waiter);
                        }
                    }
                }
                LOG.info("LaTeX: render ready {0} in {1} ms ({2} waiters)",
                        name, elapsedMs(start), liveCount);
            } else {
                LOG.warn("LaTeX: render failed {0} in {1} ms", name, elapsedMs(start));
                FAILED.put(name, Boolean.TRUE);
                WAITERS.remove(name);
            }
        }
    }

    /** Test seam: inserts a ready entry directly without spawning TeX. */
    static void putReadyForTest(String name, Path path) {
        READY.put(name, path);
    }

    /** Test seam: clears in-memory ready/failed caches and returns clean state. */
    static void clearCachesForTest() {
        READY.invalidateAll();
        READY.cleanUp();
        FAILED.invalidateAll();
        FAILED.cleanUp();
        WAITERS.clear();
        IN_FLIGHT.clear();
    }

    /** Test seam: current number of ready cache entries after maintenance. */
    static long readyCacheSizeForTest() {
        READY.cleanUp();
        return READY.estimatedSize();
    }

    /** Test seam: overrides tool availability (null restores PATH probe). */
    static void setAvailableForTest(Boolean value) {
        available = value;
    }

    private static String literal(String latex, boolean display) {
        String content = latex == null ? "" : latex;
        return display ? "$$" + content + "$$" : "$" + content + "$";
    }

    private static String image(Path file, boolean display) {
        String tag = "<img src='" + file.toUri() + "' align='middle'>";
        return display ? "<p align='center'>" + tag + "</p>" : tag;
    }

    /**
     * Renders the formula with {@code latex} + {@code dvipng}, or returns null when a tool is
     * missing, TeX rejects the input or the conversion fails. Runs off the EDT.
     */
    static BufferedImage renderImage(String latex, boolean display, int fontSize, Color color) {
        if (latex == null || latex.isBlank() || color == null) {
            return null;
        }
        Path cached = TempImageDir.path().resolve(cacheName(latex, display, fontSize, color));
        return renderImage(latex, display, fontSize, color, cached);
    }

    private static BufferedImage renderImage(String latex, boolean display, int fontSize,
                                             Color color, Path cached) {
        if (latex == null || latex.isBlank() || color == null) {
            return null;
        }
        try {
            if (Files.isRegularFile(cached)) {
                BufferedImage image = ImageIO.read(cached.toFile());
                if (image != null) {
                    LOG.info("LaTeX: cache hit {0} ({1} bytes)", cached,
                            Files.size(cached));
                    return image;
                }
                LOG.warn("LaTeX: cache file {0} could not be decoded; rendering again", cached);
            } else {
                LOG.info("LaTeX: cache miss {0}", cached);
            }
            return compile(latex, display, fontSize, color, cached);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Couldn't render LaTeX: {0}", e.getMessage());
            return null;
        }
    }

    private static BufferedImage compile(String latex, boolean display, int fontSize,
                                         Color color, Path cached) throws IOException {
        Renderer renderer = selectRenderer();
        if (renderer == null) {
            return null;
        }
        Path imageDir = cached.getParent() != null ? cached.getParent() : TempImageDir.path();
        Files.createDirectories(imageDir);
        Path dir = Files.createTempDirectory(imageDir, "beanbot-math-");
        try {
            Path rendered = renderer == Renderer.LATEX
                    ? compileLatex(latex, display, fontSize, color, dir)
                    : compileMathJax(latex, display, fontSize, color, dir);
            BufferedImage image = rendered != null && Files.isRegularFile(rendered)
                    ? ImageIO.read(rendered.toFile()) : null;
            if (image != null) {
                Files.copy(rendered, cached, StandardCopyOption.REPLACE_EXISTING);
                LOG.info("LaTeX: cached {0} ({1} bytes)", cached, Files.size(cached));
            }
            return image;
        } finally {
            deleteTree(dir);
        }
    }

    /** Compiles the formula with {@code latex} and {@code dvipng} into {@code dir/eq.png}. */
    private static Path compileLatex(String latex, boolean display, int fontSize,
                                     Color color, Path dir) throws IOException {
        String latexTool = BinaryResolver.findToolOnPath("latex");
        String dvipng = BinaryResolver.findToolOnPath("dvipng");
        if (latexTool == null || dvipng == null) {
            return null;
        }
        Files.writeString(dir.resolve("eq.tex"), document(latex, display), StandardCharsets.UTF_8);
        if (!run(dir, List.of(latexTool, "-interaction=nonstopmode", "-halt-on-error",
                "-no-shell-escape", "eq.tex"))) {
            return null;
        }
        if (!run(dir, List.of(dvipng, "-T", "tight", "-D", Integer.toString(dpi(fontSize, display)),
                "-bg", "Transparent", "-fg", colorSpec(color), "-o", "eq.png", "eq.dvi"))) {
            return null;
        }
        return dir.resolve("eq.png");
    }

    /**
     * Renders the formula with MathJax's {@code tex2svg} CLI, recolors and scales its SVG, and
     * rasterizes it with the detected SVG converter into {@code dir/eq.png}.
     */
    private static Path compileMathJax(String latex, boolean display, int fontSize,
                                       Color color, Path dir) throws IOException {
        String tex2svg = BinaryResolver.findToolOnPath(ExternalToolAvailability.MATHJAX_TOOL);
        if (tex2svg == null) {
            return null;
        }
        int exPx = mathJaxEx(fontSize, display);
        Path svgFile = dir.resolve("eq.svg");
        List<String> command = new ArrayList<>(List.of(
                tex2svg, "--no-speech", "--ex", Integer.toString(exPx)));
        if (!display) {
            command.add("--inline");
        }
        // A leading space keeps a formula that starts with '-' from looking like a CLI option.
        command.add(" " + latex);
        if (!runCapture(dir, command, svgFile)) {
            return null;
        }
        String svg;
        try {
            svg = Files.readString(svgFile, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
        if (svg.isBlank()) {
            return null;
        }
        byte[] prepared = prepareMathJaxSvg(svg, color, exPx).getBytes(StandardCharsets.UTF_8);
        Dimension size = ExternalRasterizer.svgSize(prepared);
        if (size == null) {
            return null;
        }
        BufferedImage image = ExternalRasterizer.rasterize(
                "image/svg+xml", prepared, size.width, size.height);
        if (image == null) {
            return null;
        }
        Path rendered = dir.resolve("eq.png");
        if (!ImageIO.write(image, "png", rendered.toFile())) {
            return null;
        }
        return rendered;
    }

    /** Replaces MathJax's {@code currentColor} with the theme color and its ex lengths with pixels. */
    static String prepareMathJaxSvg(String svg, Color color, int exPx) {
        String hex = String.format(Locale.ROOT, "#%06x", color.getRGB() & 0xFFFFFF);
        String colored = svg.replace("currentColor", hex);
        Matcher matcher = EX_LENGTH.matcher(colored);
        StringBuilder sb = new StringBuilder(colored.length());
        while (matcher.find()) {
            double px = Double.parseDouble(matcher.group(1)) * exPx;
            matcher.appendReplacement(sb, String.format(Locale.ROOT, "%.3fpx", px));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** Ex size in pixels that makes the rendered glyphs match the chat font size. */
    static int mathJaxEx(int fontSize, boolean display) {
        float factor = display ? FONT_FACTOR : 1.0f;
        return Math.max(3, Math.round(fontSize * factor * MATHJAX_EX_RATIO));
    }

    /**
     * The standalone-less TeX document: {@code article} is in every distribution, and
     * {@code -T tight} crops the page to the formula. Content goes in verbatim between math
     * delimiters; shell escape stays off and absolute/dotfile inputs are refused.
     * Inline math stays in text style so it sits at body size; display math uses the
     * display style.
     */
    static String document(String latex, boolean display) {
        String body = display
                ? "\\[" + latex + "\\]"
                : "$" + latex + "$";
        return "\\documentclass[border=" + BORDER_POINTS + "pt]{article}\n"
                + "\\usepackage{amsmath,amssymb}\n"
                + "\\pagestyle{empty}\n"
                + "\\begin{document}\n"
                + "\\noindent" + body + "\n"
                + "\\end{document}\n";
    }

    /**
     * Display math keeps the slight upscale so stacked structure stays legible; inline math
     * renders at body size so it sits inside its line instead of towering over the text.
     * Inline callers must pass {@code display = false} — no one-argument convenience
     * overload is kept, so the rendering mode is always explicit at the call site.
     */
    static int dpi(int fontSize, boolean display) {
        float factor = display ? FONT_FACTOR : 1.0f;
        float pixels = fontSize * 96f / DOCUMENT_POINTS * factor;
        return Math.max(72, Math.round(pixels));
    }

    /** dvipng color syntax: {@code rgb r g b} with components in 0..1. */
    private static String colorSpec(Color color) {
        return String.format(Locale.ROOT, "rgb %.3f %.3f %.3f",
                color.getRed() / 255f, color.getGreen() / 255f, color.getBlue() / 255f);
    }

    /** Cache name keyed by formula, style, size, colour, display mode and template version;
     *  CACHE_VERSION must be bumped whenever the inline/display rendering changes. */
    static String cacheName(String latex, boolean display, int fontSize, Color color) {
        String key = CACHE_VERSION + '\0' + display + '\0' + fontSize + '\0'
                + color.getRGB() + '\0' + latex;
        return "beanbot-math-" + Long.toHexString(
                HASHER.hashBytes(key.getBytes(StandardCharsets.UTF_8))) + ".png";
    }

    /** Runs one tool in {@code dir}; false when it is missing, times out or exits non-zero. */
    private static boolean run(Path dir, List<String> command) {
        return run(dir, command, null);
    }

    /**
     * Runs one tool in {@code dir}, capturing stdout into {@code stdoutFile} when given;
     * false when it is missing, times out or exits non-zero.
     */
    private static boolean run(Path dir, List<String> command, Path stdoutFile) {
        Process process = null;
        long start = System.nanoTime();
        LOG.info("LaTeX: starting {0}", command.get(0));
        try {
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(dir.toFile());
            if (stdoutFile != null) {
                builder.redirectOutput(stdoutFile.toFile());
                builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            } else {
                builder.redirectErrorStream(true);
                builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            }
            // Confine TeX to the temp dir: no absolute input paths, no output outside it.
            builder.environment().put("openout_any", "p");
            builder.environment().put("openin_any", "p");
            process = builder.start();
            boolean finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            int exit = finished ? process.exitValue() : -1;
            LOG.info("LaTeX: {0} finished, exit={1} in {2} ms", command.get(0), exit,
                    elapsedMs(start));
            return finished && exit == 0;
        } catch (IOException e) {
            LOG.warn("LaTeX: {0} could not start after {1} ms: {2}", command.get(0),
                    elapsedMs(start), e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("LaTeX: {0} interrupted after {1} ms", command.get(0), elapsedMs(start));
            return false;
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    private static boolean runCapture(Path dir, List<String> command, Path stdoutFile) {
        return run(dir, command, stdoutFile);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    LOG.fine("Couldn't delete LaTeX temp file {0}: {1}", path, e.getMessage());
                }
            });
        } catch (IOException e) {
            LOG.fine("Couldn't delete LaTeX temp dir {0}: {1}", dir, e.getMessage());
        }
    }
}
