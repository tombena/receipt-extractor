package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.model.BmcException;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

/** The public entry point, offline: saved OCI answers stand in for OCI. */
class ReceiptExtractorTest {

    private static final ReceiptDateExtractor.Sleeper NO_WAIT = ms -> { };

    @Test
    void copiesTheExtractionIntoThePublicResult() throws Exception {
        AnalyzeDocumentResult saved =
                DumpOciResult.readResult(Path.of("src/test/resources/oci/generated-demo-005-no-item-amounts.json"));
        ReceiptDateExtractor.Extraction expected = ReceiptDateExtractor.extract(saved, new DateFinder());

        ReceiptResult r = new ReceiptExtractor(pdf -> saved, NO_WAIT).extract(onePagePdf());

        assertEquals(expected.date.orElse(null), r.date());
        assertEquals(List.of("Brownie Sundae", "Iced Tea", "Spicy Miso Ramen", "Draft IPA", "Member Savings"),
                r.items().stream().map(ReceiptResult.Item::name).toList());
        assertEquals(new BigDecimal("-2.00"), r.items().get(4).lineTotal());
        assertEquals(new BigDecimal("32.25"), r.itemsSum());
        assertEquals(new BigDecimal("32.25"), r.subtotal());
        assertEquals("BALANCED", r.check());
        assertNull(r.gap());
        assertFalse(r.ociFailed());
        assertTrue(r.ociCalls() >= 1);
    }

    @Test
    void reportsOciFailedWhenNoCallAnswers() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ReceiptExtractor extractor = new ReceiptExtractor(pdf -> {
            calls.incrementAndGet();
            throw new BmcException(401, "NotAuthenticated", "bad key", "req-1");
        }, NO_WAIT);

        ReceiptResult r = extractor.extract(onePagePdf());

        assertTrue(r.ociFailed());
        assertNull(r.date());
        assertEquals(4, calls.get(), "401 is not retried, but each of the 4 orientations is tried once");
        assertEquals(4, r.ociCalls());
        assertEquals(4, r.ociErrors().size());
        assertEquals("INCOMPLETE", r.check());
    }

    @Test
    void notOciFailedWhenOneOrientationAnswers() throws Exception {
        AnalyzeDocumentResult empty = AnalyzeDocumentResult.builder().pages(List.of()).build();
        AtomicInteger calls = new AtomicInteger();
        ReceiptExtractor extractor = new ReceiptExtractor(pdf -> {
            if (calls.incrementAndGet() == 1) {
                throw new BmcException(400, "InvalidParameter", "bad", "req-1");
            }
            return empty;
        }, NO_WAIT);

        ReceiptResult r = extractor.extract(onePagePdf());

        assertFalse(r.ociFailed());
        assertNull(r.date());
        assertEquals(1, r.ociErrors().size());
    }

    static byte[] onePagePdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }
}
