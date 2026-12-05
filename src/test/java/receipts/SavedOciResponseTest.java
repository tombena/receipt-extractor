package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import receipts.ItemFinder.Items;
import receipts.ItemFinder.ReceiptItem;

/**
 * Real OCI responses for generated receipts (no personal data), saved by {@link DumpOciResult} into
 * {@code src/test/resources/oci/}, replayed offline.
 */
class SavedOciResponseTest {

    private static Items items(String name) throws Exception {
        return ReceiptDateExtractor.extract(
                DumpOciResult.readResult(Path.of("src/test/resources/oci", name)), new DateFinder()).items;
    }

    /**
     * Generated case 3 of seed 42, photographed upside down. OCI lists its lines bottom-up with each
     * price before its label, leaves out "Brownie Sundae 8.00" and the discount, and gives the
     * "2 @ 11.50" item no name. Printed: Club Sandwich / 2 @ 11.50 23.00, Club Sandwich 11.50,
     * House Burger 14.50, Brownie Sundae 8.00, Instant Savings (0.50); no subtotal.
     */
    @Test
    void upsideDownReceiptWithItemsOciMissed() throws Exception {
        Items r = items("generated-case-003-upside-down.json");
        List<String> names = r.items.stream().map(ReceiptItem::name).toList();
        assertEquals(List.of("Club Sandwich", "Club Sandwich", "House Burger", "Brownie Sundae", "Instant Savings"),
                names, r.notes.toString());
        assertEquals(new BigDecimal("-0.50"), r.items.get(4).lineTotal());
        assertEquals(new BigDecimal("2"), r.items.get(0).quantity());
        assertEquals(new BigDecimal("11.50"), r.items.get(0).unitPrice());
        assertEquals(new BigDecimal("56.50"), r.itemsSum);
        assertEquals(Optional.empty(), r.subtotal);
        assertEquals(ItemFinder.Check.INCOMPLETE, r.check);
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("Brownie Sundae") && n.contains("did not list")));
    }

    /**
     * Generated demo case 5 of seed 42, photographed sideways. OCI names one item ("Brownie Sundae")
     * with no amount and lists nothing else, so every item comes from the printed rows. Printed:
     * Brownie Sundae 8.00, Iced Tea 3.25, Spicy Miso Ramen 16.00, Draft IPA 7.00, Member Savings -2.00,
     * Subtotal 32.25.
     */
    @Test
    void itemsComeFromThePrintedRowsWhenOciGivesNoAmounts() throws Exception {
        Items r = items("generated-demo-005-no-item-amounts.json");
        assertEquals(List.of("Brownie Sundae", "Iced Tea", "Spicy Miso Ramen", "Draft IPA", "Member Savings"),
                r.items.stream().map(ReceiptItem::name).toList(), r.notes.toString());
        assertEquals(new BigDecimal("32.25"), r.itemsSum);
        assertEquals(ItemFinder.Check.BALANCED, r.check);
    }

    /**
     * Generated demo case 15 of seed 42, photographed sideways at an angle: the price column sits a
     * whole row above its labels, and the line boxes are taller than the row pitch. OCI's OCR also
     * drops the "Spicy Miso Ramen 16.00" line and the minus of "Instant Savings 0.50-", so the two
     * items left must still be paired right: 1/2 lb Burger 13.50 and Instant Savings -0.50.
     */
    @Test
    void priceColumnOneRowOffIsPairedWithTheRightLabels() throws Exception {
        Items r = items("generated-demo-015-skewed-price-column.json");
        assertEquals(List.of(new BigDecimal("13.50"), new BigDecimal("-0.50")),
                r.items.stream().map(ReceiptItem::lineTotal).toList(), r.items.toString());
        assertEquals(ItemFinder.Check.INCOMPLETE, r.check);
    }

    /**
     * Generated demo2 case 14 of seed 42, crumpled and sideways. The OCR reads "Date: 10-17-2026" as
     * "10-17-2" and OCI turns that into 2002-10-17; it reads the line total 12.98 as "12" and OCI gives
     * 12.00, while "2 @ 6.49" is readable.
     */
    @Test
    void cutOffYearAndMisreadLineTotal() throws Exception {
        ReceiptDateExtractor.Extraction ex = ReceiptDateExtractor.extract(
                DumpOciResult.readResult(Path.of("src/test/resources/oci", "generated-demo2-014-cut-off-year.json")),
                new DateFinder(true, java.time.LocalDate.of(2026, 11, 30)));
        assertEquals(Optional.of(java.time.LocalDate.of(2026, 10, 17)), ex.date, ex.source);
        assertEquals(List.of(new BigDecimal("12.98"), new BigDecimal("2.49"), new BigDecimal("-1.00")),
                ex.items.items.stream().map(ReceiptItem::lineTotal).toList(), ex.items.notes.toString());
        assertEquals(ItemFinder.Check.BALANCED, ex.items.check);
    }
}
