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
 *   - the PDFs and expected-dates.csv in samples/ (git-ignored), or another folder via -Dreceipts.dir=...
 * A missing PDF is skipped, not failed.
 */
class ReceiptDateExtractorIT {

    private static AIServiceDocumentClient client;
    private static String compartmentId;
    private static Path receiptsDir;

    @BeforeAll
    static void setUp() throws Exception {
        compartmentId = System.getenv("OCI_COMPARTMENT_ID");
        receiptsDir = Path.of(System.getProperty("receipts.dir", "samples"));
        if (compartmentId == null || compartmentId.isBlank()) {
            return;
        }
        ConfigFileReader.ConfigFile config =
                ConfigFileReader.parseDefault(System.getProperty("oci.profile", "DEFAULT"));
        client = AIServiceDocumentClient.builder().build(new ConfigFileAuthenticationDetailsProvider(config));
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

        ReceiptDateExtractor.Extraction ex =
                ReceiptDateExtractor.extractWithRotationRetry(client, pdf, compartmentId, new DateFinder());

        System.out.printf("%-28s model=%s parsed=%s calls=%d source=%s%n",
                fileName, ex.rawModelDate, ex.date.orElse(null), ex.calls, ex.source);
        if (ex.date.isEmpty()) {
            ex.ocrLines.forEach(l -> System.out.println("    OCR: " + l));
        }
        assertEquals(expected, ex.date.orElse(null), "Parsed date for " + fileName);
    }
}
