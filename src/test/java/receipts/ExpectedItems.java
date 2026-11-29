package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * One row of {@code expected-items.csv}: {@code <file name>,<item count>,<items sum>,<subtotal>}, where
 * the item count includes discounts and the subtotal is empty when the receipt prints none. Real
 * receipts' file lives in the git-ignored {@code real-samples/}; {@code GenerateReceipts} writes one
 * for generated receipts.
 */
record ExpectedItems(String fileName, int count, BigDecimal sum, BigDecimal subtotal) {

    static List<ExpectedItems> read(Path csv) throws IOException {
        List<ExpectedItems> out = new ArrayList<>();
        for (String line : Files.readAllLines(csv)) {
            String row = line.strip();
            if (row.isEmpty() || row.startsWith("#")) {
                continue;
            }
            String[] p = row.split(",", -1);
            String sub = p.length > 3 ? p[3].strip() : "";
            out.add(new ExpectedItems(p[0].strip(), Integer.parseInt(p[1].strip()), new BigDecimal(p[2].strip()),
                    sub.isEmpty() ? null : new BigDecimal(sub)));
        }
        return out;
    }

    /** Checks count, sum, subtotal and the flag: BALANCED when the sum equals the subtotal, INCOMPLETE when none is printed. */
    void check(ItemFinder.Items got) {
        String where = " for " + fileName + " " + got.items + " notes=" + got.notes;
        assertEquals(count, got.items.size(), "item count" + where);
        assertEquals(0, sum.compareTo(got.itemsSum), "items sum " + got.itemsSum + " != " + sum + where);
        if (subtotal == null) {
            assertEquals(null, got.subtotal.orElse(null), "subtotal" + where);
            assertEquals(ItemFinder.Check.INCOMPLETE, got.check, "check" + where);
        } else {
            assertEquals(subtotal, got.subtotal.orElse(null), "subtotal" + where);
            if (sum.compareTo(subtotal) == 0) {
                assertEquals(ItemFinder.Check.BALANCED, got.check, "check" + where);
            }
        }
    }
}
