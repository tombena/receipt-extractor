package receipts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

/** Rotates every page of a PDF by a multiple of 90 degrees, in memory. Only the page's /Rotate flag changes. */
public final class PdfRotation {

    private PdfRotation() {}

    public static byte[] rotate(byte[] pdf, int degrees) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            for (PDPage page : doc.getPages()) {
                page.setRotation(Math.floorMod(page.getRotation() + degrees, 360));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(pdf.length);
            doc.save(out);
            return out.toByteArray();
        }
    }
}
