package receipts.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import receipts.DateFinder;
import receipts.gen.ReceiptContent.GroundTruth;
import receipts.gen.ReceiptContent.PrintedDate;

/**
 * Free, offline tier of the model-based tests: generated receipt text goes straight into
 * {@link DateFinder}, as if OCR were perfect. No OCI calls, so it covers many cases.
 */
class GeneratedTextDateTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    private static final int SEEDS_PER_CASE = 5;

    @Test
    void groundTruthIsConsistent() {
        for (ReceiptContent r : all()) {
            GroundTruth t = r.truth();
            assertEquals(t.subtotal().add(t.tax()).add(t.surcharge()).add(t.tip()), t.total(), "total arithmetic");
            assertEquals(t.items().stream().map(ReceiptContent.Item::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add)
                    .compareTo(t.subtotal()), 0, "items add up to the subtotal");
            assertTrue(!t.expectedDate().isAfter(TODAY), "expected date not in the future");
            assertTrue(t.dates().stream().anyMatch(d -> d.role().equals("purchase") && d.date().equals(t.expectedDate())));
            for (PrintedDate d : t.dates()) {
                assertTrue(r.textLines().stream().anyMatch(l -> l.contains(d.text())), "printed: " + d.text());
            }
            assertTrue(t.total().compareTo(BigDecimal.ZERO) > 0);
        }
    }

    @Test
    void dateFinderReturnsTheExpectedDate() {
        DateFinder finder = new DateFinder(true, TODAY);
        List<ReceiptContent> receipts = all();
        Map<String, Integer> failuresByValue = new TreeMap<>();
        List<String> examples = new ArrayList<>();
        int failures = 0;
        for (ReceiptContent r : receipts) {
            LocalDate expected = r.truth().expectedDate();
            LocalDate actual = finder.find(r.textLines()).orElse(null);
            if (!expected.equals(actual)) {
                failures++;
                r.truth().variables().forEach((k, v) -> {
                    if (k.startsWith("date") || k.startsWith("time") || k.equals("decoy")) {
                        failuresByValue.merge(k + "=" + v, 1, Integer::sum);
                    }
                });
                if (examples.size() < 8) {
                    examples.add("seed " + r.truth().seed() + ": expected " + expected + ", got " + actual
                            + " " + r.truth().variables());
                }
            }
        }
        StringBuilder msg = new StringBuilder()
                .append(failures).append(" of ").append(receipts.size()).append(" generated receipts gave the wrong date.\n")
                .append("Failures by variable value (a value that appears in every failure is the likely cause):\n");
        failuresByValue.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(12)
                .forEach(e -> msg.append("  ").append(e.getKey()).append(": ").append(e.getValue()).append('\n'));
        msg.append("Examples:\n");
        examples.forEach(e -> msg.append("  ").append(e).append('\n'));
        assertEquals(0, failures, msg.toString());
    }

    private static List<ReceiptContent> all() {
        List<ReceiptContent> out = new ArrayList<>();
        List<ReceiptCase> cases = GenerateReceipts.cases(42);
        for (int k = 0; k < cases.size(); k++) {
            for (int s = 0; s < SEEDS_PER_CASE; s++) {
                out.add(ContentGenerator.generate(cases.get(k), 1000L * k + s, TODAY));
            }
        }
        return out;
    }
}
