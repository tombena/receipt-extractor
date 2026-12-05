package receipts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * What {@link ReceiptExtractor} found on one receipt. An immutable copy of the extractor's internal
 * result, shaped to be returned as JSON. Absent values are null.
 *
 * @param date       the purchase date, or null when none was found
 * @param dateSource where the date came from (OCR text, OCI's TransactionDate field, a rotation...)
 * @param items      the receipt's lines; a discount has a negative {@code lineTotal}
 * @param itemsSum   the items' line totals added up
 * @param subtotal   the printed subtotal, or null when none was found
 * @param check      BALANCED, UNBALANCED or INCOMPLETE: whether the items add up to the subtotal
 * @param gap        subtotal minus itemsSum when UNBALANCED, otherwise null
 * @param notes      anything ignored or worked out while reading the items
 * @param ociCalls   OCI requests made, retries and rotations included
 * @param ociErrors  OCI errors met along the way, one line each
 * @param ociFailed  true when every OCI request failed, so nothing at all was read
 * @param timeMs     how long the receipt took, in milliseconds
 */
public record ReceiptResult(
        LocalDate date,
        String dateSource,
        List<Item> items,
        BigDecimal itemsSum,
        BigDecimal subtotal,
        String check,
        BigDecimal gap,
        List<String> notes,
        int ociCalls,
        List<String> ociErrors,
        boolean ociFailed,
        long timeMs) {

    /** One line of the receipt. {@code quantity} and {@code unitPrice} are null when not printed. */
    public record Item(String name, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    static ReceiptResult from(ReceiptDateExtractor.Extraction ex) {
        ItemFinder.Items items = ex.items;
        boolean ociFailed = ex.calls > 0 && ex.timings.calls.stream().noneMatch(Timings.Call::ok);
        return new ReceiptResult(
                ex.date.orElse(null),
                ex.source,
                items.items.stream()
                        .map(i -> new Item(i.name(), i.quantity(), i.unitPrice(), i.lineTotal()))
                        .toList(),
                items.itemsSum,
                items.subtotal.orElse(null),
                items.check.name(),
                items.gap,
                List.copyOf(items.notes),
                ex.calls,
                List.copyOf(ex.errors),
                ociFailed,
                ex.timings.totalMs);
    }
}
