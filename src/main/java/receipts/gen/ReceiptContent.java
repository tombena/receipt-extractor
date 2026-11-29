package receipts.gen;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** What a generated receipt prints, plus its ground truth. */
public record ReceiptContent(List<PrintLine> lines, GroundTruth truth) {

    /** One printed line. {@code wide} lines are printed double width, as POS printers do for totals. */
    public record PrintLine(String text, Align align, boolean wide) {
        public enum Align { LEFT, CENTER, RIGHT }

        static PrintLine left(String t) {
            return new PrintLine(t, Align.LEFT, false);
        }

        static PrintLine center(String t) {
            return new PrintLine(t, Align.CENTER, false);
        }

        static PrintLine right(String t) {
            return new PrintLine(t, Align.RIGHT, false);
        }

        static PrintLine wide(String t) {
            return new PrintLine(t, Align.LEFT, true);
        }

        static PrintLine blank() {
            return new PrintLine("", Align.LEFT, false);
        }
    }

    /** A date printed on the receipt. Role is "purchase" or "unrelated". */
    public record PrintedDate(String text, LocalDate date, String role, String where) {
    }

    /** One item line. {@code price} is the unit price; a discount is an item with a negative price and quantity 1. */
    public record Item(String name, int quantity, BigDecimal price) {
        public BigDecimal lineTotal() {
            return price.multiply(BigDecimal.valueOf(quantity));
        }
    }

    /**
     * The known answers for a generated receipt. {@code expectedDate} is the oldest
     * purchase-related date; unrelated dates (loyalty, promos, return-by) never count.
     * {@code subtotal} is the sum of the items' line totals, discounts included.
     * {@code expectedSubtotal} is what the extractor should return: the subtotal, or null when none is printed.
     */
    public record GroundTruth(
            long seed,
            Map<String, String> variables,
            String merchantName,
            LocalDate expectedDate,
            List<PrintedDate> dates,
            List<Item> items,
            BigDecimal subtotal,
            BigDecimal expectedSubtotal,
            BigDecimal taxRate,
            BigDecimal tax,
            BigDecimal surcharge,
            BigDecimal tip,
            BigDecimal total) {
    }

    /** The printed text, one string per line, as a perfect OCR would return it. */
    public List<String> textLines() {
        return lines.stream().map(PrintLine::text).toList();
    }
}
