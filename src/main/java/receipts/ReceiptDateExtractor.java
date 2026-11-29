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
 * Usage: ReceiptDateExtractor <receipt.pdf> <compartment-ocid> [profile]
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
        if (args.length < 2) {
            System.err.println("Usage: ReceiptDateExtractor <receipt.pdf> <compartment-ocid> [profile]");
            System.exit(2);
        }
        Path pdf = Path.of(args[0]);
        String compartmentId = args[1];
        String profile = args.length > 2 ? args[2] : "DEFAULT";

        ConfigFileReader.ConfigFile config = ConfigFileReader.parseDefault(profile);
        ConfigFileAuthenticationDetailsProvider auth = new ConfigFileAuthenticationDetailsProvider(config);

        try (AIServiceDocumentClient client = AIServiceDocumentClient.builder().build(auth)) {
            Extraction ex = extractWithRotationRetry(client, pdf, compartmentId, new DateFinder());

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
            if (ex.date.isEmpty()) {
                System.out.println("OCR lines:");
                ex.ocrLines.forEach(l -> System.out.println("  " + l));
            }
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

    static Extraction extractWithRotationRetry(
            AIServiceDocumentClient client, Path pdf, String compartmentId, DateFinder finder) throws Exception {
        return extractWithRotationRetry(
                bytes -> analyze(client, bytes, compartmentId), Files.readAllBytes(pdf), finder, Thread::sleep);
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
        int calls = 0;
        List<String> errors = new ArrayList<>();
        Extraction first = null;
        for (int degrees : ROTATIONS) {
            byte[] pdf = degrees == 0 ? original : PdfRotation.rotate(original, degrees);
            AnalyzeDocumentResult result = null;
            for (int attempt = 0; ; attempt++) {
                calls++;
                try {
                    result = analyzer.analyze(pdf);
                    break;
                } catch (Exception e) {
                    errors.add("rotation " + degrees + ", attempt " + (attempt + 1) + ": " + describe(e));
                    if (attempt >= RETRY_WAITS_MS.length || !isRetryable(e)) {
                        break;
                    }
                    try {
                        sleeper.sleep(RETRY_WAITS_MS[attempt]);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            Extraction ex;
            if (result != null) {
                ex = extract(result, finder);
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
                return ex;
            }
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
        first.calls = calls;
        first.errors = errors;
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
        /** OCI requests made, retries included. */
        int calls;
        /** OCI errors met along the way, one line each. */
        List<String> errors = new ArrayList<>();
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
        List<LocalDate> printed = finder.purchaseDates(ex.ocrLines);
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
        }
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
            return finder.parse(d.toString());
        }
        return Optional.empty();
    }
}
