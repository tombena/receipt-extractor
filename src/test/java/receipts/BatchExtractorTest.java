package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link BatchExtractor} offline: the work is a stub, so no OCI and no real receipts. */
class BatchExtractorTest {

    private static List<Path> receipts(int n) {
        List<Path> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(Path.of(String.format("receipt-%02d.pdf", i)));
        }
        return out;
    }

    private static ReceiptDateExtractor.Extraction tagged(Path pdf) {
        ReceiptDateExtractor.Extraction ex = new ReceiptDateExtractor.Extraction();
        ex.source = pdf.toString();
        return ex;
    }

    @Test
    void neverRunsMoreThanTheCapAtOnceAndDoesReachIt() throws Exception {
        int cap = 4;
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        CountDownLatch capReached = new CountDownLatch(cap);
        List<BatchExtractor.Result> results = BatchExtractor.run(receipts(20), cap, pdf -> {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            capReached.countDown();
            capReached.await(5, TimeUnit.SECONDS); // the first 4 wait for each other: proves they overlap
            Thread.sleep(5);
            inFlight.decrementAndGet();
            return tagged(pdf);
        });
        assertEquals(20, results.size());
        assertEquals(cap, maxInFlight.get());
    }

    @Test
    void capOfOneRunsOneAtATime() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        BatchExtractor.run(receipts(6), 1, pdf -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Thread.sleep(2);
            inFlight.decrementAndGet();
            return tagged(pdf);
        });
        assertEquals(1, maxInFlight.get());
    }

    @Test
    void resultsComeBackInInputOrderWhateverFinishesFirst() throws Exception {
        List<Path> pdfs = receipts(12);
        List<Path> finished = Collections.synchronizedList(new ArrayList<>());
        List<BatchExtractor.Result> results = BatchExtractor.run(pdfs, 4, pdf -> {
            int i = pdfs.indexOf(pdf);
            Thread.sleep((12 - i) * 3L); // later receipts finish first
            finished.add(pdf);
            return tagged(pdf);
        });
        for (int i = 0; i < pdfs.size(); i++) {
            assertEquals(pdfs.get(i), results.get(i).pdf());
            assertEquals(pdfs.get(i).toString(), results.get(i).extraction().source);
        }
        assertFalse(finished.equals(pdfs), "the stub should finish out of order, or this test proves nothing");
    }

    @Test
    void oneFailingReceiptDoesNotAffectTheOthers() throws Exception {
        List<Path> pdfs = receipts(8);
        IOException boom = new IOException("unreadable PDF");
        List<BatchExtractor.Result> results = BatchExtractor.run(pdfs, 4, pdf -> {
            if (pdf.equals(pdfs.get(3))) {
                throw boom;
            }
            return tagged(pdf);
        });
        for (int i = 0; i < pdfs.size(); i++) {
            BatchExtractor.Result r = results.get(i);
            if (i == 3) {
                assertFalse(r.ok());
                assertSame(boom, r.error());
            } else {
                assertTrue(r.ok(), "receipt " + i);
                assertEquals(pdfs.get(i).toString(), r.extraction().source);
            }
        }
    }

    @Test
    void realExtractorRunsInParallelWithAStubbedAnalyzer() throws Exception {
        // Each receipt goes through extractWithRotationRetry with a shared, stateless Analyzer.
        // Every call throws a non-retryable error, so each receipt makes 4 calls (one per orientation)
        // and ends with "no date", and no call ever overlaps more than the cap.
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        ReceiptDateExtractor.Analyzer analyzer = bytes -> {
            calls.incrementAndGet();
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(2);
                throw new IllegalArgumentException("bad request");
            } finally {
                inFlight.decrementAndGet();
            }
        };
        byte[] blank = blankPdf();
        List<BatchExtractor.Result> results = BatchExtractor.run(receipts(10), 3, pdf ->
                ReceiptDateExtractor.extractWithRotationRetry(analyzer, blank, new DateFinder(), ms -> { }));
        assertEquals(10, results.size());
        results.forEach(r -> {
            assertTrue(r.ok());
            assertTrue(r.extraction().date.isEmpty());
        });
        assertTrue(maxInFlight.get() <= 3, "max in flight " + maxInFlight.get());
        assertTrue(calls.get() >= 10, "calls " + calls.get());
    }

    @Test
    void concurrencyComesFromThePropertyOrDefaultsToFour() {
        assertEquals(4, BatchExtractor.parseConcurrency(null));
        assertEquals(4, BatchExtractor.parseConcurrency(" "));
        assertEquals(2, BatchExtractor.parseConcurrency("2"));
        assertThrows(IllegalArgumentException.class, () -> BatchExtractor.parseConcurrency("0"));
        assertThrows(IllegalArgumentException.class, () -> BatchExtractor.parseConcurrency("four"));
    }

    @Test
    void emptyListGivesNoResults() throws Exception {
        assertTrue(BatchExtractor.run(List.of(), 4, BatchExtractorTest::tagged).isEmpty());
    }

    @Test
    void folderGivesItsPdfsSortedByName(@TempDir Path dir) throws IOException {
        Files.createFile(dir.resolve("b.pdf"));
        Files.createFile(dir.resolve("a.PDF"));
        Files.createFile(dir.resolve("notes.txt"));
        Files.createDirectory(dir.resolve("sub.pdf"));
        Path single = Path.of("single.pdf");
        assertEquals(List.of(dir.resolve("a.PDF"), dir.resolve("b.pdf"), single),
                BatchExtractor.pdfsIn(List.of(dir, single)));
    }

    private static byte[] blankPdf() throws IOException {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
