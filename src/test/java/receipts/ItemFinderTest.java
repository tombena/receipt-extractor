package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import receipts.ItemFinder.Check;
import receipts.ItemFinder.Items;
import receipts.ItemFinder.OciItem;
import receipts.ItemFinder.ReceiptItem;

/** The items-to-subtotal logic on invented receipts, offline. Each test is one layout seen or expected in the US. */
class ItemFinderTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static OciItem item(String name, String total) {
        return new OciItem(name, null, null, total);
    }

    @Test
    void itemsMatchTheSubtotal() {
        Items r = ItemFinder.find(
                List.of(item("Noodle Bowl", "14.25"), item("Iced Tea", "3.10")),
                List.of("17.35"),
                List.of("Noodle Bowl", "14.25", "Iced Tea", "3.10", "Subtotal", "17.35", "Tax", "1.74", "Total", "19.09"));
        assertEquals(Check.BALANCED, r.check);
        assertEquals(Optional.of(d("17.35")), r.subtotal);
        assertEquals(d("17.35"), r.itemsSum);
        assertNull(r.gap);
        assertEquals(2, r.items.size());
    }

    @Test
    void itemsDoNotMatchTheSubtotal() {
        Items r = ItemFinder.find(
                List.of(item("Noodle Bowl", "14.25"), item("Iced Tea", "3.10")),
                List.of("18.35"),
                List.of("Noodle Bowl 14.25", "Iced Tea 3.10", "Subtotal 18.35"));
        assertEquals(Check.UNBALANCED, r.check);
        assertEquals(Optional.of(d("18.35")), r.subtotal);
        assertEquals(d("1.00"), r.gap);
    }

    @Test
    void misprintedZeroSubtotalIsIgnoredWhenAnotherMatches() {
        // Shape seen on a real receipt (made-up values): "Food Sub-Total 15.25", "Discounts Sub-Total 0.00", "Sub-Total 0.00".
        Items r = ItemFinder.find(
                List.of(new OciItem("Pizza", "1", null, "11.40"), new OciItem("Water", "1", null, "3.85")),
                List.of("15.25", "0.00"),
                List.of("1", "Pizza", "11.40", "1", "Water", "3.85", "Food Sub-Total", "15.25",
                        "Discounts Sub-Total", "0.00", "Sub-Total", "0.00", "Sales Tax", "0.92", "TOTAL", "16.17"));
        assertEquals(Check.BALANCED, r.check);
        assertEquals(Optional.of(d("15.25")), r.subtotal);
        assertEquals(2, r.items.size(), "the 0.00 discount subtotal is not an item");
    }

    @Test
    void onlyAZeroSubtotalIsIncomplete() {
        Items r = ItemFinder.find(List.of(item("Pizza", "11.40")), List.of("0.00"),
                List.of("Pizza 11.40", "Sub-Total 0.00"));
        assertEquals(Check.INCOMPLETE, r.check);
        assertEquals(Optional.empty(), r.subtotal);
    }

    @Test
    void ociSubtotalThatIsNotPrintedIsIgnored() {
        Items r = ItemFinder.find(List.of(item("Pizza", "11.40")), List.of("11.40"), List.of("Pizza 11.40", "Total 14.00"));
        // 11.40 is printed (as the item), so to test "not printed" use a value that appears nowhere.
        Items r2 = ItemFinder.find(List.of(item("Pizza", "11.40")), List.of("12.00"), List.of("Pizza 11.40"));
        assertEquals(Check.INCOMPLETE, r2.check);
        assertTrue(r2.notes.stream().anyMatch(n -> n.contains("not found in the OCR text")));
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void printedSubtotalOciMissedIsUsed() {
        Items r = ItemFinder.find(List.of(item("Pizza", "11.40"), item("Water", "3.85")), List.of(),
                List.of("Pizza 11.40", "Water 3.85", "SUBTOTAL: $15.25"));
        assertEquals(Check.BALANCED, r.check);
        assertEquals(Optional.of(d("15.25")), r.subtotal);
    }

    @Test
    void noSubtotalIsIncomplete() {
        Items r = ItemFinder.find(List.of(item("Pizza", "11.40")), List.of(), List.of("Pizza 11.40", "Total 14.00"));
        assertEquals(Check.INCOMPLETE, r.check);
        assertEquals(Optional.empty(), r.subtotal);
        assertEquals(d("11.40"), r.itemsSum);
    }

    @Test
    void noItemsIsIncompleteButKeepsTheSubtotal() {
        Items r = ItemFinder.find(List.of(), List.of("9.99"), List.of("Subtotal 9.99"));
        assertEquals(Check.INCOMPLETE, r.check);
        assertEquals(Optional.of(d("9.99")), r.subtotal);
    }

    @Test
    void discountItemFromOciIsMadeNegative() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00"), item("Coupon", "2.00")), List.of("10.00"),
                List.of("Burger 12.00", "Coupon 2.00", "Subtotal 10.00"));
        assertEquals(d("-2.00"), r.items.get(1).lineTotal());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void negativeItemFromOciStaysNegative() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00"), item("Happy hour", "-2.00")), List.of("10.00"),
                List.of("Burger 12.00", "Happy hour -2.00", "Subtotal 10.00"));
        assertEquals(d("-2.00"), r.items.get(1).lineTotal());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void printedDiscountLineOciMissedIsAddedAsANegativeItem() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00"), item("Fries", "4.00")), List.of("13.00"),
                List.of("Burger 12.00", "Fries 4.00", "Employee Discount", "(3.00)", "Subtotal 13.00"));
        assertEquals(3, r.items.size());
        ReceiptItem disc = r.items.get(2);
        assertEquals("Employee Discount", disc.name());
        assertEquals(d("-3.00"), disc.lineTotal());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void discountSummaryBelowTheSubtotalIsNotAnItem() {
        Items r = ItemFinder.find(List.of(item("Cereal", "5.00"), item("Member Savings", "-1.00")), List.of("4.00"),
                List.of("Cereal 5.00", "Member Savings 1.00-", "Subtotal 4.00", "Tax 0.00", "TOTAL SAVINGS 1.00",
                        "You saved 1.00 today"));
        assertEquals(2, r.items.size());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void quantityLineGetsItsUnitPrice() {
        Items r = ItemFinder.find(List.of(new OciItem("Taco", "3", null, "8.97")), List.of("8.97"),
                List.of("3 Taco 8.97", "Subtotal 8.97"));
        ReceiptItem taco = r.items.get(0);
        assertEquals(d("3"), taco.quantity());
        assertEquals(d("2.99"), taco.unitPrice());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void unitPriceOnlyGivesTheLineTotal() {
        Items r = ItemFinder.find(List.of(new OciItem("Taco", "2", "2.99", null)), List.of("5.98"),
                List.of("2 @ 2.99", "Taco", "Subtotal 5.98"));
        assertEquals(d("5.98"), r.items.get(0).lineTotal());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void itemWithNoAmountIsSkipped() {
        Items r = ItemFinder.find(List.of(new OciItem("Extra napkins", null, null, null), item("Taco", "2.99")),
                List.of("2.99"), List.of("Extra napkins", "Taco 2.99", "Subtotal 2.99"));
        assertEquals(1, r.items.size());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void itemAmountNotPrintedIsKeptWithANote() {
        Items r = ItemFinder.find(List.of(item("Taco", "2.99")), List.of(), List.of("Taco 2.89"));
        assertEquals(1, r.items.size());
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("not found in the OCR text")));
    }

    @Test
    void severalNonZeroSubtotalsNoneMatchingUsesTheLast() {
        Items r = ItemFinder.find(List.of(item("A", "5.00")), List.of(),
                List.of("A 5.00", "Food Subtotal 6.00", "Subtotal 7.00"));
        assertEquals(Check.UNBALANCED, r.check);
        assertEquals(Optional.of(d("7.00")), r.subtotal);
        assertEquals(d("2.00"), r.gap);
    }

    @Test
    void taxLinesAreNotSubtotals() {
        Items r = ItemFinder.find(List.of(item("A", "5.00")), List.of(), List.of("A 5.00", "Subtotal 5.00", "Tax Subtotal 0.30"));
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void emptyInputIsIncomplete() {
        Items r = ItemFinder.find(List.of(), List.of(), List.of());
        assertEquals(Check.INCOMPLETE, r.check);
        assertEquals(BigDecimal.ZERO.setScale(2), r.itemsSum);
    }

    @Test
    void printedItemOciMissedIsAdded() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00")), List.of("16.50"),
                List.of("Burger 12.00", "Brownie 4.50", "Subtotal 16.50", "Tax 1.20", "Total 17.70", "VISA 17.70"));
        assertEquals(List.of("Burger", "Brownie"), r.items.stream().map(ReceiptItem::name).toList());
        assertEquals("OCR line", r.items.get(1).source());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void missedQuantityLineTakesItsNameFromTheRowAbove() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00")), List.of(),
                List.of("Burger 12.00", "Taco", "  3 @ 2.99   8.97", "Subtotal 20.97"));
        ReceiptItem taco = r.items.get(1);
        assertEquals("Taco", taco.name());
        assertEquals(d("3"), taco.quantity());
        assertEquals(d("2.99"), taco.unitPrice());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void namelessOciItemTakesThePrintedName() {
        Items r = ItemFinder.find(List.of(new OciItem(null, "2", "11.50", "23.00"), item("Fries", "4.00")), List.of(),
                List.of("Club Sandwich", "  2 @ 11.50   23.00", "Fries 4.00", "Subtotal 27.00"));
        assertEquals("Club Sandwich", r.items.get(0).name());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void rowsAfterTheTotalAreNotItems() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00")), List.of(),
                List.of("Burger 12.00", "Total 12.96", "VISA 12.96", "18% $ 2.16", "Change 0.00"));
        assertEquals(1, r.items.size());
    }

    @Test
    void modifierPricesInParenthesesAreNotDiscounts() {
        // A bakery shape (made-up values): each item lists a priced topping already inside its price.
        Items r = ItemFinder.find(List.of(item("Honey Cake", "6.40"), item(null, "6.40")), List.of("12.80"),
                List.of("Honey Cake 6.40", "  Walnut Crumble ($0.75)", "Rose Tart 6.40", "  Walnut Crumble ($2.25)",
                        "Subtotal 12.80", "Tax 0.77"));
        assertEquals(2, r.items.size());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void negativeModifierIsNotAddedEvenWhenItemsDoNotBalance() {
        Items r = ItemFinder.find(List.of(item("Honey Cake", "6.40")), List.of(),
                List.of("Honey Cake 6.40", "  Walnut Crumble ($0.75)", "Rose Tart 6.40", "Subtotal 12.80"));
        assertEquals(List.of("Honey Cake", "Rose Tart"), r.items.stream().map(ReceiptItem::name).toList());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void taxRateLineIsNotAnItem() {
        // No subtotal printed; the tax line repeats the item amount and the rate.
        Items r = ItemFinder.find(List.of(item("Sparkling Water", "2.45")), List.of(),
                List.of("0049  Sparkling Water 2.45", "$2.45 @ 2.0% 0.05", "Total 2.50"));
        assertEquals(1, r.items.size());
        assertEquals(Check.INCOMPLETE, r.check);
    }

    @Test
    void runningTotalEndsTheItemList() {
        // Room-service shape (made-up values): no Subtotal label, a "Food" running total, the delivery
        // charge repeated in the summary and a percentage service charge.
        Items r = ItemFinder.find(
                List.of(item("Omelette", "16.00"), item("Latte", "4.50"), item("Juice", "6.00")), List.of(),
                List.of("Omelette 16.00", "Latte 4.50", "Juice 6.00", "Delivery Charge 4.00",
                        "*#Food $26.50", "*#Delivery Charge $4.00", "20% Room Service Charge 5.30", "Tax 2.10"));
        assertEquals(List.of("Omelette", "Latte", "Juice", "Delivery Charge"),
                r.items.stream().map(ReceiptItem::name).toList());
        assertEquals(d("30.50"), r.itemsSum);
        assertEquals(Check.INCOMPLETE, r.check);
    }

    @Test
    void quantityLineWithItsOwnAmountIsStillRecovered() {
        Items r = ItemFinder.find(List.of(item("Burger", "12.00")), List.of(),
                List.of("Burger 12.00", "Taco", "  2 @ 3.25   6.50", "Subtotal 18.50"));
        assertEquals(2, r.items.size());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void missedItemEqualToTheItemsAboveIsStillAnItem() {
        // 2.50 + 1.75 = 4.25: a price can equal the sum of earlier ones, so that alone does not end the items.
        Items r = ItemFinder.find(List.of(item("Bagel", "2.50"), item("Coffee", "1.75")), List.of(),
                List.of("Bagel 2.50", "Coffee 1.75", "Fruit Cup 4.25", "Coffee 1.75", "Subtotal 10.25"));
        assertEquals(4, r.items.size());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void itemsAreFoundWhenOciGivesNoAmounts() {
        // OCI named one item but gave it no amount, and listed nothing else.
        Items r = ItemFinder.find(List.of(new OciItem("Lentil Soup", null, null, null)), List.of(),
                List.of("Corner Bistro", "(555) 010-2233", "Guests: 2", "Lentil Soup 6.50", "Flatbread 9.25",
                        "Member Savings 1.00-", "Subtotal 14.75", "Tax 1.18", "Total 15.93"));
        assertEquals(List.of("Lentil Soup", "Flatbread", "Member Savings"), r.items.stream().map(ReceiptItem::name).toList());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void itemsAreFoundWhenOciListsNone() {
        Items r = ItemFinder.find(List.of(), List.of("8.40"), List.of("Check #12", "Veggie Wrap 8.40", "Subtotal 8.40", "Total 9.15"));
        assertEquals(1, r.items.size());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void misreadOciTotalIsReplacedByQuantityTimesUnitPriceWhenThatIsPrinted() {
        Items r = ItemFinder.find(List.of(new OciItem("Granola Bar", "3", "1.25", "3.50"), item("Juice", "2.10")), List.of(),
                List.of("Granola Bar", "  3 @ 1.25   3.75", "Juice 2.10", "Subtotal 5.85"));
        assertEquals(d("3.75"), r.items.get(0).lineTotal());
        assertEquals(Check.BALANCED, r.check);
    }

    @Test
    void misreadOciTotalIsReplacedWhenTheQuantityLineIsPrinted() {
        // The OCR lost the cents of the line total ("12" for 12.98), but "2 @ 6.49" is readable.
        Items r = ItemFinder.find(List.of(new OciItem("Trail Mix", "2", "6.49", "12"), item("Gum", "2.49")), List.of("15.47"),
                List.of("Trail Mix", "  2 @ 6.49   12", "Gum 2.49", "Subtotal 15.47"));
        assertEquals(List.of(d("12.98"), d("2.49")), r.items.stream().map(ReceiptItem::lineTotal).toList(), r.notes.toString());
        assertEquals(Check.BALANCED, r.check);
    }
}
