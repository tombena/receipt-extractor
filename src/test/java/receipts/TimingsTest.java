package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.Page;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

/**
 * {@link Timings} offline. A fake clock moves only when the stub OCI call or the stub wait says so,
 * so the measured times are exact.
 */
class TimingsTest {

    private static final DateFinder FINDER = new DateFinder(true, LocalDate.of(2026, 11, 27));

    private static AnalyzeDocumentResult ocr(String... lines) {
        return AnalyzeDocumentResult.builder().pages(List.of(Page.builder().pageNumber(1)
                .lines(Stream.of(lines).map(t -> Line.builder().text(t).build()).toList()).build())).build();
    }

    private static byte[] blankPdf() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void eachStepAndEachOciCallIsTimed() throws Exception {
        AtomicLong now = new AtomicLong(1_000_000);
        // rotation 0: throttled after 4 s, wait 1 s, then answers with no date after 3 s;
        // rotation 180: answers with a date after 5 s
        Deque<Object> script = new ArrayDeque<>(List.of(
                new RuntimeException("timeout"), ocr("THANK YOU"), ocr("03/04/2026 12:01")));
        Deque<Long> durations = new ArrayDeque<>(List.of(4000L, 3000L, 5000L));
        ReceiptDateExtractor.Extraction ex = ReceiptDateExtractor.extractWithRotationRetry(bytes -> {
            now.addAndGet(durations.pop());
            Object next = script.pop();
            if (next instanceof RuntimeException e) {
                throw e;
            }
            return (AnalyzeDocumentResult) next;
        }, blankPdf(), FINDER, ms -> now.addAndGet(ms), now::get);

        Timings t = ex.timings;
        assertEquals(LocalDate.of(2026, 3, 4), ex.date.orElseThrow());
        assertEquals(12_000, t.ociMs);
        assertEquals(1_000, t.waitMs);
        assertEquals(0, t.rotateMs, "the fake clock does not move while rotating");
        assertEquals(0, t.parseMs);
        assertEquals(13_000, t.totalMs);
        assertEquals(0, t.other());
        assertEquals(List.of(
                new Timings.Call(0, 1, 4000, false),
                new Timings.Call(0, 2, 3000, true),
                new Timings.Call(180, 1, 5000, true)), t.calls);
    }

    @Test
    void nothingFoundStillReportsTheTimeSpent() throws Exception {
        AtomicLong now = new AtomicLong();
        ReceiptDateExtractor.Extraction ex = ReceiptDateExtractor.extractWithRotationRetry(bytes -> {
            now.addAndGet(2000);
            return ocr("NO DATE HERE");
        }, blankPdf(), FINDER, ms -> { }, now::get);
        assertTrue(ex.date.isEmpty());
        assertEquals(4, ex.timings.calls.size(), "one call per orientation");
        assertEquals(8000, ex.timings.ociMs);
        assertEquals(8000, ex.timings.totalMs);
    }

    @Test
    void realClockMeasuresSomethingForRotationAndParsing() throws Exception {
        // with the real clock, rotation and parsing are measured, even if small
        ReceiptDateExtractor.Extraction ex = ReceiptDateExtractor.extractWithRotationRetry(
                bytes -> ocr("NO DATE HERE"), blankPdf(), FINDER, ms -> { });
        Timings t = ex.timings;
        assertTrue(t.rotateMs >= 0 && t.parseMs >= 0);
        assertTrue(t.totalMs >= t.rotateMs + t.parseMs + t.ociMs);
    }

    @Test
    void lineAndDetailsFormat() {
        Timings t = new Timings();
        t.queuedMs = 1500;
        t.readMs = 2;
        t.rotateMs = 40;
        t.ociMs = 6200;
        t.waitMs = 1000;
        t.parseMs = 12;
        t.totalMs = 7300;
        t.calls.add(new Timings.Call(0, 1, 1200, false));
        t.calls.add(new Timings.Call(0, 2, 5000, true));
        assertEquals("time 7.3 s = oci 6.2 s (2 calls) + rotate 40 ms + wait 1.0 s + parse 12 ms + read 2 ms"
                + " + other 46 ms; queued 1.5 s", t.line());
        assertEquals(List.of(t.line(),
                "  OCI call: rotation   0, try 1, 1.2 s (failed)",
                "  OCI call: rotation   0, try 2, 5.0 s"), t.details());
    }

    @Test
    void summaryAddsUpStepsAndGivesCallStatistics() {
        Timings a = new Timings();
        a.ociMs = 6000;
        a.parseMs = 1000;
        a.totalMs = 7000;
        a.calls.add(new Timings.Call(0, 1, 6000, true));
        Timings b = new Timings();
        b.ociMs = 3000;
        b.waitMs = 1000;
        b.totalMs = 4000;
        b.queuedMs = 2000;
        b.calls.add(new Timings.Call(0, 1, 1000, false));
        b.calls.add(new Timings.Call(0, 2, 2000, true));
        assertEquals(List.of(
                "Time per step, added up over 2 receipts (11.0 s of receipt time in 8.0 s of wall time):",
                "  OCI calls          9.0 s   82%",
                "  Retry waits        1.0 s    9%",
                "  PDF rotation        0 ms    0%",
                "  Parsing            1.0 s    9%",
                "  Reading PDFs        0 ms    0%",
                "  Other               0 ms    0%",
                "  Queued             2.0 s  (waiting for a free worker, not in receipt time)",
                "OCI: 3 calls, 1 failed, answered in 4.0 s average, 2.0 s fastest, 6.0 s slowest"),
                Timings.summary(List.of(a, b), 8000));
    }

    @Test
    void formatSwitchesFromMillisecondsToSecondsAtOneSecond() {
        assertEquals("999 ms", Timings.fmt(999));
        assertEquals("1.0 s", Timings.fmt(1000));
        assertEquals("42.8 s", Timings.fmt(42_800));
    }
}
