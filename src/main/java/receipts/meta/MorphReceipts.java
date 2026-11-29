package receipts.meta;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Writes changed copies of one receipt PDF for the image metamorphic checks. Every copy must
 * give the same date as the source, so {@code expected-dates.csv} in the output folder lists
 * the source's expected date for each copy, and {@code ReceiptDateExtractorIT} can run them.
 *
 * <pre>
 * mvn -q compile exec:java -Dexec.mainClass=receipts.meta.MorphReceipts \
 *     -Dexec.args="--source=real-samples/receipt1.pdf --out=real-samples/morphs"
 * </pre>
 *
 * The expected date is read from {@code expected-dates.csv} next to the source, or given with
 * {@code --expected=yyyy-MM-dd}. {@code --morphs=BLUR,JPEG_Q15} picks the changes; the default
 * is five: DOWNSCALE_50, BLUR, DARK_LOW_CONTRAST, JPEG_Q15, SKEW_3.
 * Keep the output inside real-samples/ when the source is a real receipt: it is git-ignored.
 */
public final class MorphReceipts {

    static final List<ImageMorph> DEFAULT = List.of(
            ImageMorph.DOWNSCALE_50, ImageMorph.BLUR, ImageMorph.DARK_LOW_CONTRAST, ImageMorph.JPEG_Q15, ImageMorph.SKEW_3);

    private MorphReceipts() {
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> opts = new HashMap<>();
        for (String a : args) {
            if (a.startsWith("--") && a.contains("=")) {
                opts.put(a.substring(2, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
            }
        }
        Path source = Path.of(require(opts, "source"));
        Path out = Path.of(opts.getOrDefault("out", "real-samples/morphs"));
        String expected = opts.containsKey("expected") ? opts.get("expected") : lookUpExpected(source);
        List<ImageMorph> morphs = opts.containsKey("morphs")
                ? Arrays.stream(opts.get("morphs").split(",")).map(String::strip).map(ImageMorph::valueOf).toList()
                : DEFAULT;

        Files.createDirectories(out);
        BufferedImage image = render(Files.readAllBytes(source));
        String base = source.getFileName().toString().replaceFirst("\\.pdf$", "");
        List<String> csv = new ArrayList<>();
        csv.add("# Metamorphic copies of " + source.getFileName() + ": every one must give " + expected);
        for (ImageMorph m : morphs) {
            String name = base + "-" + m.name().toLowerCase() + ".pdf";
            writePdf(m.apply(image), m.pageScale(), out.resolve(name));
            csv.add(name + "," + expected);
            System.out.println("wrote " + out.resolve(name));
        }
        Files.write(out.resolve("expected-dates.csv"), csv, StandardCharsets.UTF_8);
    }

    /** The first page as an image, at 72 dpi (one pixel per point, as phone-scan PDFs are made). */
    static BufferedImage render(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFRenderer(doc).renderImageWithDPI(0, 72, ImageType.RGB);
        }
    }

    static void writePdf(BufferedImage img, double pageScale, Path file) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            float w = (float) (img.getWidth() * pageScale);
            float h = (float) (img.getHeight() * pageScale);
            PDPage page = new PDPage(new PDRectangle(w, h));
            doc.addPage(page);
            PDImageXObject x = img.getType() == BufferedImage.TYPE_BYTE_GRAY
                    ? LosslessFactory.createFromImage(doc, img)
                    : JPEGFactory.createFromImage(doc, img, 0.9f);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(x, 0, 0, w, h);
            }
            doc.save(file.toFile());
        }
    }

    private static String lookUpExpected(Path source) throws IOException {
        Path csv = source.toAbsolutePath().getParent().resolve("expected-dates.csv");
        if (Files.exists(csv)) {
            for (String line : Files.readAllLines(csv)) {
                String[] parts = line.strip().split(",");
                if (parts.length == 2 && parts[0].strip().equals(source.getFileName().toString())) {
                    return parts[1].strip();
                }
            }
        }
        throw new IllegalArgumentException("No expected date for " + source.getFileName() + " in " + csv + "; pass --expected=yyyy-MM-dd");
    }

    private static String require(Map<String, String> opts, String key) {
        String v = opts.get(key);
        if (v == null) {
            throw new IllegalArgumentException("Missing --" + key + "=...");
        }
        return v;
    }
}
