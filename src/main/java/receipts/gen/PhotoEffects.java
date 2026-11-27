package receipts.gen;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.util.Random;
import receipts.gen.ReceiptCase.ColorMode;
import receipts.gen.ReceiptCase.PaperCondition;

/**
 * Basic phone-photo simulation for a rendered receipt: crumple shading, placement on a
 * background with a small skew, uneven light, blur, sensor noise, the black-and-white
 * "document scan" filter and a quarter-turn rotation. Deliberately simple (POC).
 */
public final class PhotoEffects {

    private PhotoEffects() {
    }

    public static BufferedImage apply(BufferedImage paper, ReceiptCase c, Random rnd) {
        BufferedImage p = paper;
        if (c.paperCondition() == PaperCondition.CRUMPLED) {
            p = crumple(p, rnd);
        }
        BufferedImage canvas = placeOnBackground(p, rnd);
        float[] px = toFloats(canvas);
        int w = canvas.getWidth();
        int h = canvas.getHeight();
        light(px, w, h, rnd);
        px = blur(px, w, h);
        noise(px, rnd, 4f);
        if (c.colorMode() == ColorMode.BW) {
            levels(px, 95f + rnd.nextInt(20), 200f + rnd.nextInt(25));
        } else {
            levels(px, 30f, 245f);
        }
        BufferedImage out = fromFloats(px, w, h);
        return rotateQuarter(out, switch (c.rotation()) {
            case R0 -> 0;
            case R90 -> 1;
            case R180 -> 2;
            case R270 -> 3;
        });
    }

    /** Crease lines (thin dark/light bands) plus a few broad shading blobs. */
    private static BufferedImage crumple(BufferedImage src, Random rnd) {
        int w = src.getWidth();
        int h = src.getHeight();
        float[] px = toFloats(src);
        float[] shade = new float[w * h];
        java.util.Arrays.fill(shade, 1f);
        int creases = 8 + rnd.nextInt(10);
        for (int k = 0; k < creases; k++) {
            double x0 = rnd.nextDouble() * w;
            double y0 = rnd.nextDouble() * h;
            double ang = rnd.nextDouble() * Math.PI;
            double nx = -Math.sin(ang);
            double ny = Math.cos(ang);
            double sigma = 2 + rnd.nextDouble() * 5;
            float depth = (float) (0.06 + rnd.nextDouble() * 0.12);
            float highlight = depth * 0.6f;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    double d = (x - x0) * nx + (y - y0) * ny;
                    if (Math.abs(d) > sigma * 6) {
                        continue;
                    }
                    double g = Math.exp(-(d * d) / (2 * sigma * sigma));
                    double side = d > 0 ? highlight * Math.exp(-(d - sigma) * (d - sigma) / (8 * sigma * sigma)) : 0;
                    shade[y * w + x] *= (float) (1 - depth * g + side);
                }
            }
        }
        int blobs = 5 + rnd.nextInt(5);
        for (int k = 0; k < blobs; k++) {
            double cx = rnd.nextDouble() * w;
            double cy = rnd.nextDouble() * h;
            double r = (0.15 + rnd.nextDouble() * 0.35) * w;
            float amp = (float) ((rnd.nextDouble() - 0.5) * 0.16);
            for (int y = Math.max(0, (int) (cy - 3 * r)); y < Math.min(h, (int) (cy + 3 * r)); y++) {
                for (int x = 0; x < w; x++) {
                    double dd = ((x - cx) * (x - cx) + (y - cy) * (y - cy)) / (2 * r * r);
                    shade[y * w + x] *= (float) (1 + amp * Math.exp(-dd));
                }
            }
        }
        for (int i = 0; i < px.length; i++) {
            px[i] *= shade[i];
        }
        return fromFloats(px, w, h);
    }

    /** Puts the paper on a dark or mid-gray background with uneven margins and a small skew. */
    private static BufferedImage placeOnBackground(BufferedImage paper, Random rnd) {
        int pw = paper.getWidth();
        int ph = paper.getHeight();
        int left = margin(pw, rnd);
        int right = margin(pw, rnd);
        int top = margin(ph / 4, rnd);
        int bottom = margin(ph / 4, rnd);
        int w = pw + left + right;
        int h = ph + top + bottom;
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas.createGraphics();
        int bg = rnd.nextBoolean() ? 35 + rnd.nextInt(40) : 110 + rnd.nextInt(60);
        g.setColor(new Color(bg, bg, bg));
        g.fillRect(0, 0, w, h);
        // simple texture: random short strokes
        for (int i = 0; i < (w * h) / 400; i++) {
            int v = Math.max(0, Math.min(255, bg + rnd.nextInt(41) - 20));
            g.setColor(new Color(v, v, v));
            int x = rnd.nextInt(w);
            int y = rnd.nextInt(h);
            g.drawLine(x, y, x + rnd.nextInt(7) - 3, y + rnd.nextInt(7) - 3);
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double skew = Math.toRadians((rnd.nextDouble() - 0.5) * 4); // ±2 degrees
        AffineTransform t = new AffineTransform();
        t.translate(left + pw / 2.0, top + ph / 2.0);
        t.rotate(skew);
        t.translate(-pw / 2.0, -ph / 2.0);
        g.drawImage(paper, t, null);
        g.dispose();
        return canvas;
    }

    /** About half the time the photo is cropped tight to the paper on that side. */
    private static int margin(int size, Random rnd) {
        return rnd.nextBoolean() ? 0 : (int) (size * (0.02 + rnd.nextDouble() * 0.05));
    }

    private static void light(float[] px, int w, int h, Random rnd) {
        double ang = rnd.nextDouble() * 2 * Math.PI;
        double dx = Math.cos(ang);
        double dy = Math.sin(ang);
        double strength = 0.06 + rnd.nextDouble() * 0.14;
        double norm = Math.abs(dx) * w + Math.abs(dy) * h;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double tpos = ((x - w / 2.0) * dx + (y - h / 2.0) * dy) / norm + 0.5; // 0..1
                px[y * w + x] *= (float) (1 - strength * tpos);
            }
        }
    }

    private static float[] blur(float[] px, int w, int h) {
        float[] out = new float[px.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float s = 0;
                int n = 0;
                for (int j = -1; j <= 1; j++) {
                    int yy = y + j;
                    if (yy < 0 || yy >= h) {
                        continue;
                    }
                    for (int i = -1; i <= 1; i++) {
                        int xx = x + i;
                        if (xx < 0 || xx >= w) {
                            continue;
                        }
                        s += px[yy * w + xx];
                        n++;
                    }
                }
                out[y * w + x] = s / n;
            }
        }
        return out;
    }

    private static void noise(float[] px, Random rnd, float sigma) {
        for (int i = 0; i < px.length; i++) {
            px[i] += (float) (rnd.nextGaussian() * sigma);
        }
    }

    /** Linear contrast stretch: lo maps to black, hi to white. High contrast imitates the B&W scan filter. */
    private static void levels(float[] px, float lo, float hi) {
        for (int i = 0; i < px.length; i++) {
            px[i] = (px[i] - lo) * 255f / (hi - lo);
        }
    }

    private static BufferedImage rotateQuarter(BufferedImage src, int quarters) {
        if (quarters == 0) {
            return src;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        boolean swap = quarters % 2 == 1;
        BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, src.getType());
        WritableRaster in = src.getRaster();
        WritableRaster o = out.getRaster();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = in.getSample(x, y, 0);
                switch (quarters) {
                    case 1 -> o.setSample(h - 1 - y, x, 0, v);   // 90 clockwise
                    case 2 -> o.setSample(w - 1 - x, h - 1 - y, 0, v);
                    default -> o.setSample(y, w - 1 - x, 0, v);  // 270 clockwise
                }
            }
        }
        return out;
    }

    private static float[] toFloats(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        float[] px = new float[w * h];
        img.getRaster().getSamples(0, 0, w, h, 0, px);
        return px;
    }

    private static BufferedImage fromFloats(float[] px, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        int[] v = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            v[i] = Math.max(0, Math.min(255, Math.round(px[i])));
        }
        img.getRaster().setSamples(0, 0, w, h, 0, v);
        return img;
    }
}
