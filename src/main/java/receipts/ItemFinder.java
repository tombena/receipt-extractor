package receipts;

import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.aidocument.model.DocumentField;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.Page;
import com.oracle.bmc.aidocument.model.ValueArray;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the items, their amounts and the subtotal of one receipt, and checks that the items add up
 * to the subtotal.
 *
 * <p>OCI's receipt model is the source for items and subtotal ({@code Items}, with {@code ItemName},
 * {@code ItemQuantity}, {@code ItemPrice}, {@code ItemTotalPrice}; and {@code Subtotal}). The OCR text
 * is the cross-check, as for the date: a subtotal OCI reports that is not printed is ignored, and a
 * printed subtotal OCI missed is still a candidate. Discounts are items with a negative amount: an OCI
 * item named like a discount is made negative, and a printed discount line OCI did not list as an
 * item is added.
 *
 * <p>The check never throws. It compares the items' line totals with the subtotal in exact cents and
 * reports {@link Check#BALANCED}, {@link Check#UNBALANCED} (with the gap) or {@link Check#INCOMPLETE}.
 * When several subtotals are printed (a "Food Sub-Total" and a "Sub-Total", say), the one equal to the
 * items' sum wins; a printed 0.00 is ignored when there are items, since tills misprint it.
 */
final class ItemFinder {

    /** Result of the items-to-subtotal check. */
    enum Check {
        /** The items' line totals add up to the subtotal, to the cent. */
        BALANCED,
        /** Both are known and differ; {@link Items#gap} says by how much. */
        UNBALANCED,
        /** No items, or no usable subtotal: nothing to compare. */
        INCOMPLETE
    }

    /**
     * One line of the receipt. A discount has a negative {@code lineTotal}. {@code quantity} and
     * {@code unitPrice} are null when the receipt does not print them and they cannot be worked out.
     */
    record ReceiptItem(String name, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal, String source) {
        @Override
        public String toString() {
            return String.format("%-32s qty=%-4s unit=%-8s total=%s%s", name,
                    quantity == null ? "-" : quantity.toPlainString(),
                    unitPrice == null ? "-" : unitPrice.toPlainString(),
                    lineTotal.toPlainString(), "OCI".equals(source) ? "" : "  (" + source + ")");
        }
    }

    /** What OCI's model gave for one item, before any checking. Any field can be null. */
    record OciItem(String name, String quantity, String unitPrice, String lineTotal) {
    }

    /** Items, subtotal and the check, plus notes on anything that was ignored or worked out. */
    static final class Items {
        final List<ReceiptItem> items = new ArrayList<>();
        Optional<BigDecimal> subtotal = Optional.empty();
        BigDecimal itemsSum = BigDecimal.ZERO.setScale(2);
        Check check = Check.INCOMPLETE;
        /** subtotal - itemsSum when {@link Check#UNBALANCED}, otherwise null. */
        BigDecimal gap;
        final List<String> notes = new ArrayList<>();
    }

    private static final Pattern SUBTOTAL_LABEL = Pattern.compile("(?i)\\bsub[\\s-]?total\\b");
    private static final Pattern NOT_A_SUBTOTAL = Pattern.compile("(?i)discount|saving|coupon|tax");
    private static final Pattern DISCOUNT_LABEL =
            Pattern.compile("(?i)\\b(discounts?|disc|coupons?|promo|promotion|savings?|markdown)\\b|%\\s*off\\b");
    /** Rows that end the item list: subtotal, tax, total, balance. */
    private static final Pattern SUMMARY_LABEL =
            Pattern.compile("(?i)sub[\\s-]?total|\\btax(es)?\\b|\\btotal\\b|balance|amount due|\\bfee\\b|surcharge|gratuity|\\btip\\b"
                    + "|service charge");
    /** A tax or service rate printed beside its base: "$3.21 @ 1.0%". */
    private static final Pattern RATE = Pattern.compile("@\\s*\\d{1,2}(\\.\\d+)?\\s*%");
    /** Discount summaries that repeat amounts already counted, or that come after the subtotal. */
    private static final Pattern DISCOUNT_SUMMARY = Pattern.compile("(?i)total|you saved|sub[\\s-]?total");

    private ItemFinder() {
    }

    /** Reads the items and subtotal from one OCI result, pairing labels and amounts by their place on the page. */
    static Items find(AnalyzeDocumentResult result, List<String> ocrLines) {
        List<OciItem> items = new ArrayList<>();
        List<String> subtotals = new ArrayList<>();
        List<Line> lines = new ArrayList<>();
        if (result != null && result.getPages() != null) {
            for (Page page : result.getPages()) {
                if (page.getLines() != null) {
                    lines.addAll(page.getLines());
                }
                if (page.getDocumentFields() == null) {
                    continue;
                }
                for (DocumentField field : page.getDocumentFields()) {
                    String label = label(field);
                    if ("Items".equalsIgnoreCase(label) && field.getFieldValue() instanceof ValueArray rows) {
                        for (DocumentField row : nullToEmpty(rows.getItems())) {
                            items.add(toOciItem(row));
                        }
                    } else if ("Subtotal".equalsIgnoreCase(label) && field.getFieldValue() != null) {
                        subtotals.add(field.getFieldValue().getText());
                    }
                }
            }
        }
        List<Row> rows = Rows.fromGeometry(lines).orElseGet(() -> Rows.fromText(ocrLines));
        return fromRows(items, subtotals, rows);
    }

    /** The logic on plain text lines (no positions), so tests need no SDK objects. */
    static Items find(List<OciItem> ociItems, List<String> ociSubtotals, List<String> ocrLines) {
        return fromRows(ociItems, ociSubtotals, Rows.fromText(ocrLines));
    }

    static Items fromRows(List<OciItem> ociItems, List<String> ociSubtotals, List<Row> rows) {
        Items out = new Items();
        List<Row> priced = rows.stream().filter(r -> r.amount() != null).toList();
        Set<BigDecimal> printed = new HashSet<>();
        for (Row r : priced) {
            printed.add(r.amount().abs());
        }
        Set<Integer> usedRows = new HashSet<>();
        List<Placed> placed = new ArrayList<>();

        // Items from OCI, each tied to the first unused printed row with its amount.
        for (OciItem oci : ociItems) {
            Optional<ReceiptItem> item = toItem(oci, out.notes);
            if (item.isEmpty()) {
                continue;
            }
            ReceiptItem it = item.get();
            Row row = null;
            for (Row r : priced) {
                if (!usedRows.contains(r.index()) && r.amount().abs().compareTo(it.lineTotal().abs()) == 0) {
                    row = r;
                    break;
                }
            }
            if (row == null && it.quantity() != null && it.unitPrice() != null) {
                // OCI's line total can be misread while its quantity and unit price are right
                // (2 x 6.49 given as 12.00): use their product when that is what is printed.
                BigDecimal product = cents(it.unitPrice().multiply(it.quantity()));
                Pattern qtyLine = Pattern.compile("(?<![\\d.])" + it.quantity().stripTrailingZeros().toPlainString()
                        + "\\s*[@xX]\\s*\\$?\\s*" + Pattern.quote(it.unitPrice().abs().toPlainString()) + "(?!\\d)");
                for (Row r : rows) {
                    String text = r.label() + (r.amount() == null ? "" : " " + r.amount().toPlainString());
                    boolean productPrinted = r.amount() != null && r.amount().abs().compareTo(product.abs()) == 0;
                    if (!usedRows.contains(r.index()) && (productPrinted || qtyLine.matcher(text).find())) {
                        row = r;
                        out.notes.add("Item \"" + it.name() + "\" total " + it.lineTotal() + " is not printed; used "
                                + it.quantity() + " x " + it.unitPrice() + " = " + product + " from the printed row");
                        it = new ReceiptItem(it.name(), it.quantity(), it.unitPrice(), product, it.source());
                        break;
                    }
                }
            }
            if (row == null) {
                out.notes.add("Item \"" + it.name() + "\" amount " + it.lineTotal() + " not found in the OCR text");
            } else {
                usedRows.add(row.index());
                if (oci.name() == null || oci.name().isBlank()) {
                    String name = nameFor(row, rows);
                    if (name != null) {
                        it = new ReceiptItem(name, it.quantity(), it.unitPrice(), it.lineTotal(), it.source());
                        out.notes.add("Item " + it.lineTotal() + " had no name in OCI; used the printed \"" + name + "\"");
                    }
                }
            }
            placed.add(new Placed(it, row == null ? Integer.MAX_VALUE : row.index()));
        }
        // Where OCI's items start on the page. When OCI gave no item with an amount, the top of the
        // page, so the printed items can still be found.
        int firstOciRow = placed.isEmpty() ? -1 : placed.stream().mapToInt(Placed::row).min().getAsInt();

        // Subtotal candidates, in the order they are printed. OCI's values count only if printed.
        int lastSubtotalRow = Integer.MAX_VALUE;
        int firstSummaryRow = Integer.MAX_VALUE;
        List<BigDecimal> candidates = new ArrayList<>();
        for (Row r : priced) {
            if (SUBTOTAL_LABEL.matcher(r.label()).find() && !NOT_A_SUBTOTAL.matcher(r.label()).find()) {
                candidates.add(r.amount());
                lastSubtotalRow = r.index();
            }
            if (firstSummaryRow == Integer.MAX_VALUE && SUMMARY_LABEL.matcher(r.label()).find()) {
                firstSummaryRow = r.index();
            }
        }
        for (String text : ociSubtotals) {
            Optional<BigDecimal> value = Amounts.parse(text);
            if (value.isEmpty()) {
                out.notes.add("OCI Subtotal \"" + text + "\" is not an amount, ignored");
            } else if (!printed.contains(value.get().abs())) {
                out.notes.add("OCI Subtotal " + value.get() + " not found in the OCR text, ignored");
            } else if (!candidates.contains(value.get())) {
                candidates.add(value.get());
            }
        }

        // Printed discount lines OCI did not list as items, above the last printed subtotal.
        Set<BigDecimal> discounts = new HashSet<>();
        for (Placed pl : placed) {
            if (pl.item().lineTotal().signum() < 0) {
                discounts.add(pl.item().lineTotal());
            }
        }
        for (Row r : priced) {
            if (r.index() >= lastSubtotalRow
                    || usedRows.contains(r.index())
                    || !DISCOUNT_LABEL.matcher(r.label()).find()
                    || DISCOUNT_SUMMARY.matcher(r.label()).find()
                    || r.amount().signum() == 0
                    || discounts.contains(r.amount().abs().negate())) {
                continue;
            }
            BigDecimal amount = r.amount().abs().negate();
            placed.add(new Placed(new ReceiptItem(r.label(), null, null, amount, "OCR discount line"), r.index()));
            discounts.add(amount);
            usedRows.add(r.index());
        }

        // Priced rows OCI missed, between its first item (or the top, when OCI gave no item with an
        // amount) and the first subtotal, tax or total row.
        // Skipped when OCI's items already equal a printed subtotal: then nothing is missing, and the
        // other priced rows are modifiers or summaries.
        int firstItemRow = firstOciRow;
        BigDecimal ociSum = placed.stream().map(pl -> pl.item().lineTotal()).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean ociBalances = !placed.isEmpty() && candidates.stream().anyMatch(c -> c.compareTo(ociSum) == 0);
        for (Row r : priced) {
            if (ociBalances) {
                break;
            }
            if (r.index() <= firstItemRow || r.index() >= firstSummaryRow || usedRows.contains(r.index())
                    || r.amount().signum() == 0 || DISCOUNT_SUMMARY.matcher(r.label()).find()) {
                continue;
            }
            if (endsTheItems(r)) {
                break;
            }
            if (repeatsAnItem(r, placed)
                    || RATE.matcher(r.label()).find()
                    || (!Amounts.findAll(r.label()).isEmpty() && !QTY_AT_PRICE.matcher(r.label()).find())
                    || (r.amount().signum() < 0 && !DISCOUNT_LABEL.matcher(r.label()).find())) {
                // A repeated item, a rate line, a line that repeats another amount, or a modifier price such as "($1.00)".
                continue;
            }
            ReceiptItem missed = fromRow(r, rows);
            if (missed == null) {
                continue;
            }
            placed.add(new Placed(missed, r.index()));
            usedRows.add(r.index());
            out.notes.add("Item \"" + missed.name() + "\" " + missed.lineTotal() + " is printed but OCI did not list it; added");
        }

        placed.sort(java.util.Comparator.comparingInt(Placed::row));
        for (Placed pl : placed) {
            out.items.add(pl.item());
            out.itemsSum = out.itemsSum.add(pl.item().lineTotal());
        }
        chooseSubtotal(out, candidates);
        return out;
    }

    private record Placed(ReceiptItem item, int row) {
    }

    /** Summary lines some tills mark with symbols: "*#Food $27.00", "*#Delivery Charge $5.00". */
    private static final Pattern MARKED_SUMMARY = Pattern.compile("^\\s*[*#]{2,}");

    /**
     * True when the row starts the summary below the items, marked like {@link #MARKED_SUMMARY}. A row
     * equal to the sum of the items above is not taken as a summary: item prices add up to each other
     * too often ("2.99", "3.00", then "5.99").
     */
    private static boolean endsTheItems(Row r) {
        return MARKED_SUMMARY.matcher(r.label()).find();
    }

    /**
     * True when a symbol-marked row repeats an item already found, by name and amount ("*#Delivery
     * Charge" under "Delivery Charge"). Unmarked repeats are kept: two of the same item is common.
     */
    private static boolean repeatsAnItem(Row r, List<Placed> placed) {
        String label = r.label().replaceAll("^[^\\p{L}\\d]+", "").strip();
        if (label.equals(r.label().strip())) {
            return false;
        }
        return placed.stream().anyMatch(pl -> pl.item().name().equalsIgnoreCase(label)
                && pl.item().lineTotal().compareTo(r.amount()) == 0);
    }

    /** "2 @ 11.50" or "2 x 11.50": a quantity line printed under the item's name. */
    private static final Pattern QTY_AT_PRICE =
            Pattern.compile("^\\s*(\\d{1,3})\\s*[@xX]\\s*\\$?\\s*(\\d{1,5}\\.\\d{2})\\b");

    /** A quantity column before the name: "2  Pad Thai", "1  1/2 Chicken", "2 Tacos". */
    private static final Pattern LEADING_QTY = Pattern.compile("^\\s*(\\d{1,3})(?:\\s{2,}|\\s+(?=\\p{L}))");

    /** The name for an item printed on {@code row}: its own label, or the row above when the label is a quantity line. */
    private static String nameFor(Row row, List<Row> rows) {
        String label = row.label().strip();
        if (!label.isEmpty() && !QTY_AT_PRICE.matcher(label).find() && !label.matches("[\\d\\s]+")) {
            return LEADING_QTY.matcher(label).replaceFirst("");
        }
        int pos = rows.indexOf(row);
        if (pos > 0 && rows.get(pos - 1).amount() == null && !rows.get(pos - 1).label().isBlank()) {
            return rows.get(pos - 1).label().strip();
        }
        return null;
    }

    /** An item from a printed row OCI did not list, or null when the row has no usable name. */
    private static ReceiptItem fromRow(Row r, List<Row> rows) {
        String name = nameFor(r, rows);
        if (name == null) {
            return null;
        }
        BigDecimal qty = null;
        BigDecimal unit = null;
        var m = QTY_AT_PRICE.matcher(r.label());
        if (m.find()) {
            qty = new BigDecimal(m.group(1));
            unit = new BigDecimal(m.group(2));
        } else {
            var lead = LEADING_QTY.matcher(r.label());
            if (lead.find()) {
                qty = new BigDecimal(lead.group(1));
                BigDecimal each = r.amount().divide(qty, 2, RoundingMode.HALF_UP);
                unit = cents(each.multiply(qty)).compareTo(r.amount()) == 0 ? each : null;
            }
        }
        BigDecimal total = r.amount();
        if (DISCOUNT_LABEL.matcher(name).find() && total.signum() > 0) {
            total = total.negate();
        }
        return new ReceiptItem(name, qty, unit, cents(total), "OCR line");
    }

    private static void chooseSubtotal(Items out, List<BigDecimal> candidates) {
        if (candidates.isEmpty()) {
            out.notes.add("No subtotal printed");
            return;
        }
        if (out.items.isEmpty()) {
            out.subtotal = candidates.stream().filter(c -> c.signum() != 0).reduce((a, b) -> b)
                    .or(() -> Optional.of(candidates.get(candidates.size() - 1)));
            out.notes.add("No items found");
            return;
        }
        for (BigDecimal c : candidates) {
            if (c.compareTo(out.itemsSum) == 0) {
                out.subtotal = Optional.of(c);
                out.check = Check.BALANCED;
                if (candidates.size() > 1) {
                    out.notes.add("Several subtotals printed " + candidates + "; used the one equal to the items");
                }
                return;
            }
        }
        List<BigDecimal> nonZero = candidates.stream().filter(c -> c.signum() != 0).toList();
        if (nonZero.isEmpty()) {
            out.notes.add("Only a 0.00 subtotal is printed, ignored since there are items");
            return;
        }
        // The last printed subtotal is usually the one just above the tax.
        out.subtotal = Optional.of(nonZero.get(nonZero.size() - 1));
        out.check = Check.UNBALANCED;
        out.gap = out.subtotal.get().subtract(out.itemsSum);
        if (nonZero.size() < candidates.size()) {
            out.notes.add("Ignored a 0.00 subtotal");
        }
        if (nonZero.size() > 1) {
            out.notes.add("Several subtotals printed " + candidates + "; none equals the items, used the last");
        }
    }

    private static Optional<ReceiptItem> toItem(OciItem oci, List<String> notes) {
        String name = oci.name() == null ? "(no name)" : oci.name().strip();
        BigDecimal quantity = Amounts.parse(oci.quantity()).orElse(null);
        BigDecimal unit = Amounts.parse(oci.unitPrice()).map(ItemFinder::cents).orElse(null);
        BigDecimal total = Amounts.parse(oci.lineTotal()).map(ItemFinder::cents).orElse(null);
        if (quantity != null && quantity.signum() <= 0) {
            quantity = null;
        }
        if (total == null && unit != null) {
            total = quantity == null ? unit : cents(unit.multiply(quantity));
            notes.add("Item \"" + name + "\" has no line total; worked it out from the unit price");
        }
        if (total == null) {
            notes.add("Item \"" + name + "\" has no amount, skipped");
            return Optional.empty();
        }
        if (unit == null && quantity != null) {
            BigDecimal each = total.divide(quantity, 2, RoundingMode.HALF_UP);
            if (cents(each.multiply(quantity)).compareTo(total) == 0) {
                unit = each;
            }
        }
        if (DISCOUNT_LABEL.matcher(name).find() && total.signum() > 0) {
            total = total.negate();
            unit = unit == null ? null : unit.negate();
            notes.add("Item \"" + name + "\" is a discount, made negative");
        }
        return Optional.of(new ReceiptItem(name, quantity, unit, total, "OCI"));
    }

    private static OciItem toOciItem(DocumentField row) {
        String name = null;
        String quantity = null;
        String unit = null;
        String total = null;
        if (row.getFieldValue() instanceof ValueArray cells) {
            for (DocumentField cell : nullToEmpty(cells.getItems())) {
                String text = cell.getFieldValue() == null ? null : cell.getFieldValue().getText();
                String l = label(cell);
                if (l == null) {
                    continue;
                }
                switch (l) {
                    case "ItemName" -> name = text;
                    case "ItemQuantity" -> quantity = text;
                    case "ItemPrice" -> unit = text;
                    case "ItemTotalPrice" -> total = text;
                    default -> { }
                }
            }
        }
        return new OciItem(name, quantity, unit, total);
    }

    /** One printed row: its text without the price, and the price (the row's last amount), or null. */
    record Row(String label, BigDecimal amount, int index) {
    }

    private static BigDecimal cents(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String label(DocumentField f) {
        return f.getFieldLabel() == null ? null : f.getFieldLabel().getName();
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
