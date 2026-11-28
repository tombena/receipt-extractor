package receipts.meta;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Image changes that must not change a receipt's date (metamorphic relations on the photo).
 * Each one takes the receipt image and returns a changed copy. {@link #pageScale()} lets a
 * morph change the PDF page size without touching the pixels.
 */
public enum ImageMorph {
    /** Half the resolution, as from an older phone or a compressed upload. */
    DOWNSCALE_50,
    /** Slight focus blur. */
    BLUR,
    /** Underexposed: darker and lower contrast. */
    DARK_LOW_CONTRAST,
    /** Overexposed: washed-out ink. */
    BRIGHT_WASHED_OUT,
    /** Heavy JPEG compression artifacts. */
    JPEG_Q15,
    /** Rotated by 3 degrees, as from a hand-held photo. */
    SKEW_3,
    /** 2% cut from every side. */
    CROP_TIGHT,
    /** Colour removed. */
    GRAYSCALE,
    /** Same pixels on a page twice as large (36 dpi instead of 72). */
    PAGE_2X;

    public BufferedImage apply(BufferedImage src) throws IOException {
        return switch (this) {
            case DOWNSCALE_50 -> scale(src, 0.5);
            case BLUR -> blur(src);
            case DARK_LOW_CONTRAST -> levels(src, 0.65, 10);
            case BRIGHT_WASHED_OUT -> levels(src, 0.6, 100);
            case JPEG_Q15 -> jpeg(src, 0.15f);
            case SKEW_3 -> skew(src, 3);
            case CROP_TIGHT -> crop(src, 0.02);
            case GRAYSCALE -> gray(src);
            case PAGE_2X -> src;
        };
    }

    /** PDF page size relative to the image's pixel size (1 = 72 dpi). */
    public double pageScale() {
        return this == PAGE_2X ? 2.0 : 1.0;
    }

    static BufferedImage rgb(BufferedImage src) {
        if (src.getType() == BufferedImage.TYPE_INT_RGB) {
            return src;
        }
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    private static BufferedImage scale(BufferedImage src, double f) {
        int w = Math.max(1, (int) Math.round(src.getWidth() * f));
        int h = Math.max(1, (int) Math.round(src.getHeight() * f));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static BufferedImage blur(BufferedImage src) {
        float[] k = new float[25];
        java.util.Arrays.fill(k, 1f / 25);
        return new ConvolveOp(new Kernel(5, 5, k), ConvolveOp.EDGE_NO_OP, null).filter(rgb(src), null);
    }

    /** out = in * contrast + offset, per channel. */
    private static BufferedImage levels(BufferedImage src, double contrast, int offset) {
        BufferedImage in = rgb(src);
        BufferedImage out = new BufferedImage(in.getWidth(), in.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < in.getHeight(); y++) {
            for (int x = 0; x < in.getWidth(); x++) {
                int p = in.getRGB(x, y);
                int r = clamp((p >> 16 & 255) * contrast + offset);
                int gr = clamp((p >> 8 & 255) * contrast + offset);
                int b = clamp((p & 255) * contrast + offset);
                out.setRGB(x, y, (r << 16) | (gr << 8) | b);
            }
        }
        return out;
    }

    private static int clamp(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    private static BufferedImage jpeg(BufferedImage src, float quality) throws IOException {
        Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("jpeg");
        ImageWriter w = it.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            w.setOutput(out);
            ImageWriteParam p = w.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(quality);
            w.write(null, new IIOImage(rgb(src), null, null), p);
        } finally {
            w.dispose();
        }
        return ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static BufferedImage skew(BufferedImage src, double degrees) {
        double a = Math.toRadians(degrees);
        int w = src.getWidth();
        int h = src.getHeight();
        int nw = (int) Math.ceil(Math.abs(w * Math.cos(a)) + Math.abs(h * Math.sin(a)));
        int nh = (int) Math.ceil(Math.abs(h * Math.cos(a)) + Math.abs(w * Math.sin(a)));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(60, 60, 60));
        g.fillRect(0, 0, nw, nh);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        AffineTransform t = new AffineTransform();
        t.translate(nw / 2.0, nh / 2.0);
        t.rotate(a);
        t.translate(-w / 2.0, -h / 2.0);
        g.drawImage(src, t, null);
        g.dispose();
        return out;
    }

    private static BufferedImage crop(BufferedImage src, double fraction) {
        int dx = (int) (src.getWidth() * fraction);
        int dy = (int) (src.getHeight() * fraction);
        return rgb(src).getSubimage(dx, dy, src.getWidth() - 2 * dx, src.getHeight() - 2 * dy);
    }

    private static BufferedImage gray(BufferedImage src) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }
}
