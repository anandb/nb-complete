package github.anandb.netbeans.ui.components.messagebubble;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;

import github.anandb.netbeans.ui.common.UIUtils;

import net.openhft.hashing.LongHashFunction;

import org.openide.util.NbBundle;
import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Logger;
import github.anandb.netbeans.support.TempImageDir;
import github.anandb.netbeans.ui.UIBundle;

/**
 * One inline {@code ![image](data:image/...;base64,...)} segment of an assistant bubble.
 * Decoding and scaling run on a dedicated processor, never on the EDT and never on the
 * common pool. An oversized or undecodable payload (SVG, WebP, corrupt data) degrades to
 * a text placeholder instead of leaving an empty gap.
 */
final class EmbeddedImagePane extends JPanel {

    private static final long serialVersionUID = 1L;
    private static final Logger LOG = Logger.from(EmbeddedImagePane.class);
    private static final RequestProcessor DECODE_RP = new RequestProcessor("beanbot-chat-image", 2, true);

    /** XXHash64, the same hasher {@code MessageIdGenerator} uses, names the browser temp file. */
    private static final LongHashFunction HASHER = LongHashFunction.xx();

    /** Decoded bytes accepted for one payload. */
    private static final int MAX_DECODED_BYTES = 10 * 1024 * 1024;

    /** Base64 characters accepted before decoding (~10 MB decoded). */
    private static final int MAX_BASE64_CHARS = 14 * 1024 * 1024;

    /** Pixel count beyond which a payload is refused instead of decoded into memory. */
    private static final long MAX_PIXELS = 40_000_000L;

    /** An SVG smaller than this on both sides is enlarged until its shorter side reaches it. */
    static final int MIN_SVG_SIDE = 256;

    private String mimeType;
    private final String data;

    /** Local {@code file:} URI for a file reference; null for a data URL. */
    private final String fileUri;
    private final JLabel label = new JLabel();
    private final JMenuItem openInBrowserItem = UIUtils.createMenuItem("LBL_OpenImageInBrowser", null);
    private final JCheckBoxMenuItem fitWidthItem = new JCheckBoxMenuItem(
            NbBundle.getMessage(UIBundle.class, "LBL_FitImageWidth"));

    /** Decoded raster at full size; display fitting copies it smaller. */
    private BufferedImage source;

    /** True while Fit Width is toggled on: the longer side becomes the bubble width. */
    private boolean fitWidth;

    /** Content width of the icon currently shown, or -1 before the first fit. */
    private int fittedWidth = -1;

    /** SVG/WebP payload waiting for the first layout, so conversion uses the real width. */
    private byte[] externalBytes;

    /** True once an external conversion has been started; results are not retried. */
    private boolean externalQueued;

    /** Incremented on each external rasterization request so stale completions are ignored. */
    private int rasterGeneration;

    /** When this pane was created, so the log can report the time-to-image. */
    private final long createdNanos = System.nanoTime();

    EmbeddedImagePane(String mimeType, String data) {
        this(mimeType, data, null);
    }

    /** An image referenced by a local {@code file:} URI; the file is read on decode. */
    EmbeddedImagePane(String fileUri) {
        this(null, null, Objects.requireNonNull(fileUri));
    }

    private EmbeddedImagePane(String mimeType, String data, String fileUri) {
        this.mimeType = mimeType;
        this.data = data;
        this.fileUri = fileUri;
        setLayout(new BorderLayout());
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setBorder(new EmptyBorder(4, 12, 4, 12));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setForeground(placeholderColor());
        add(label, BorderLayout.CENTER);

        openInBrowserItem.setEnabled(false);
        openInBrowserItem.addActionListener(e -> {
            long delay = e.getWhen() > 0 ? System.currentTimeMillis() - e.getWhen() : -1;
            LOG.info("Image: open in browser action (event delay {0} ms)", delay);
            openInBrowser();
        });
        fitWidthItem.setEnabled(false);
        fitWidthItem.addActionListener(e -> {
            fitWidth = fitWidthItem.isSelected();
            LOG.info("Image: fit width {0} for {1}", fitWidth ? "on" : "off", describe());
            fittedWidth = -1;
            int width = availableWidth();
            if (externalBytes != null && ExternalRasterizer.isSvg(mimeType)) {
                externalQueued = false; // rasterize the vector again at the target size
                rasterizePendingExternal(width);
            } else {
                fitTo(width);
                revalidate();
                repaintContainer();
            }
        });
        JPopupMenu menu = new JPopupMenu();
        menu.add(fitWidthItem);
        menu.add(openInBrowserItem);
        label.setComponentPopupMenu(menu);
        setComponentPopupMenu(menu);

        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                int width = availableWidth();
                rasterizePendingExternal(width);
                fitTo(width);
            }
        });

        if (data != null && data.length() > MAX_BASE64_CHARS) {
            showFallback("payload too large");
            return;
        }
        label.setText("[Image]");
        DECODE_RP.post(this::decode);
    }

    /** True when this segment already shows exactly this data URL payload. */
    boolean matches(String mimeType, String data) {
        return fileUri == null && data != null && this.data != null
                && Objects.equals(this.mimeType, mimeType) && this.data.length() == data.length()
                && this.data.hashCode() == data.hashCode();
    }

    /** True when this segment already shows exactly this {@code file:} URI. */
    boolean matchesFile(String fileUri) {
        return this.fileUri != null && this.fileUri.equals(fileUri);
    }

    /** True when a raster is decoded and displayed. */
    boolean hasImage() {
        return source != null;
    }

    private void decode() {
        LOG.info("Image: decode start {0}", describe());
        BufferedImage image = null;
        String failure = null;
        try {
            byte[] bytes = readPayload();
            if (bytes == null) {
                failure = fileUri != null ? "unreadable file" : "invalid payload";
            } else if (bytes.length == 0 || bytes.length > MAX_DECODED_BYTES) {
                failure = "payload too large";
            } else {
                image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image == null && ExternalRasterizer.supports(mimeType)) {
                    byte[] payload = bytes;
                    LOG.info("Image: external conversion queued {0} in {1} ms", describe(),
                            elapsedMs());
                    SwingUtilities.invokeLater(() -> startExternalRasterization(payload));
                    return;
                }
                if (image == null) {
                    failure = "unsupported format";
                } else if ((long) image.getWidth() * image.getHeight() > MAX_PIXELS) {
                    image = null;
                    failure = "image too large";
                }
            }
        } catch (IllegalArgumentException | IOException e) {
            failure = "invalid payload";
            LOG.fine("Inline chat image decode failed: {0}", e.getMessage());
        }
        BufferedImage decoded = image;
        String reason = failure;
        LOG.info("Image: decode done {0}, {1}, in {2} ms", describe(),
                decoded == null ? "failed: " + reason
                        : decoded.getWidth() + "x" + decoded.getHeight(), elapsedMs());
        SwingUtilities.invokeLater(() -> apply(decoded, reason));
    }

    /** Source of the pane for the log, without payload bytes. */
    private String describe() {
        return fileUri != null ? fileUri : mimeType + " data URL";
    }

    private long elapsedMs() {
        return (System.nanoTime() - createdNanos) / 1_000_000L;
    }

    /** Data-URL payload, or the referenced file's bytes with its MIME resolved from the suffix. */
    private byte[] readPayload() throws IOException {
        if (fileUri == null) {
            return Base64.getMimeDecoder().decode(data);
        }
        Path path = filePath();
        if (path == null) {
            return null;
        }
        String mime = mimeForPath(path);
        if (mime == null || !Files.isRegularFile(path)) {
            return null;
        }
        long size = Files.size(path);
        if (size <= 0 || size > MAX_DECODED_BYTES) {
            return null;
        }
        mimeType = mime;
        return Files.readAllBytes(path);
    }

    private Path filePath() {
        if (fileUri == null) {
            return null;
        }
        try {
            URI uri = URI.create(fileUri);
            return "file".equalsIgnoreCase(uri.getScheme()) ? Path.of(uri) : null;
        } catch (RuntimeException e) {
            LOG.fine("Invalid image file URI: {0}", e.getMessage());
            return null;
        }
    }

    /** MIME type for a supported image suffix, or null. */
    static String mimeForPath(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".png")) {
            return "image/png";
        }
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (name.endsWith(".gif")) {
            return "image/gif";
        }
        if (name.endsWith(".webp")) {
            return "image/webp";
        }
        if (name.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (name.endsWith(".bmp")) {
            return "image/bmp";
        }
        return null;
    }

    /**
     * Starts external rasterization on the EDT, once the pane sits in the bubble and has
     * a width; SVG renders at the size the bubble displays, WebP at its native size.
     */
    private void startExternalRasterization(byte[] payload) {
        if (getParent() == null || externalBytes != null) {
            return;
        }
        externalBytes = payload;
        rasterizePendingExternal(availableWidth());
    }

    /**
     * Rasterizes the pending payload at {@code width}, the bubble content width its caller
     * already measured; a non-positive width waits for {@code componentResized}.
     */
    private void rasterizePendingExternal(int width) {
        if (externalBytes == null || externalQueued || width <= 0) {
            return; // componentResized retries after the first layout
        }
        externalQueued = true;
        int generation = ++rasterGeneration;
        byte[] payload = externalBytes;
        boolean fitToWidth = fitWidth;
        DECODE_RP.post(() -> {
            Dimension target = ExternalRasterizer.isSvg(mimeType)
                    ? svgRasterSize(ExternalRasterizer.svgSize(payload), width, fitToWidth) : null;
            ExternalRasterizer.Result result = target == null
                    ? ExternalRasterizer.rasterizeWithReason(mimeType, payload, width, 0)
                    : ExternalRasterizer.rasterizeWithReason(mimeType, payload,
                            target.width, target.height);
            BufferedImage image = result.image();
            String failure = result.failureReason();
            if (image != null && (long) image.getWidth() * image.getHeight() > MAX_PIXELS) {
                image = null;
                failure = "image too large";
            }
            BufferedImage raster = image;
            String reason = failure;
            SwingUtilities.invokeLater(() -> {
                if (generation != rasterGeneration) {
                    return;
                }
                apply(raster, raster == null ? reason : null);
            });
        });
    }

    private void apply(BufferedImage image, String failure) {
        // A rebuilt bubble drops this pane; never mutate a detached component tree.
        if (getParent() == null) {
            LOG.info("Image: {0} dropped (pane detached) after {1} ms", describe(), elapsedMs());
            return;
        }
        if (image == null) {
            LOG.info("Image: {0} failed: {1} after {2} ms", describe(), failure, elapsedMs());
            showFallback(failure);
            return;
        }
        LOG.info("Image: {0} shown {1}x{2} after {3} ms", describe(),
                image.getWidth(), image.getHeight(), elapsedMs());
        label.setText("");
        label.setForeground(placeholderColor());
        label.setToolTipText(mimeType + " · " + image.getWidth() + "×" + image.getHeight());
        openInBrowserItem.setEnabled(true);
        fitWidthItem.setEnabled(true);
        source = image;
        fittedWidth = -1;
        fitTo(availableWidth());
        // The first layout measured the placeholder, so the bubble needs one more pass.
        revalidate();
        repaintContainer();
    }

    private void repaintContainer() {
        Container parent = getParent();
        if (parent != null) {
            parent.repaint();
        } else {
            repaint();
        }
    }

    /**
     * Fits the image to the bubble's current content width, preserving the aspect ratio and
     * never upscaling past the decoded size unless Fit Width was chosen. A resize re-scales
     * only when the target width actually changed, so the layout pass that follows does not
     * loop.
     */
    private void fitTo(int availableContentWidth) {
        BufferedImage image = source;
        if (image == null || availableContentWidth <= 0) {
            return;
        }
        Dimension target = displaySize(image.getWidth(), image.getHeight(), availableContentWidth);
        if (target.width == fittedWidth) {
            return;
        }
        fittedWidth = target.width;
        BufferedImage shown = target.width == image.getWidth()
                ? image : resize(image, target.width, target.height);
        label.setIcon(new ImageIcon(shown));
        // componentResized fires inside a layout pass: never revalidate from there.
        repaint();
    }

    /** Display size for the current fit mode; only Fit Width scales an image up. */
    private Dimension displaySize(int imageWidth, int imageHeight, int availableWidth) {
        return fitWidth
                ? fitWidthSize(imageWidth, imageHeight, availableWidth)
                : fittedSize(imageWidth, imageHeight, availableWidth);
    }

    /**
     * Content size of an image fitted into {@code availableWidth}: the width shrinks to the
     * bubble, the height keeps the aspect ratio, and a small image is never upscaled. A
     * non-positive width (before the first layout) keeps the decoded size.
     */
    static Dimension fittedSize(int imageWidth, int imageHeight, int availableWidth) {
        if (imageWidth <= 0 || imageHeight <= 0) {
            return new Dimension(1, 1);
        }
        int width = availableWidth > 0 ? Math.min(imageWidth, availableWidth) : imageWidth;
        int height = Math.max(1, (int) Math.round(imageHeight * (width / (double) imageWidth)));
        return new Dimension(width, height);
    }

    /**
     * Content size of an image after Fit Width: the longer side becomes {@code availableWidth},
     * the other keeps the aspect ratio. Unlike {@link #fittedSize}, a small image grows. A
     * non-positive width keeps the decoded size.
     */
    static Dimension fitWidthSize(int imageWidth, int imageHeight, int availableWidth) {
        if (imageWidth <= 0 || imageHeight <= 0) {
            return new Dimension(1, 1);
        }
        if (availableWidth <= 0) {
            return new Dimension(imageWidth, imageHeight);
        }
        double scale = availableWidth / (double) Math.max(imageWidth, imageHeight);
        return new Dimension(Math.max(1, (int) Math.round(imageWidth * scale)),
                Math.max(1, (int) Math.round(imageHeight * scale)));
    }

    /** Raster size for a vector payload in the requested fit mode; null when it declares none. */
    private static Dimension svgRasterSize(Dimension intrinsic, int bubbleWidth,
            boolean fitToWidth) {
        if (intrinsic == null) {
            return null;
        }
        return fitToWidth
                ? fitWidthSize(intrinsic.width, intrinsic.height, bubbleWidth)
                : svgTargetSize(intrinsic, bubbleWidth);
    }

    /**
     * Raster size for an SVG of {@code intrinsic} size in a bubble {@code bubbleWidth} wide.
     * A vector smaller than 256 px on both sides is enlarged until its shorter side reaches
     * 256, then a side longer than the bubble shrinks until the longer side matches the
     * bubble. The aspect ratio is kept throughout, so the result is what the bubble shows.
     * {@code null} intrinsic size (an SVG declaring no usable size) returns {@code null} and
     * the caller renders at the bubble width.
     */
    static Dimension svgTargetSize(Dimension intrinsic, int bubbleWidth) {
        if (intrinsic == null || intrinsic.width <= 0 || intrinsic.height <= 0) {
            return null;
        }
        double scale = 1;
        if (intrinsic.width < MIN_SVG_SIDE && intrinsic.height < MIN_SVG_SIDE) {
            scale = MIN_SVG_SIDE / (double) Math.min(intrinsic.width, intrinsic.height);
        }
        double width = intrinsic.width * scale;
        double height = intrinsic.height * scale;
        if (bubbleWidth > 0 && Math.max(width, height) > bubbleWidth) {
            double fit = bubbleWidth / Math.max(width, height);
            width *= fit;
            height *= fit;
        }
        return new Dimension(Math.max(1, (int) Math.round(width)),
                Math.max(1, (int) Math.round(height)));
    }

    /** Content width this segment gets from the bubble; decoded width before the first layout. */
    private int availableWidth() {
        return contentWidth(getInsets());
    }

    /** Content width from the bubble's width minus {@code insets}; decoded width before layout. */
    private int contentWidth(Insets insets) {
        Container parent = getParent();
        int width = parent != null ? parent.getWidth() : 0;
        if (width <= 0) {
            width = source != null ? source.getWidth() + insets.left + insets.right : 0;
        }
        return width - insets.left - insets.right;
    }

    @Override
    public Dimension getPreferredSize() {
        BufferedImage image = source;
        if (image == null) {
            return super.getPreferredSize();
        }
        Insets insets = getInsets();
        Dimension content = displaySize(image.getWidth(), image.getHeight(),
                contentWidth(insets));
        return new Dimension(content.width + insets.left + insets.right,
                content.height + insets.top + insets.bottom);
    }

    private void showFallback(String reason) {
        openInBrowserItem.setEnabled(canOpenFallbackInBrowser());
        fitWidth = false;
        fitWidthItem.setSelected(false);
        fitWidthItem.setEnabled(false);
        label.setIcon(null);
        label.setForeground(placeholderColor());
        label.setText(reason == null ? "[Image: " + mimeType + "]"
                : "[Image: " + mimeType + " — " + reason + "]");
        revalidate();
        repaint();
    }

    /** Browser-native payloads (SVG, WebP, etc.) can still open in the browser without inline rasterization. */
    private boolean canOpenFallbackInBrowser() {
        return isBrowserImage(mimeType) && (fileUri != null || externalBytes != null);
    }

    /**
     * Right-click action: the browser gets the original bytes for formats it renders (full
     * resolution / vector), and the converted raster for source formats (DOT, gnuplot).
     */
    private void openInBrowser() {
        BufferedImage image = source;
        if (image == null && !canOpenFallbackInBrowser()) {
            LOG.info("Image: open in browser ignored (no raster yet) for {0}", describe());
            return;
        }
        long clickNanos = System.nanoTime();
        LOG.info("Image: open in browser requested for {0}", describe());
        if (fileUri != null) {
            Path path = filePath();
            if (path != null) {
                LOG.info("Image: browsing the referenced file {0}", path);
                DECODE_RP.post(() -> browse(path, clickNanos));
            } else {
                LOG.warn("Image: couldn't resolve the file reference {0}", fileUri);
            }
            return;
        }
        String mime = mimeType;
        String payload = data;
        byte[] rawBytes = externalBytes;
        Path targetDir = TempImageDir.path();
        DECODE_RP.post(() -> {
            try {
                Path file = isBrowserImage(mime)
                        ? cachedImageFile(targetDir, rawBytes != null ? rawBytes
                                : Base64.getMimeDecoder().decode(payload), extensionFor(mime))
                        : cachedImageFile(targetDir, pngBytes(image), ".png");
                browse(file, clickNanos);
            } catch (IOException | RuntimeException e) {
                LOG.warn("Couldn't open the image in the browser", e);
            }
        });
    }

    /**
     * The browser file for these bytes, reused across clicks and sessions: the name is the
     * XXHash64 of the bytes, so the same image always opens the same temp file. Files are
     * left in the temp dir for the user or the OS to clear.
     */
    static Path cachedImageFile(byte[] bytes, String extension) throws IOException {
        return cachedImageFile(TempImageDir.path(), bytes, extension);
    }

    static Path cachedImageFile(Path targetDir, byte[] bytes, String extension) throws IOException {
        String name = "beanbot-image-" + Long.toHexString(HASHER.hashBytes(bytes)) + extension;
        Path file = TempImageDir.rejectSymlinkTarget(TempImageDir.ensureCreated(targetDir).resolve(name));
        if (Files.exists(file)) {
            LOG.info("Image: browser file reused {0} ({1} bytes)", file, Files.size(file));
        } else {
            Files.write(file, bytes);
            LOG.info("Image: browser file written {0} ({1} bytes)", file, bytes.length);
        }
        return file;
    }

    private static byte[] pngBytes(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("No PNG ImageIO writer is available.");
        }
        return out.toByteArray();
    }

    private static void browse(Path file, long clickNanos) {
        long start = System.nanoTime();
        try {
            Desktop desktop = Desktop.isDesktopSupported() ? Desktop.getDesktop() : null;
            if (desktop == null) {
                LOG.info("Image: Desktop API unavailable; image written to {0}", file);
                return;
            }
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(file.toUri());
            } else {
                desktop.open(file.toFile());
            }
            LOG.info("Image: browser launch for {0} returned in {1} ms (total {2} ms)",
                    file, (System.nanoTime() - start) / 1_000_000L,
                    (System.nanoTime() - clickNanos) / 1_000_000L);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Couldn't open {0} in the browser after {1} ms", file,
                    (System.nanoTime() - clickNanos) / 1_000_000L, e);
        }
    }

    /** Formats a browser renders from their original bytes; others are rasterized first. */
    static boolean isBrowserImage(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/png", "image/jpeg", "image/jpg", "image/gif",
                 "image/webp", "image/svg+xml" -> true;
            default -> false;
        };
    }

    static String extensionFor(String mimeType) {
        if (mimeType == null) {
            return ".png";
        }
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/jpeg", "image/jpg" -> ".jpg";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            case "image/svg+xml" -> ".svg";
            default -> ".png";
        };
    }

    private static Color placeholderColor() {
        Color color = UIManager.getColor("Label.disabledForeground");
        return color != null ? color : Color.GRAY;
    }

    /** Bilinear copy at the requested size; the source is never mutated. */
    private static BufferedImage resize(BufferedImage source, int targetWidth, int targetHeight) {
        int type = source.getType() == BufferedImage.TYPE_CUSTOM
                ? BufferedImage.TYPE_INT_ARGB : source.getType();
        BufferedImage scaled = new BufferedImage(targetWidth, targetHeight, type);
        Graphics2D g = scaled.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            g.dispose();
        }
        return scaled;
    }

    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }
}
