package github.anandb.netbeans.ui.chat;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Objects;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;

import org.openide.util.RequestProcessor;

import github.anandb.netbeans.support.Logger;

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
    /** Decoded bytes accepted for one payload. */
    private static final int MAX_DECODED_BYTES = 10 * 1024 * 1024;
    /** Base64 characters accepted before decoding (~10 MB decoded). */
    private static final int MAX_BASE64_CHARS = 14 * 1024 * 1024;
    /** Largest image edge kept; larger rasters are scaled down before display. */
    private static final int MAX_EDGE = 1024;
    /** Pixel count beyond which a payload is refused instead of decoded into memory. */
    private static final long MAX_PIXELS = 40_000_000L;

    private final String mimeType;
    private final String data;
    private final JLabel label = new JLabel();
    /** Decoded raster, capped at {@link #MAX_EDGE}; display fitting copies it smaller. */
    private BufferedImage source;
    /** Content width of the icon currently shown, or -1 before the first fit. */
    private int fittedWidth = -1;
    /** SVG payload waiting for the first layout, so conversion uses the real bubble width. */
    private byte[] svgBytes;
    /** True once an SVG conversion has been started; results are not retried. */
    private boolean svgQueued;

    EmbeddedImagePane(String mimeType, String data) {
        this.mimeType = mimeType;
        this.data = data;
        setLayout(new BorderLayout());
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setBorder(new EmptyBorder(4, 12, 4, 12));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        label.setForeground(placeholderColor());
        add(label, BorderLayout.CENTER);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                rasterizePendingSvg();
                fitTo(getWidth() - getInsets().left - getInsets().right);
            }
        });

        if (data.length() > MAX_BASE64_CHARS) {
            showFallback("payload too large");
            return;
        }
        label.setText("[Image]");
        DECODE_RP.post(this::decode);
    }

    /** True when this segment already shows exactly this payload. */
    boolean matches(String mimeType, String data) {
        return Objects.equals(this.mimeType, mimeType) && this.data.length() == data.length()
                && this.data.hashCode() == data.hashCode();
    }

    private void decode() {
        BufferedImage image = null;
        String failure = null;
        try {
            byte[] bytes = Base64.getMimeDecoder().decode(data);
            if (bytes.length == 0 || bytes.length > MAX_DECODED_BYTES) {
                failure = "payload too large";
            } else {
                image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image == null && SvgRasterizer.isSvg(mimeType)) {
                    byte[] svg = bytes;
                    SwingUtilities.invokeLater(() -> startSvgRasterization(svg));
                    return;
                }
                if (image == null) {
                    failure = "unsupported format";
                } else if ((long) image.getWidth() * image.getHeight() > MAX_PIXELS) {
                    image = null;
                    failure = "image too large";
                } else {
                    image = scale(image);
                }
            }
        } catch (IllegalArgumentException | IOException e) {
            failure = "invalid payload";
            LOG.fine("Inline chat image decode failed: {0}", e.getMessage());
        }
        BufferedImage decoded = image;
        String reason = failure;
        SwingUtilities.invokeLater(() -> apply(decoded, reason));
    }

    /**
     * Starts SVG rasterization on the EDT, once the pane sits in the bubble and has a
     * width; the conversion uses that width so the result is not upscaled.
     */
    private void startSvgRasterization(byte[] svg) {
        if (getParent() == null || svgBytes != null) {
            return;
        }
        svgBytes = svg;
        rasterizePendingSvg();
    }

    private void rasterizePendingSvg() {
        if (svgBytes == null || svgQueued) {
            return;
        }
        int width = availableWidth();
        if (width <= 0) {
            return; // componentResized retries after the first layout
        }
        svgQueued = true;
        byte[] svg = svgBytes;
        DECODE_RP.post(() -> {
            BufferedImage image = SvgRasterizer.rasterize(svg, width);
            if (image != null && (long) image.getWidth() * image.getHeight() > MAX_PIXELS) {
                image = null;
            }
            BufferedImage raster = image;
            SwingUtilities.invokeLater(() ->
                    apply(raster, raster == null ? "unsupported format" : null));
        });
    }

    private void apply(BufferedImage image, String failure) {
        // A rebuilt bubble drops this pane; never mutate a detached component tree.
        if (getParent() == null) {
            return;
        }
        if (image == null) {
            showFallback(failure);
            return;
        }
        label.setText("");
        label.setForeground(placeholderColor());
        label.setToolTipText(mimeType + " · " + image.getWidth() + "×" + image.getHeight());
        source = image;
        fittedWidth = -1;
        fitTo(availableWidth());
        // The first layout measured the placeholder, so the bubble needs one more pass.
        revalidate();
    }

    /**
     * Fits the image to the bubble's current content width, preserving the aspect ratio and
     * never upscaling past the decoded size. A resize re-scales only when the target width
     * actually changed, so the layout pass that follows does not loop.
     */
    private void fitTo(int availableContentWidth) {
        BufferedImage image = source;
        if (image == null || availableContentWidth <= 0) {
            return;
        }
        Dimension target = fittedSize(image.getWidth(), image.getHeight(), availableContentWidth);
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

    /** Content width this segment gets from the bubble; decoded width before the first layout. */
    private int availableWidth() {
        Insets insets = getInsets();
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
        Dimension content = fittedSize(image.getWidth(), image.getHeight(), availableWidth());
        return new Dimension(content.width + insets.left + insets.right,
                content.height + insets.top + insets.bottom);
    }

    private void showFallback(String reason) {
        label.setIcon(null);
        label.setForeground(placeholderColor());
        label.setText(reason == null ? "[Image: " + mimeType + "]"
                : "[Image: " + mimeType + " — " + reason + "]");
        revalidate();
        repaint();
    }

    private static Color placeholderColor() {
        Color color = UIManager.getColor("Label.disabledForeground");
        return color != null ? color : Color.GRAY;
    }

    /** Caps both decoded edges at {@link #MAX_EDGE}, preserving the aspect ratio. */
    private static BufferedImage scale(BufferedImage source) {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= MAX_EDGE && height <= MAX_EDGE) {
            return source;
        }
        double factor = Math.min(MAX_EDGE / (double) width, MAX_EDGE / (double) height);
        return resize(source, Math.max(1, (int) Math.round(width * factor)),
                Math.max(1, (int) Math.round(height * factor)));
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
