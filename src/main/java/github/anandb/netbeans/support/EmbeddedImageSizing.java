package github.anandb.netbeans.support;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;

import javax.imageio.ImageIO;

/**
 * Pure MIME classification and aspect-ratio-preserving image sizing for the
 * inline image pane. JDK only — no Swing components, no I/O outside in-memory
 * PNG encoding and {@code file:} URI parsing.
 */
public final class EmbeddedImageSizing {

    /** Minimum side length for an SVG enlarged from a small intrinsic size. */
    public static final int MIN_SVG_SIDE = 256;

    private EmbeddedImageSizing() {
    }

    /** Returns the {@code file:} path for a local image URI, or null for data URLs/invalid URIs. */
    public static Path filePath(String fileUri, Logger log) {
        if (fileUri == null) {
            return null;
        }
        try {
            URI uri = URI.create(fileUri);
            return "file".equalsIgnoreCase(uri.getScheme()) ? Path.of(uri) : null;
        } catch (RuntimeException e) {
            if (log != null) {
                log.fine("Invalid image file URI: {0}", e.getMessage());
            }
            return null;
        }
    }

    /** MIME type for a supported image suffix, or null. */
    public static String mimeForPath(Path path) {
        if (path == null || path.getFileName() == null) {
            return null;
        }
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
     * Content size of an image fitted into {@code availableWidth}: the width shrinks to the
     * bubble, the height keeps the aspect ratio, and a small image is never upscaled. A
     * non-positive width (before the first layout) keeps the decoded size.
     */
    public static Dimension fittedSize(int imageWidth, int imageHeight, int availableWidth) {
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
    public static Dimension fitWidthSize(int imageWidth, int imageHeight, int availableWidth) {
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
    public static Dimension svgRasterSize(Dimension intrinsic, int bubbleWidth, boolean fitToWidth) {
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
     * {@code null} intrinsic size returns {@code null}.
     */
    public static Dimension svgTargetSize(Dimension intrinsic, int bubbleWidth) {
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

    /** Encode an image to PNG in memory. */
    public static byte[] pngBytes(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("No PNG ImageIO writer is available.");
        }
        return out.toByteArray();
    }

    /** Formats a browser renders from their original bytes; others are rasterized first. */
    public static boolean isBrowserImage(String mimeType) {
        if (mimeType == null) {
            return false;
        }
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/png", "image/jpeg", "image/jpg", "image/gif",
                 "image/webp", "image/svg+xml" -> true;
            default -> false;
        };
    }

    public static String extensionFor(String mimeType) {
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

    /** Bilinear copy at the requested size; the source is never mutated. */
    public static BufferedImage resize(BufferedImage source, int targetWidth, int targetHeight) {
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
}
