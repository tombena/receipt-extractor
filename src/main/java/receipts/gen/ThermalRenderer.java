package receipts.gen;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Random;
import receipts.gen.ReceiptContent.PrintLine;

/** Draws printed lines as a thermal receipt: monospace text on a white paper strip, grayscale. */
public final class ThermalRenderer {

    private static final int MARGIN = 40;

    private ThermalRenderer() {
    }

    public static BufferedImage render(List<PrintLine> lines, int charsPerLine, Random rnd) {
        int width = charsPerLine == 32 ? 760 : 1000;
        Font probe = new Font(Font.MONOSPACED, Font.PLAIN, 100);
        BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D sg = scratch.createGraphics();
        double advanceAt100 = sg.getFontMetrics(probe).charWidth('M');
        sg.dispose();
        float size = (float) ((width - 2.0 * MARGIN) / charsPerLine / advanceAt100 * 100);
        Font font = new Font(Font.MONOSPACED, Font.PLAIN, Math.round(size));
        Font bold = font.deriveFont(Font.BOLD);
        int lineH = Math.round(size * 1.35f);
        int top = 100 + rnd.nextInt(80);
        int height = top + lines.size() * lineH + lineH + 140 + rnd.nextInt(120);

        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setColor(new Color(247, 247, 247));
        g.fillRect(0, 0, width, height);

        int inkBase = 25 + rnd.nextInt(30);
        int y = top;
        for (PrintLine line : lines) {
            if (line.wide()) {
                y += lineH / 3;
            }
            int ink = Math.min(120, inkBase + rnd.nextInt(12));
            g.setColor(new Color(ink, ink, ink));
            Font f = line.wide() ? bold : font;
            g.setFont(f);
            FontMetrics fm = g.getFontMetrics();
            double sx = line.wide() ? 2.0 : 1.0;
            double sy = line.wide() ? 1.25 : 1.0;
            String text = line.text();
            double textW = fm.stringWidth(text) * sx;
            double x = switch (line.align()) {
                case LEFT -> MARGIN;
                case CENTER -> (width - textW) / 2;
                case RIGHT -> width - MARGIN - textW;
            };
            AffineTransform saved = g.getTransform();
            g.translate(x, y + lineH * sy);
            g.scale(sx, sy);
            g.drawString(text, 0, 0);
            g.setTransform(saved);
            y += Math.round(lineH * sy);
            if (line.wide()) {
                y += lineH / 3;
            }
        }
        g.dispose();
        return img;
    }
}
