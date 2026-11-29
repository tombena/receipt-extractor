package receipts;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Runs the extractor on OCI responses saved from real receipts by {@link DumpOciResult}, offline:
 * no OCI call, so it is part of {@code mvn test}. Reads {@code expected-items.csv} and the
 * {@code oci-raw/<name>.json} captures in {@code real-samples/} (git-ignored), or the folder given
 * with {@code -Dreceipts.dir=...}. Skipped when they are missing, as on a fresh clone.
 */
class RealCapturesTest {

    @TestFactory
    Stream<DynamicTest> savedResponsesGiveExpectedItems() throws Exception {
        Path dir = Path.of(System.getProperty("receipts.dir", "real-samples"));
        Path csv = dir.resolve("expected-items.csv");
        if (!Files.exists(csv)) {
            return Stream.of(DynamicTest.dynamicTest("expected-items.csv",
                    () -> assumeTrue(false, "Missing " + csv.toAbsolutePath())));
        }
        return ExpectedItems.read(csv).stream().map(expected -> {
            String name = expected.fileName().replaceFirst("(?i)\\.pdf$", "");
            Path json = dir.resolve("oci-raw").resolve(name + ".json");
            return DynamicTest.dynamicTest(name, () -> {
                assumeTrue(Files.exists(json), "No saved OCI response " + json);
                AnalyzeDocumentResult result = DumpOciResult.readResult(json);
                ItemFinder.Items items = ReceiptDateExtractor.extract(result, new DateFinder()).items;
                System.out.printf("%-12s items=%d sum=%s subtotal=%s check=%s notes=%s%n", name, items.items.size(),
                        items.itemsSum, items.subtotal.orElse(null), items.check, items.notes);
                expected.check(items);
            });
        });
    }
}
