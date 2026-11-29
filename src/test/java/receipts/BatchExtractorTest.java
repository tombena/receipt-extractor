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
    void progressReportsEachReceiptOnceAsItFinishesWithoutOverlap() throws Exception {
        List<Path> pdfs = receipts(12);
        AtomicInteger reporting = new AtomicInteger();
        AtomicInteger maxReporting = new AtomicInteger();
        List<Integer> counters = Collections.synchronizedList(new ArrayList<>());
        List<Path> reported = Collections.synchronizedList(new ArrayList<>());
        List<BatchExtractor.Result> results = BatchExtractor.run(pdfs, 4, pdf -> {
            int i = pdfs.indexOf(pdf);
            Thread.sleep((12 - i) * 4L); // later receipts finish first
            if (i == 5) {
                throw new IOException("unreadable PDF");
            }
            return tagged(pdf);
        }, (done, total, r, ms) -> {
            maxReporting.accumulateAndGet(reporting.incrementAndGet(), Math::max);
            try {
                Thread.sleep(1); // widen the window for an overlap
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            assertEquals(12, total);
            assertTrue(ms >= 0);
            counters.add(done);
            reported.add(r.pdf());
            reporting.decrementAndGet();
        });
        // every report happened before run returned, one at a time, counting 1..12
        assertEquals(1, maxReporting.get());
        List<Integer> expected = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            expected.add(i);
        }
        assertEquals(expected, counters);
        assertEquals(new java.util.HashSet<>(pdfs), new java.util.HashSet<>(reported), "each receipt once, failed one too");
        assertEquals(12, reported.size());
        assertFalse(reported.equals(pdfs), "reports follow completion order, not input order");
        // the returned results still keep input order
        for (int i = 0; i < 12; i++) {
            assertEquals(pdfs.get(i), results.get(i).pdf());
        }
        assertFalse(results.get(5).ok());
    }

    @Test
    void aBrokenProgressReportDoesNotLoseResults() throws Exception {
        List<BatchExtractor.Result> results = BatchExtractor.run(receipts(3), 2, BatchExtractorTest::tagged,
                (done, total, r, ms) -> {
                    throw new IllegalStateException("console gone");
                });
        assertEquals(3, results.size());
        results.forEach(r -> assertTrue(r.ok()));
    }

    @Test
    void progressLineShowsCounterTimeFileAndOutcome() {
        ReceiptDateExtractor.Extraction ex = new ReceiptDateExtractor.Extraction();
        ex.date = java.util.Optional.of(java.time.LocalDate.of(2026, 1, 15));
        ex.calls = 2;
        String ok = BatchExtractor.progressLine(3, 12,
                new BatchExtractor.Result(Path.of("dir/receipt1.pdf"), ex, null), 12_345);
        assertEquals("[ 3/12]   12.3 s  receipt1.pdf  date=2026-01-15 calls=2 check=" + ex.items.check
                + "  " + ex.timings.line(), ok);
        String failed = BatchExtractor.progressLine(7, 9,
                new BatchExtractor.Result(Path.of("b.pdf"), null, new IOException("unreadable"), 1200, 30), 500);
        assertEquals("[7/9]    0.5 s  b.pdf  FAILED: java.io.IOException: unreadable  time 30 ms; queued 1.2 s", failed);
    }

    @Test
    void queueTimeIsMeasuredWhenReceiptsWaitForAWorker() throws Exception {
        List<BatchExtractor.Result> results = BatchExtractor.run(receipts(3), 1, pdf -> {
            Thread.sleep(60);
            return tagged(pdf);
        });
        assertTrue(results.get(0).queuedMs() < 50, "first starts at once: " + results.get(0).queuedMs());
        assertTrue(results.get(2).queuedMs() >= 100, "third waits for two: " + results.get(2).queuedMs());
        results.forEach(r -> {
            assertTrue(r.workMs() >= 55, "work " + r.workMs());
            assertEquals(r.queuedMs(), r.extraction().timings.queuedMs);
        });
    }

    @Test
    void timingSummaryCountsFailedReceiptsByTheirRunTime() {
        ReceiptDateExtractor.Extraction ex = new ReceiptDateExtractor.Extraction();
        ex.timings.ociMs = 3000;
        ex.timings.totalMs = 3000;
        ex.timings.calls.add(new Timings.Call(0, 1, 3000, true));
        List<String> lines = BatchExtractor.timingSummary(List.of(
                new BatchExtractor.Result(Path.of("a.pdf"), ex, null, 0, 3000),
                new BatchExtractor.Result(Path.of("b.pdf"), null, new IOException("x"), 200, 1000)), 3100);
        assertEquals("Time per step, added up over 2 receipts (4.0 s of receipt time in 3.1 s of wall time):", lines.get(0));
        assertTrue(lines.contains("  OCI calls          3.0 s   75%"), String.join("\n", lines));
        assertTrue(lines.contains("  Other              1.0 s   25%"), String.join("\n", lines));
    }

    @Test
    void concurrencyComesFromThePropertyOrDefaultsToEight() {
        assertEquals(8, BatchExtractor.parseConcurrency(null));
        assertEquals(8, BatchExtractor.parseConcurrency(" "));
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
