package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.oracle.bmc.ConfigFileReader;
import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * End-to-end tests against real receipt PDFs. These call OCI Document Understanding
 * (one transaction per page), so they run with `mvn verify`, not `mvn test`.
 *
 * Needs:
 *   - OCI_COMPARTMENT_ID env var (compartment or tenancy OCID); tests are skipped without it
 *   - the PDFs and expected-dates.csv in real-samples/ (git-ignored), or another folder via -Dreceipts.dir=...
 * A missing PDF is skipped, not failed.
 *
 * Items and subtotal are checked against {@code expected-items.csv} in the same folder, when it exists.
 * Each PDF is sent to OCI once per run: before the tests, every PDF named in either file is run
 * in parallel (up to {@code -Dreceipts.concurrency}, default 4), and the date and items tests check
 * the stored results. Each receipt's time per step (OCI calls, rotation, waits, parsing) and the
 * batch totals print too; see {@link Timings}. A progress line prints as each receipt finishes; the tests' own lines then
 * follow in file order, however the OCI calls finished.
 */
class ReceiptDateExtractorIT {

    private static AIServiceDocumentClient client;
    private static String compartmentId;
    private static Path receiptsDir;
    private static final java.util.Map<String, BatchExtractor.Result> RESULTS = new java.util.HashMap<>();

    @BeforeAll
    static void setUp() throws Exception {
        compartmentId = System.getenv("OCI_COMPARTMENT_ID");
        receiptsDir = Path.of(System.getProperty("receipts.dir", "real-samples"));
        if (compartmentId == null || compartmentId.isBlank()) {
            return;
        }
        ConfigFileReader.ConfigFile config =
                ConfigFileReader.parseDefault(System.getProperty("oci.profile", "DEFAULT"));
        client = AIServiceDocumentClient.builder().build(new ConfigFileAuthenticationDetailsProvider(config));
        runAllInParallel();
    }

    /** Sends every PDF named in the CSVs (and present) to OCI, up to receipts.concurrency at once. */
    private static void runAllInParallel() throws Exception {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        Path dates = receiptsDir.resolve("expected-dates.csv");
        if (Files.exists(dates)) {
            for (String line : Files.readAllLines(dates)) {
                String trimmed = line.strip();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    names.add(trimmed.split(",")[0].strip());
                }
            }
        }
        Path items = receiptsDir.resolve("expected-items.csv");
        if (Files.exists(items)) {
            ExpectedItems.read(items).forEach(e -> names.add(e.fileName()));
        }
        List<Path> pdfs = names.stream().map(receiptsDir::resolve).filter(Files::exists).toList();
        int concurrency = BatchExtractor.concurrency();
        System.out.printf("Running %d receipts through OCI, up to %d at once%n", pdfs.size(), concurrency);
        long start = System.nanoTime();
        for (BatchExtractor.Result r : BatchExtractor.run(pdfs, concurrency,
                BatchExtractor.oci(client, compartmentId), BatchExtractor.printTo(System.out))) {
            RESULTS.put(r.pdf().toString(), r);
        }
        long wallMs = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("Ran %d receipts through OCI in %.1f s, up to %d at once%n",
                pdfs.size(), wallMs / 1000.0, concurrency);
        List<BatchExtractor.Result> inOrder = pdfs.stream().map(p -> RESULTS.get(p.toString())).toList();
        BatchExtractor.timingSummary(inOrder, wallMs).forEach(System.out::println);
    }

    @AfterAll
    static void tearDown() {
        if (client != null) {
            client.close();
        }
    }

    /**
     * One dynamic test per row of {@code expected-dates.csv} in the receipts folder:
     * {@code <file name>,<yyyy-MM-dd>}. The file lives next to the PDFs, so the real
     * receipts' dates never reach the repo. Blank lines and lines starting with # are ignored.
     */
    @TestFactory
    Stream<DynamicTest> extractsExpectedDate() throws Exception {
        Path csv = receiptsDir.resolve("expected-dates.csv");
        if (!Files.exists(csv)) {
            return Stream.of(DynamicTest.dynamicTest("expected-dates.csv",
                    () -> assumeTrue(false, "Missing " + csv.toAbsolutePath())));
        }
        List<DynamicTest> tests = new ArrayList<>();
        for (String line : Files.readAllLines(csv)) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split(",");
            String fileName = parts[0].strip();
            LocalDate expected = LocalDate.parse(parts[1].strip());
            tests.add(DynamicTest.dynamicTest(fileName + " -> " + expected,
                    () -> checkReceipt(fileName, expected)));
        }
        return tests.stream();
    }

    private static void checkReceipt(String fileName, LocalDate expected) throws Exception {
        assumeTrue(client != null, "Set OCI_COMPARTMENT_ID to run real-receipt tests");
        Path pdf = receiptsDir.resolve(fileName);
        assumeTrue(Files.exists(pdf), "Missing " + pdf.toAbsolutePath());

        ReceiptDateExtractor.Extraction ex = extraction(pdf);

        System.out.printf("%-28s model=%s parsed=%s calls=%d source=%s%n",
                fileName, ex.rawModelDate, ex.date.orElse(null), ex.calls, ex.source);
        if (ex.date.isEmpty()) {
            ex.ocrLines.forEach(l -> System.out.println("    OCR: " + l));
        }
        assertEquals(expected, ex.date.orElse(null), "Parsed date for " + fileName);
    }

    @TestFactory
    Stream<DynamicTest> extractsExpectedItems() throws Exception {
        Path csv = receiptsDir.resolve("expected-items.csv");
        if (!Files.exists(csv)) {
            return Stream.of(DynamicTest.dynamicTest("expected-items.csv",
                    () -> assumeTrue(false, "Missing " + csv.toAbsolutePath())));
        }
        return ExpectedItems.read(csv).stream().map(expected -> DynamicTest.dynamicTest(
                expected.fileName() + " -> " + expected.count() + " items, subtotal " + expected.subtotal(), () -> {
                    assumeTrue(client != null, "Set OCI_COMPARTMENT_ID to run real-receipt tests");
                    Path pdf = receiptsDir.resolve(expected.fileName());
                    assumeTrue(Files.exists(pdf), "Missing " + pdf.toAbsolutePath());
                    ItemFinder.Items items = extraction(pdf).items;
                    System.out.printf("%-28s items=%d sum=%s subtotal=%s check=%s%n", expected.fileName(),
                            items.items.size(), items.itemsSum, items.subtotal.orElse(null), items.check);
                    expected.check(items);
                }));
    }

    /** The stored result for a PDF, shared by the date and items tests. */
    private static ReceiptDateExtractor.Extraction extraction(Path pdf) throws Exception {
        BatchExtractor.Result r = RESULTS.get(pdf.toString());
        if (r == null) {
            throw new IllegalStateException("No OCI result for " + pdf + " (not run before the tests)");
        }
        if (!r.ok()) {
            throw r.error();
        }
        return r.extraction();
    }
}
