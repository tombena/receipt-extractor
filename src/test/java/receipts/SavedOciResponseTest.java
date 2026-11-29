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
}
