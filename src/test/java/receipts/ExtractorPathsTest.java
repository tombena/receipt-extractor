package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.aidocument.model.DocumentField;
import com.oracle.bmc.aidocument.model.FieldLabel;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.Page;
import com.oracle.bmc.aidocument.model.ValueDate;
import com.oracle.bmc.model.BmcException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Every path through {@link ReceiptDateExtractor#extractWithRotationRetry}, offline: OCI is
 * replaced by a scripted {@link ReceiptDateExtractor.Analyzer} that returns canned results or
 * throws, and waits are recorded instead of slept.
 *
 * The model: each orientation (0, 180, 90, 270) ends in one {@link Outcome}. A path is a run of
 * "no date" outcomes, then either one "date" outcome or the end of the orientations. All
 * 6 x (1 + 4 + 16 + 64) + 4^4 = 766 paths are generated and checked against the same oracle.
 */
class ExtractorPathsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    private static final LocalDate PURCHASE = LocalDate.of(2026, 3, 4);
    /** The orientations the extractor must try, in this order (written out, not read from the code under test). */
    private static final int[] ORDER = {0, 180, 90, 270};
    private static byte[] pdf;

    @BeforeAll
    static void blankPdf() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            pdf = out.toByteArray();
        }
    }

    // ---- the model: what one orientation's OCI call(s) can end in

    enum Outcome {
        // a date is found
        OCR_AND_MODEL_AGREE(true, 1, 0),
        OCR_OLDER_THAN_MODEL(true, 1, 0),
        MODEL_DATE_NOT_PRINTED(true, 1, 0),
        OCR_ONLY(true, 1, 0),
        MODEL_ONLY(true, 1, 0),
        THROTTLED_ONCE_THEN_OCR(true, 2, 1),
        // no date: the extractor moves on to the next orientation
        NOTHING(false, 1, 0),
        ONLY_UNRELATED_DATES(false, 1, 0),
        SERVER_ERROR_THREE_TIMES(false, 3, 3),
        BAD_REQUEST(false, 1, 1);

        final boolean findsDate;
        final int requests;
        final int errors;

        Outcome(boolean findsDate, int requests, int errors) {
            this.findsDate = findsDate;
            this.requests = requests;
            this.errors = errors;
        }

        /** What OCI does for this outcome, one entry per request: a result, or an exception to throw. */
        List<Object> script() {
            return switch (this) {
                case OCR_AND_MODEL_AGREE -> List.of(result("03/04/2026", PURCHASE, "Date 03/04/2026 7:15 PM"));
                case OCR_OLDER_THAN_MODEL -> List.of(result("03/05/2026", PURCHASE.plusDays(1),
                        "11:52 PM  03/04/2026", "Date      03/05/2026", "Time        00:04:10"));
                case MODEL_DATE_NOT_PRINTED -> List.of(result("05'11", LocalDate.of(2026, 5, 11), "Wed Mar 4, 2026"));
                case OCR_ONLY -> List.of(result(null, null, "03/04/26 7:15p"));
                case MODEL_ONLY -> List.of(result("03/04/2026", PURCHASE, "Thank You!", "TOTAL 12.00"));
                case THROTTLED_ONCE_THEN_OCR -> List.of(error(429), result(null, null, "2026-03-04 19:15"));
                case NOTHING -> List.of(result(null, null, "Thank You!", "TOTAL 12.00"));
                case ONLY_UNRELATED_DATES -> List.of(result(null, null, "Rewards member since 06/02/2021",
                        "Valid thru 04/30/2026"));
                case SERVER_ERROR_THREE_TIMES -> List.of(error(503), error(503), error(503));
                case BAD_REQUEST -> List.of(error(400));
            };
        }

        /** Waits the extractor should make: one before each retry. */
        List<Long> waits() {
            return switch (this) {
                case THROTTLED_ONCE_THEN_OCR -> List.of(1_000L);
                case SERVER_ERROR_THREE_TIMES -> List.of(1_000L, 3_000L);
                default -> List.of();
            };
        }
    }

    // ---- generated paths

    @TestFactory
    Stream<DynamicTest> everyPath() {
        List<Outcome> noDate = Stream.of(Outcome.values()).filter(o -> !o.findsDate).toList();
        List<Outcome> date = Stream.of(Outcome.values()).filter(o -> o.findsDate).toList();
        List<List<Outcome>> paths = new ArrayList<>();
        for (int k = 0; k < ORDER.length; k++) {
            for (List<Outcome> prefix : sequences(noDate, k)) {
                for (Outcome last : date) {
                    List<Outcome> p = new ArrayList<>(prefix);
                    p.add(last);
                    paths.add(p);
                }
            }
        }
        paths.addAll(sequences(noDate, ORDER.length));
        assertEquals(766, paths.size());
        return paths.stream().map(p -> DynamicTest.dynamicTest(p.toString(), () -> check(p)));
    }

    private static List<List<Outcome>> sequences(List<Outcome> alphabet, int length) {
        List<List<Outcome>> out = new ArrayList<>();
        out.add(List.of());
        for (int i = 0; i < length; i++) {
            List<List<Outcome>> next = new ArrayList<>();
            for (List<Outcome> s : out) {
                for (Outcome o : alphabet) {
                    List<Outcome> n = new ArrayList<>(s);
                    n.add(o);
                    next.add(n);
                }
            }
            out = next;
        }
        return out;
    }

    /** The oracle: what the extractor must return for a path, and which requests and waits it must make. */
    private static void check(List<Outcome> path) throws Exception {
        Script script = new Script();
        List<Integer> expectedRotations = new ArrayList<>();
        List<Long> expectedWaits = new ArrayList<>();
        int expectedErrors = 0;
        for (int i = 0; i < path.size(); i++) {
            Outcome o = path.get(i);
            script.steps.addAll(o.script());
            for (int r = 0; r < o.requests; r++) {
                expectedRotations.add(ORDER[i]);
            }
            expectedWaits.addAll(o.waits());
            expectedErrors += o.errors;
        }

        ReceiptDateExtractor.Extraction ex = script.run();

        Outcome last = path.get(path.size() - 1);
        boolean found = last.findsDate;
        assertEquals(found ? Optional.of(PURCHASE) : Optional.empty(), ex.date, "date");
        assertEquals(expectedRotations.size(), ex.calls, "calls");
        assertEquals(expectedRotations, script.rotationsSent, "orientations sent, in order");
        assertEquals(expectedWaits, script.waits, "waits");
        assertEquals(expectedErrors, ex.errors.size(), "errors: " + ex.errors);
        assertTrue(script.steps.isEmpty(), "every scripted OCI response was used");
        if (found && path.size() > 1) {
            int degrees = ORDER[path.size() - 1];
            assertTrue(ex.source.endsWith("(after rotating " + degrees + " degrees)"), ex.source);
        } else {
            assertFalse(ex.source.contains("after rotating"), ex.source);
        }
        if (!found) {
            Outcome firstOutcome = path.get(0);
            boolean firstFailed = firstOutcome == Outcome.SERVER_ERROR_THREE_TIMES || firstOutcome == Outcome.BAD_REQUEST;
            assertEquals(firstFailed ? "OCI error" : "none", ex.source, "not-found result describes the original orientation");
        }
    }

    // ---- named scenarios, for reading

    @Test
    void uprightReceiptNeedsOneCall() throws Exception {
        Script s = new Script(result("03/04/2026", PURCHASE, "Date 03/04/2026"));
        var ex = s.run();
        assertEquals(PURCHASE, ex.date.orElseThrow());
        assertEquals(1, ex.calls);
        assertEquals(List.of(0), s.rotationsSent);
    }

    @Test
    void upsideDownReceiptIsFoundOnTheSecondCall() throws Exception {
        Script s = new Script(result(null, null, "q!0Z/v0/E0"), result(null, null, "03/04/2026"));
        var ex = s.run();
        assertEquals(PURCHASE, ex.date.orElseThrow());
        assertEquals(List.of(0, 180), s.rotationsSent);
        assertTrue(ex.source.endsWith("(after rotating 180 degrees)"), ex.source);
    }

    @Test
    void throttlingIsRetriedAfterAWait() throws Exception {
        Script s = new Script(error(429), result(null, null, "03/04/2026"));
        var ex = s.run();
        assertEquals(PURCHASE, ex.date.orElseThrow());
        assertEquals(2, ex.calls);
        assertEquals(List.of(1_000L), s.waits);
        assertEquals(List.of(0, 0), s.rotationsSent, "the retry resends the same orientation");
    }

    @Test
    void badRequestIsNotRetriedButRotationsContinue() throws Exception {
        Script s = new Script(error(400), result(null, null, "03/04/2026"));
        var ex = s.run();
        assertEquals(PURCHASE, ex.date.orElseThrow());
        assertEquals(List.of(0, 180), s.rotationsSent);
        assertEquals(List.of(), s.waits);
        assertTrue(ex.errors.get(0).contains("HTTP 400"), ex.errors.toString());
    }

    @Test
    void networkErrorWithoutHttpStatusIsRetried() throws Exception {
        Script s = new Script(new RuntimeException("connection reset"), result(null, null, "03/04/2026"));
        assertEquals(PURCHASE, s.run().date.orElseThrow());
        assertEquals(List.of(1_000L), s.waits);
    }

    @Test
    void nothingFoundAfterFourOrientations() throws Exception {
        Script s = new Script(result(null, null, "TOTAL 9.99"), result(null, null), result(null, null), result(null, null));
        var ex = s.run();
        assertTrue(ex.date.isEmpty());
        assertEquals(4, ex.calls);
        assertEquals(List.of(0, 180, 90, 270), s.rotationsSent);
        assertEquals(List.of("TOTAL 9.99"), ex.ocrLines, "reports the original orientation's text");
    }

    @Test
    void worstCaseIsTwelveRequests() throws Exception {
        Script s = new Script();
        for (int i = 0; i < 12; i++) {
            s.steps.add(error(503));
        }
        var ex = s.run();
        assertTrue(ex.date.isEmpty());
        assertEquals(12, ex.calls);
        assertEquals(12, ex.errors.size());
        assertEquals(List.of(1_000L, 3_000L, 1_000L, 3_000L, 1_000L, 3_000L, 1_000L, 3_000L), s.waits);
    }

    @Test
    void interruptedWaitStopsTheExtraction() throws Exception {
        Script s = new Script(error(503), result(null, null, "03/04/2026"));
        s.interruptOnSleep = true;
        try {
            var ex = s.run();
            assertTrue(ex.date.isEmpty());
            assertEquals(1, ex.calls);
        } finally {
            Thread.interrupted(); // clear the flag for other tests
        }
    }

    /** Known limit, kept on purpose: a plausible but wrong date on the first call stops the rotations. */
    @Test
    void aWrongButPlausibleDateStopsTheRotations() throws Exception {
        // garbled upside-down text that happens to parse as a date, then the right reading
        Script s = new Script(result(null, null, "11/02/2026"), result(null, null, "03/04/2026"));
        var ex = s.run();
        assertEquals(LocalDate.of(2026, 11, 2), ex.date.orElseThrow());
        assertEquals(1, ex.calls);
    }

    // ---- helpers

    /** Plays scripted OCI responses in order, and records what the extractor sent and how long it waited. */
    private static final class Script {
        final Deque<Object> steps = new ArrayDeque<>();
        final List<Integer> rotationsSent = new ArrayList<>();
        final List<Long> waits = new ArrayList<>();
        boolean interruptOnSleep;

        Script(Object... steps) {
            this.steps.addAll(List.of(steps));
        }

        ReceiptDateExtractor.Extraction run() throws IOException {
            return ReceiptDateExtractor.extractWithRotationRetry(bytes -> {
                try (PDDocument doc = Loader.loadPDF(bytes)) {
                    rotationsSent.add(doc.getPage(0).getRotation());
                }
                Object next = steps.poll();
                if (next == null) {
                    throw new AssertionError("unexpected extra OCI call");
                }
                if (next instanceof Exception e) {
                    throw e;
                }
                return (AnalyzeDocumentResult) next;
            }, pdf, new DateFinder(true, TODAY), millis -> {
                waits.add(millis);
                if (interruptOnSleep) {
                    throw new InterruptedException();
                }
            });
        }
    }

    private static AnalyzeDocumentResult result(String modelText, LocalDate modelValue, String... lines) {
        Page.Builder page = Page.builder().pageNumber(1)
                .lines(Stream.of(lines).map(t -> Line.builder().text(t).build()).toList());
        if (modelText != null || modelValue != null) {
            ValueDate.Builder v = ValueDate.builder().text(modelText);
            if (modelValue != null) {
                v.value(Date.from(modelValue.atStartOfDay(ZoneOffset.UTC).toInstant()));
            }
            page.documentFields(List.of(DocumentField.builder()
                    .fieldType(DocumentField.FieldType.KeyValue)
                    .fieldLabel(FieldLabel.builder().name("TransactionDate").build())
                    .fieldValue(v.build())
                    .build()));
        }
        return AnalyzeDocumentResult.builder().pages(List.of(page.build())).build();
    }

    private static BmcException error(int status) {
        return new BmcException(status, status == 429 ? "TooManyRequests" : "ServiceError", "scripted", "test-request");
    }
}
