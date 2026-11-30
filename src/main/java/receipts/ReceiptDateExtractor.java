package receipts;

import com.oracle.bmc.ConfigFileReader;
import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.aidocument.model.AnalyzeDocumentDetails;
import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.aidocument.model.DocumentField;
import com.oracle.bmc.aidocument.model.DocumentKeyValueExtractionFeature;
import com.oracle.bmc.aidocument.model.DocumentTextExtractionFeature;
import com.oracle.bmc.aidocument.model.DocumentType;
import com.oracle.bmc.aidocument.model.FieldValue;
import com.oracle.bmc.aidocument.model.InlineDocumentDetails;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.Page;
import com.oracle.bmc.aidocument.model.ValueDate;
import com.oracle.bmc.aidocument.requests.AnalyzeDocumentRequest;
import com.oracle.bmc.aidocument.responses.AnalyzeDocumentResponse;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Usage: ReceiptDateExtractor <receipt.pdf | folder>... <compartment-ocid> [profile]
 *
 * Several PDFs (or a folder of them) run at the same time, up to {@code -Dreceipts.concurrency}
 * at once (see {@link BatchExtractor}). One progress line prints as each receipt finishes, then
 * the full results in input order and a summary.
 *
 * Sends the PDF inline to OCI Document Understanding (document type RECEIPT,
 * key-value + text extraction) in one analyzeDocument call. Returns the oldest date on
 * purchase-related OCR lines, cross-checked against the model's TransactionDate, which is
 * used alone only when the OCR text has no date (see {@link #choose}). If neither finds a
 * date, it resends the PDF rotated by 180, 90 and 270 degrees (one more transaction each)
 * until one does, since OCI can miss text on upside-down or sideways photos. A failed OCI
 * call is retried twice when the error can be temporary, then counts as "no date".
 * The same OCI result also gives the items and the subtotal ({@link ItemFinder}).
 * Auth and region come from ~/.oci/config.
 */
public final class ReceiptDateExtractor {

    public static void main(String[] args) throws Exception {
        int ocid = -1;
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("ocid1.")) {
                ocid = i;
                break;
            }
        }
        if (ocid < 1) {
            System.err.println("Usage: ReceiptDateExtractor <receipt.pdf | folder>... <compartment-ocid> [profile]");
            System.err.println("       -Dreceipts.concurrency=N runs up to N receipts at once (default "
                    + BatchExtractor.DEFAULT_CONCURRENCY + ")");
            System.exit(2);
        }
        List<Path> inputs = new ArrayList<>();
        for (int i = 0; i < ocid; i++) {
            inputs.add(Path.of(args[i]));
        }
        String compartmentId = args[ocid];
        String profile = args.length > ocid + 1 ? args[ocid + 1] : "DEFAULT";
        List<Path> pdfs = BatchExtractor.pdfsIn(inputs);
        int concurrency = BatchExtractor.concurrency();

        ConfigFileReader.ConfigFile config = ConfigFileReader.parseDefault(profile);
        ConfigFileAuthenticationDetailsProvider auth = new ConfigFileAuthenticationDetailsProvider(config);

        boolean many = pdfs.size() > 1;
        if (many) {
            System.out.printf("Running %d receipts, up to %d at once%n", pdfs.size(), concurrency);
        }
        long start = System.nanoTime();
        List<BatchExtractor.Result> results;
        try (AIServiceDocumentClient client = AIServiceDocumentClient.builder().build(auth)) {
            results = BatchExtractor.run(pdfs, concurrency, BatchExtractor.oci(client, compartmentId),
                    many ? BatchExtractor.printTo(System.out) : BatchExtractor.SILENT);
        }
        long wallMs = (System.nanoTime() - start) / 1_000_000;
        long seconds = Math.round(wallMs / 1000.0);
        if (many) {
            System.out.println();
            System.out.println("Details, in input order:");
            System.out.println();
        }

        int found = 0;
        int failed = 0;
        for (int i = 0; i < results.size(); i++) {
            if (i > 0) {
                System.out.println();
            }
            BatchExtractor.Result r = results.get(i);
            if (!r.ok()) {
                failed++;
                System.out.println("File:                  " + r.pdf().getFileName());
                System.out.println("Failed:                " + r.error());
                System.out.println("Time:                  " + Timings.fmt(r.workMs()) + "; queued " + Timings.fmt(r.queuedMs()));
                continue;
            }
            if (r.extraction().date.isPresent()) {
                found++;
            }
            print(r.pdf(), r.extraction());
        }
        System.out.println();
        BatchExtractor.timingSummary(results, wallMs).forEach(System.out::println);
        if (results.size() > 1) {
            System.out.println();
            System.out.printf("%d receipts, %d with a date, %d failed, %d s (up to %d at once)%n",
                    results.size(), found, failed, seconds, concurrency);
        }
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void print(Path pdf, Extraction ex) {
        System.out.println("File:                  " + pdf.getFileName());
        System.out.println("Model TransactionDate: " + (ex.rawModelDate == null ? "(none)" : ex.rawModelDate));
        System.out.println("Parsed date:           " + ex.date.map(LocalDate::toString).orElse("(not found)"));
        System.out.println("Source:                " + ex.source);
        System.out.println("OCI calls:             " + ex.calls);
        ex.errors.forEach(e -> System.out.println("OCI error:             " + e));
        System.out.println("Items:");
        ex.items.items.forEach(i -> System.out.println("  " + i));
        System.out.println("Items sum:             " + ex.items.itemsSum);
        System.out.println("Subtotal:              " + ex.items.subtotal.map(Object::toString).orElse("(not found)"));
        System.out.println("Check:                 " + ex.items.check
                + (ex.items.gap == null ? "" : " (subtotal - items = " + ex.items.gap + ")"));
        ex.items.notes.forEach(n -> System.out.println("Note:                  " + n));
        List<String> timing = ex.timings.details();
        System.out.println("Time:                  " + timing.get(0));
        timing.subList(1, timing.size()).forEach(l -> System.out.println("  " + l.strip()));
        if (ex.date.isEmpty()) {
            System.out.println("OCR lines:");
            ex.ocrLines.forEach(l -> System.out.println("  " + l));
        }
    }

    /** Orientations tried in order, relative to the PDF as given. 180 first: upside-down photos are the common case. */
    static final int[] ROTATIONS = {0, 180, 90, 270};

    /** Waits before each retry of a failed OCI call: 2 retries, so at most 3 requests per orientation. */
    static final long[] RETRY_WAITS_MS = {1_000, 3_000};

    /** One OCI analyzeDocument call. Production wraps the SDK client; tests return canned results. */
    @FunctionalInterface
    interface Analyzer {
        AnalyzeDocumentResult analyze(byte[] pdf) throws Exception;
    }

    /** How the extractor waits between retries. Tests pass a no-op. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    /**
     * Production waits: each wait plus up to half again at random, so receipts running in
     * parallel that get throttled together don't all retry at the same instant.
     */
    static final Sleeper JITTERED_SLEEP =
            ms -> Thread.sleep(ms + java.util.concurrent.ThreadLocalRandom.current().nextLong(ms / 2 + 1));

    static Extraction extractWithRotationRetry(
            AIServiceDocumentClient client, Path pdf, String compartmentId, DateFinder finder) throws Exception {
        long readStart = Timings.SYSTEM_CLOCK.getAsLong();
        byte[] bytes = Files.readAllBytes(pdf);
        long readMs = Timings.SYSTEM_CLOCK.getAsLong() - readStart;
        Extraction ex = extractWithRotationRetry(
                b -> analyze(client, b, compartmentId), bytes, finder, JITTERED_SLEEP, Timings.SYSTEM_CLOCK);
        ex.timings.readMs = readMs;
        ex.timings.totalMs += readMs;
        return ex;
    }

    /**
     * Tries each orientation in {@link #ROTATIONS} until one gives a date. A failed OCI call is
     * retried after each wait in {@link #RETRY_WAITS_MS} when the error can be temporary
     * (throttling, server or network errors); if it still fails, that orientation counts as
     * "no date" and the next one is tried. {@code calls} counts every OCI request, retries included.
     * When nothing is found, the result describes the original orientation.
     */
    static Extraction extractWithRotationRetry(Analyzer analyzer, byte[] original, DateFinder finder, Sleeper sleeper)
            throws java.io.IOException {
        return extractWithRotationRetry(analyzer, original, finder, sleeper, Timings.SYSTEM_CLOCK);
    }

    /** Same, timing each step with {@code clockMs} (milliseconds); see {@link Timings}. */
    static Extraction extractWithRotationRetry(
            Analyzer analyzer, byte[] original, DateFinder finder, Sleeper sleeper, java.util.function.LongSupplier clockMs)
            throws java.io.IOException {
        Timings t = new Timings();
        long start = clockMs.getAsLong();
        int calls = 0;
        List<String> errors = new ArrayList<>();
        Extraction first = null;
        for (int degrees : ROTATIONS) {
            long rotateStart = clockMs.getAsLong();
            byte[] pdf = degrees == 0 ? original : PdfRotation.rotate(original, degrees);
            t.rotateMs += clockMs.getAsLong() - rotateStart;
            AnalyzeDocumentResult result = null;
            for (int attempt = 0; ; attempt++) {
                calls++;
                long callStart = clockMs.getAsLong();
                try {
                    result = analyzer.analyze(pdf);
                    long ms = clockMs.getAsLong() - callStart;
                    t.ociMs += ms;
                    t.calls.add(new Timings.Call(degrees, attempt + 1, ms, true));
                    break;
                } catch (Exception e) {
                    long ms = clockMs.getAsLong() - callStart;
                    t.ociMs += ms;
                    t.calls.add(new Timings.Call(degrees, attempt + 1, ms, false));
                    errors.add("rotation " + degrees + ", attempt " + (attempt + 1) + ": " + describe(e));
                    if (attempt >= RETRY_WAITS_MS.length || !isRetryable(e)) {
                        break;
                    }
                    long waitStart = clockMs.getAsLong();
                    try {
                        sleeper.sleep(RETRY_WAITS_MS[attempt]);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    } finally {
                        t.waitMs += clockMs.getAsLong() - waitStart;
                    }
                }
            }
            Extraction ex;
            if (result != null) {
                long parseStart = clockMs.getAsLong();
                ex = extract(result, finder);
                t.parseMs += clockMs.getAsLong() - parseStart;
            } else {
                ex = new Extraction();
                ex.source = "OCI error";
            }
            if (first == null) {
                first = ex;
            }
            if (ex.date.isPresent()) {
                if (degrees != 0) {
                    ex.source += " (after rotating " + degrees + " degrees)";
                }
                ex.calls = calls;
                ex.errors = errors;
                t.totalMs = clockMs.getAsLong() - start;
                ex.timings = t;
                return ex;
            }
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
        first.calls = calls;
        first.errors = errors;
        t.totalMs = clockMs.getAsLong() - start;
        first.timings = t;
        return first; // nothing found; report what the original orientation gave
    }

    /** Throttling (429), server errors (5xx) and errors with no HTTP status (timeouts, network) can be temporary. */
    static boolean isRetryable(Exception e) {
        if (e instanceof com.oracle.bmc.model.BmcException b) {
            int status = b.getStatusCode();
            return status == 429 || status >= 500 || status <= 0;
        }
        return true;
    }

    private static String describe(Exception e) {
        if (e instanceof com.oracle.bmc.model.BmcException b) {
            return "HTTP " + b.getStatusCode() + " " + b.getServiceCode();
        }
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }

    static AnalyzeDocumentResult analyze(AIServiceDocumentClient client, Path pdf, String compartmentId)
            throws Exception {
        return analyze(client, Files.readAllBytes(pdf), compartmentId);
    }

    static AnalyzeDocumentResult analyze(AIServiceDocumentClient client, byte[] bytes, String compartmentId) {
        AnalyzeDocumentDetails details = AnalyzeDocumentDetails.builder()
                .compartmentId(compartmentId)
                .documentType(DocumentType.Receipt)
                .features(List.of(
                        DocumentKeyValueExtractionFeature.builder().build(),
                        DocumentTextExtractionFeature.builder().build()))
                .document(InlineDocumentDetails.builder().data(bytes).build())
                .build();

        AnalyzeDocumentResponse response = client.analyzeDocument(
                AnalyzeDocumentRequest.builder().analyzeDocumentDetails(details).build());
        return response.getAnalyzeDocumentResult();
    }

    /** What we found and where it came from. Log both for every receipt during the POC. */
    static final class Extraction {
        String rawModelDate;
        Optional<LocalDate> modelDate = Optional.empty();
        Optional<LocalDate> date = Optional.empty();
        String source = "none";
        List<String> ocrLines = new ArrayList<>();
        /** OCR lines OCI split in two and {@link Rows#overlapJoins} joined back; searched for dates only. */
        List<String> joinedLines = new ArrayList<>();
        /** OCI requests made, retries included. */
        int calls;
        /** OCI errors met along the way, one line each. */
        List<String> errors = new ArrayList<>();
        /** Where this receipt's time went; see {@link Timings}. */
        Timings timings = new Timings();
        /** Items, subtotal and the items-to-subtotal check, read from the same OCI result as the date. */
        ItemFinder.Items items = ItemFinder.find(List.of(), List.of(), List.of());
    }

    static Extraction extract(AnalyzeDocumentResult result, DateFinder finder) {
        Extraction ex = new Extraction();
        List<String> lines = ex.ocrLines;

        if (result.getPages() != null) {
            for (Page page : result.getPages()) {
                if (page.getDocumentFields() != null) {
                    for (DocumentField field : page.getDocumentFields()) {
                        if (field.getFieldLabel() != null
                                && "TransactionDate".equalsIgnoreCase(field.getFieldLabel().getName())
                                && ex.rawModelDate == null) {
                            ex.rawModelDate = field.getFieldValue() == null ? null : field.getFieldValue().getText();
                            ex.modelDate = fromFieldValue(field.getFieldValue(), finder);
                        }
                    }
                }
                if (page.getLines() != null) {
                    for (Line line : page.getLines()) {
                        lines.add(line.getText());
                    }
                    ex.joinedLines.addAll(Rows.overlapJoins(page.getLines()));
                }
            }
        }

        choose(ex, finder);
        ex.items = ItemFinder.find(result, lines);
        return ex;
    }

    /**
     * Picks the purchase date. The OCR text is the source of truth: the model's TransactionDate
     * can be a date that is not printed at all, or the later of two purchase dates (a card slip
     * after midnight). So the result is the oldest date on purchase-related OCR lines, and the
     * model's date is used only when the OCR text has no date.
     */
    static void choose(Extraction ex, DateFinder finder) {
        List<String> searched = new ArrayList<>(ex.ocrLines);
        searched.addAll(ex.joinedLines);
        List<LocalDate> printed = finder.purchaseDates(searched);
        Optional<LocalDate> oldest = printed.stream().min(LocalDate::compareTo);
        if (oldest.isPresent()) {
            ex.date = oldest;
            if (ex.modelDate.isEmpty()) {
                ex.source = "OCR text (no TransactionDate)";
            } else if (ex.modelDate.get().equals(oldest.get())) {
                ex.source = "OCR text, TransactionDate agrees";
            } else if (printed.contains(ex.modelDate.get())) {
                ex.source = "OCR text, older than TransactionDate " + ex.modelDate.get();
            } else {
                ex.source = "OCR text, TransactionDate " + ex.modelDate.get() + " not printed, ignored";
            }
        } else if (ex.modelDate.isPresent()) {
            ex.date = ex.modelDate;
            ex.source = "TransactionDate field (no date in OCR text)";
        } else {
            Optional<LocalDate> cutOff = finder.cutOffYearDates(searched).stream().min(LocalDate::compareTo);
            if (cutOff.isPresent()) {
                ex.date = cutOff;
                ex.source = "OCR text with the year cut off, completed as " + cutOff.get().getYear();
            }
        }
    }

    /** True when {@code text} holds {@code year} as a group of four digits, or of its last two digits. */
    static boolean showsYear(String text, int year) {
        String full = Integer.toString(year);
        String shortYear = String.format("%02d", year % 100);
        for (String group : text.split("\\D+")) {
            if (group.equals(full) || group.equals(shortYear)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<LocalDate> fromFieldValue(FieldValue value, DateFinder finder) {
        if (value == null) {
            return Optional.empty();
        }
        // The model's own text is in US order, so run it through DateFinder (applies the same sanity checks).
        Optional<LocalDate> fromText = finder.parse(value.getText());
        if (fromText.isPresent()) {
            return fromText;
        }
        if (value instanceof ValueDate vd && vd.getValue() != null) {
            LocalDate d = vd.getValue().toInstant().atZone(ZoneId.of("UTC")).toLocalDate();
            // OCI turns a cut-off year into a date anyway ("10-17-2" became 2002-10-17). Trust its date
            // only when its text shows the year, as four digits or the last two.
            String text = value.getText();
            if (text != null && !text.isBlank() && !showsYear(text, d.getYear())) {
                return Optional.empty();
            }
            return finder.parse(d.toString());
        }
        return Optional.empty();
    }
}
