package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import receipts.ItemFinder.Check;
import receipts.ItemFinder.Items;
import receipts.ItemFinder.OciItem;
import receipts.gen.ContentGenerator;
import receipts.gen.GenerateReceipts;
import receipts.gen.ReceiptCase;
import receipts.gen.ReceiptContent;
import receipts.gen.ReceiptContent.GroundTruth;
import receipts.gen.ReceiptContent.Item;

/**
 * Free, offline tier for items: generated receipt text goes straight into {@link ItemFinder} as perfect
 * OCR, together with a simulated OCI model answer. Two simulated models bracket what OCI can do:
 * one that reads every item (discounts included) and the subtotal, and one that misses the discount
 * and the subtotal, so the OCR text has to supply them.
 */
class GeneratedTextItemsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    private static final int SEEDS_PER_CASE = 5;

    enum SimulatedOci {
        /** Every item with its quantity and line total, discounts as negative items, and the printed subtotal. */
        READS_EVERYTHING,
        /** Only the bought items (no discount line) and no subtotal field. */
        MISSES_DISCOUNT_AND_SUBTOTAL,
        /** Leaves out the last bought item (when there are two or more) and the first item's name, as seen on OCI. */
        MISSES_AN_ITEM_AND_A_NAME
    }

    @ParameterizedTest
    @EnumSource(SimulatedOci.class)
    void itemsAndSubtotalMatchTheGroundTruth(SimulatedOci oci) {
        List<ReceiptContent> receipts = all();
        Map<String, Integer> failuresByValue = new TreeMap<>();
        List<String> examples = new ArrayList<>();
        int failures = 0;
        for (ReceiptContent r : receipts) {
            GroundTruth t = r.truth();
            Items got = ItemFinder.find(ociAnswer(t, oci), ociSubtotals(t, oci), r.textLines());
            List<String> names = t.items().stream().map(Item::name).sorted().toList();
            List<String> gotNames = got.items.stream().map(ItemFinder.ReceiptItem::name).sorted().toList();
            Check expectedCheck = t.expectedSubtotal() == null ? Check.INCOMPLETE : Check.BALANCED;
            String problem = null;
            if (got.items.size() != t.items().size()) {
                problem = "items " + got.items.size() + " != " + t.items().size();
            } else if (got.itemsSum.compareTo(t.subtotal()) != 0) {
                problem = "items sum " + got.itemsSum + " != " + t.subtotal();
            } else if (t.expectedSubtotal() == null ? got.subtotal.isPresent()
                    : got.subtotal.isEmpty() || got.subtotal.get().compareTo(t.expectedSubtotal()) != 0) {
                problem = "subtotal " + got.subtotal.orElse(null) + " != " + t.expectedSubtotal();
            } else if (!names.equals(gotNames)) {
                problem = "names " + gotNames + " != " + names;
            } else if (got.check != expectedCheck) {
                problem = "check " + got.check + " != " + expectedCheck;
            }
            if (problem != null) {
                failures++;
                t.variables().forEach((k, v) -> {
                    if (k.startsWith("item") || k.startsWith("discount") || k.startsWith("subtotal") || k.equals("merchantType")) {
                        failuresByValue.merge(k + "=" + v, 1, Integer::sum);
                    }
                });
                if (examples.size() < 6) {
                    examples.add("seed " + t.seed() + ": " + problem + " " + got.items + " notes=" + got.notes
                            + "\n      text=" + r.textLines());
                }
            }
        }
        StringBuilder msg = new StringBuilder().append(failures).append(" of ").append(receipts.size())
                .append(" generated receipts gave wrong items or subtotal with ").append(oci).append(".\n");
        failuresByValue.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(12)
                .forEach(e -> msg.append("  ").append(e.getKey()).append(": ").append(e.getValue()).append('\n'));
        examples.forEach(e -> msg.append("  ").append(e).append('\n'));
        assertEquals(0, failures, msg.toString());
    }

    private static List<OciItem> ociAnswer(GroundTruth t, SimulatedOci oci) {
        List<OciItem> out = new ArrayList<>();
        List<Item> bought = t.items().stream().filter(i -> i.price().signum() > 0).toList();
        for (Item i : t.items()) {
            boolean isDiscount = i.price().signum() < 0;
            if (isDiscount && oci == SimulatedOci.MISSES_DISCOUNT_AND_SUBTOTAL) {
                continue;
            }
            if (oci == SimulatedOci.MISSES_AN_ITEM_AND_A_NAME && bought.size() >= 2 && i == bought.get(bought.size() - 1)) {
                continue;
            }
            String name = oci == SimulatedOci.MISSES_AN_ITEM_AND_A_NAME && i == bought.get(0) ? null : i.name();
            out.add(new OciItem(name, Integer.toString(i.quantity()), null, i.lineTotal().toPlainString()));
        }
        return out;
    }

    private static List<String> ociSubtotals(GroundTruth t, SimulatedOci oci) {
        if (oci == SimulatedOci.MISSES_DISCOUNT_AND_SUBTOTAL || t.expectedSubtotal() == null) {
            return List.of();
        }
        return List.of(t.expectedSubtotal().toPlainString());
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
