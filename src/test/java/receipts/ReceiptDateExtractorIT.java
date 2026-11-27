package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.oracle.bmc.ConfigFileReader;
import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * End-to-end tests against real receipt PDFs. These call OCI Document Understanding
 * (one transaction per page), so they run with `mvn verify`, not `mvn test`.
 *
 * Needs:
 *   - OCI_COMPARTMENT_ID env var (compartment or tenancy OCID); tests are skipped without it
 *   - the PDFs in samples/ (git-ignored), or another folder via -Dreceipts.dir=...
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

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "receipt1.pdf,               2026-11-11",
        "receipt1-rotated-left.pdf,  2026-11-11",
        "receipt1-rotated-right.pdf, 2026-11-11",
        "receipt1-upside-down.pdf,   2026-11-11",
        "receipt2.pdf,               2026-11-12",
        "receipt2-rotated-left.pdf,  2026-11-12",
        "receipt2-rotated-right.pdf, 2026-11-12",
        "receipt2-upside-down.pdf,   2026-11-12",
        "receipt3.pdf,               2026-11-12",
        "receipt3-rotated-left.pdf,  2026-11-12",
        "receipt3-rotated-right.pdf, 2026-11-12",
        "receipt3-upside-down.pdf,   2026-11-12",
    })
    void extractsExpectedDate(String fileName, String expected) throws Exception {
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
        assertEquals(LocalDate.parse(expected), ex.date.orElse(null), "Parsed date for " + fileName);
    }
}
