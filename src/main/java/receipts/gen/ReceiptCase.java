package receipts.gen;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One combination of input-model variables (see docs/receipt-input-model.md).
 * Each enum is one model variable; its constants are the values the generator can render.
 */
public record ReceiptCase(
        DateFormat dateFormat,
        DateLabel dateLabel,
        DatePosition datePosition,
        TimeFormat timeFormat,
        TimeRelation timeRelation,
        DateCount dateCount,
        Decoy decoy,
        MerchantType merchantType,
        PaperWidth paperWidth,
        Rotation rotation,
        PaperCondition paperCondition,
        ColorMode colorMode,
        ItemLayout itemLayout,
        DiscountStyle discountStyle,
        SubtotalStyle subtotalStyle) {

    public enum DateFormat { MM_DD_YYYY, MM_DD_YY, M_D_YYYY, MM_DD_YYYY_DASH, MON_DD_YYYY, DOW_MON_D_YYYY, DD_MON_YYYY, MON_DD_YY_APOS, ISO }

    public enum DateLabel { NONE, DATE, DATE_COLON, HEADER_ROW }

    public enum DatePosition { HEADER_RIGHT, HEADER_LEFT, PAYMENT_BLOCK, FOOTER }

    public enum TimeFormat { H_MM_AMPM, HH_MM_AMPM, H_MM_SS_AMPM, HH_MM_SS_24, HH_MM_24, H_MMAMPM_COMPACT, H_MM_P }

    public enum TimeRelation { SAME_LINE_AFTER, SAME_LINE_BEFORE, NEXT_LINE, LABELLED_LINE }

    /** ONE: a single purchase date. TWO_SAME_DAY / TWO_NEXT_DAY: a card slip repeats the date, the same day or after midnight. */
    public enum DateCount { ONE, TWO_SAME_DAY, TWO_NEXT_DAY }

    public enum Decoy { NONE, SLASH_CHECK_NUMBER, HYPHEN_REFERENCE, CARD_EXPIRY, FUTURE_PROMO, RETURN_BY, OLDER_UNRELATED, FRACTION_ITEM }

    public enum MerchantType { RESTAURANT, STORE }

    public enum PaperWidth { CHARS_32, CHARS_42 }

    public enum Rotation { R0, R90, R180, R270 }

    public enum PaperCondition { FLAT, CRUMPLED }

    public enum ColorMode { BW, GRAY }

    /** How item lines print: name and amount; a quantity column; or a "2 @ 2.99" line under the name. */
    public enum ItemLayout { NAME_AMOUNT, QTY_COLUMN, QTY_AT_PRICE }

    /** NONE, or one discount line printed as -1.00, (1.00) or 1.00-; WITH_SAVINGS_SUMMARY adds "TOTAL SAVINGS" below the total. */
    public enum DiscountStyle { NONE, MINUS, PARENS, TRAILING_MINUS, WITH_SAVINGS_SUMMARY }

    /**
     * SUBTOTAL: one subtotal line. FOOD_THEN_SUBTOTAL: "Food Sub-Total" before discounts, then "Sub-Total".
     * MISPRINTED_ZERO: "Food Sub-Total" then a wrong "Sub-Total 0.00", as on a real receipt. A subtotal is
     * always printed, so every generated receipt can be checked (receipts without one are tested offline).
     */
    public enum SubtotalStyle { SUBTOTAL, FOOD_THEN_SUBTOTAL, MISPRINTED_ZERO }

    /** The model variables in record order, for pairwise selection. */
    public static List<Class<? extends Enum<?>>> variables() {
        return List.of(DateFormat.class, DateLabel.class, DatePosition.class, TimeFormat.class,
                TimeRelation.class, DateCount.class, Decoy.class, MerchantType.class, PaperWidth.class,
                Rotation.class, PaperCondition.class, ColorMode.class, ItemLayout.class, DiscountStyle.class,
                SubtotalStyle.class);
    }

    /** Builds a case from one value index per variable, in {@link #variables()} order. */
    public static ReceiptCase fromIndexes(int[] ix) {
        return new ReceiptCase(
                DateFormat.values()[ix[0]], DateLabel.values()[ix[1]], DatePosition.values()[ix[2]],
                TimeFormat.values()[ix[3]], TimeRelation.values()[ix[4]], DateCount.values()[ix[5]],
                Decoy.values()[ix[6]], MerchantType.values()[ix[7]], PaperWidth.values()[ix[8]],
                Rotation.values()[ix[9]], PaperCondition.values()[ix[10]], ColorMode.values()[ix[11]],
                ItemLayout.values()[ix[12]], DiscountStyle.values()[ix[13]], SubtotalStyle.values()[ix[14]]);
    }

    public Map<String, String> asMap() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("dateFormat", dateFormat.name());
        m.put("dateLabel", dateLabel.name());
        m.put("datePosition", datePosition.name());
        m.put("timeFormat", timeFormat.name());
        m.put("timeRelation", timeRelation.name());
        m.put("dateCount", dateCount.name());
        m.put("decoy", decoy.name());
        m.put("merchantType", merchantType.name());
        m.put("paperWidth", paperWidth.name());
        m.put("rotation", rotation.name());
        m.put("paperCondition", paperCondition.name());
        m.put("colorMode", colorMode.name());
        m.put("itemLayout", itemLayout.name());
        m.put("discountStyle", discountStyle.name());
        m.put("subtotalStyle", subtotalStyle.name());
        return m;
    }
}
