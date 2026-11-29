package receipts.gen;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import receipts.gen.ReceiptCase.DateCount;
import receipts.gen.ReceiptCase.DateLabel;
import receipts.gen.ReceiptCase.DatePosition;
import receipts.gen.ReceiptCase.Decoy;
import receipts.gen.ReceiptCase.DiscountStyle;
import receipts.gen.ReceiptCase.ItemLayout;
import receipts.gen.ReceiptCase.SubtotalStyle;
import receipts.gen.ReceiptCase.MerchantType;
import receipts.gen.ReceiptCase.TimeRelation;
import receipts.gen.ReceiptContent.GroundTruth;
import receipts.gen.ReceiptContent.Item;
import receipts.gen.ReceiptContent.PrintLine;
import receipts.gen.ReceiptContent.PrintedDate;

/**
 * Turns a {@link ReceiptCase} and a seed into printed lines and their ground truth.
 * All merchants, people and numbers are invented; nothing comes from real receipts.
 */
public final class ContentGenerator {

    private static final String[] RESTAURANTS = {
        "Copper Kettle Grill", "Blue Lantern Noodle House", "Harbor & Pine Kitchen",
        "Sunny Side Diner", "Red Mesa Taqueria", "Little Fig Cafe", "Smoke & Barrel BBQ",
        "Golden Wok Express", "Basil Leaf Pizzeria", "Union Street Tavern"
    };
    private static final String[] STORES = {
        "Corner Mart", "Gateway News & Gifts", "Daily Fresh Market", "Northside Pharmacy",
        "QuickStop Fuel", "Terminal Snacks & Sundries", "Maple Hardware"
    };
    private static final String[] CITIES = {
        "Austin, TX", "Denver, CO", "Columbus, OH", "Portland, OR", "Raleigh, NC", "Tampa, FL",
        "Phoenix, AZ", "Boise, ID", "Albany, NY", "Madison, WI", "Reno, NV", "Omaha, NE"
    };
    private static final String[] STREETS = {"Main St", "Oak Ave", "Market Street", "Elm St", "Commerce Dr", "Park Blvd"};
    private static final String[] SERVERS = {"Sam", "Jordan", "Riley", "Casey", "Morgan", "Taylor", "Jamie"};
    private static final String[][] DISHES = {
        {"House Burger", "14.50"}, {"Chicken Caesar Salad", "12.95"}, {"Spicy Miso Ramen", "16.00"},
        {"Fish Tacos (3)", "13.25"}, {"Margherita Pizza", "15.00"}, {"Iced Tea", "3.25"},
        {"Draft IPA", "7.00"}, {"Side Fries", "4.50"}, {"Pad Thai", "14.75"}, {"Cold Brew", "4.95"},
        {"Club Sandwich", "11.50"}, {"Brownie Sundae", "8.00"}
    };
    private static final String[] MODIFIERS = {"Add Bacon", "Sub Gluten Free", "Extra Cheese", "Add Egg"};
    private static final String[][] PRODUCTS = {
        {"WATER SPRING 1L", "2.99"}, {"TRAIL MIX DLX", "6.49"}, {"GUM SPRMNT 14CT", "2.49"},
        {"PHONE CHRGR USB-C", "19.99"}, {"CHIPS SEA SALT LG", "4.29"}, {"YOGURT PARFAIT", "5.99"},
        {"PAIN RELIEF 24CT", "8.79"}, {"SODA COLA 20OZ", "2.79"}, {"NEWSPAPER DAILY", "3.00"}
    };
    private static final String[][] FRACTION_ITEMS = {
        {"1/2 Rack Ribs", "17.95"}, {"1/2 lb Burger", "13.50"}, {"1/2 Chicken", "15.25"}
    };
    private static final String[] DISCOUNTS = {"Coupon", "Member Savings", "Promo Discount", "Instant Savings", "Happy Hour Disc"};
    private static final BigDecimal[] DISCOUNT_AMOUNTS = {bd("0.50"), bd("1.00"), bd("1.25"), bd("2.00")};
    private static final BigDecimal[] TAX_RATES = {
        bd("0.00"), bd("0.04"), bd("0.06"), bd("0.0725"), bd("0.08875"), bd("0.10"), bd("0.1025")
    };

    private ContentGenerator() {
    }

    public static ReceiptContent generate(ReceiptCase c, long seed, LocalDate today) {
        return new Builder(c, seed, today).build();
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static final class Builder {
        final ReceiptCase c;
        final long seed;
        final LocalDate today;
        final Random rnd;
        final int width;
        final List<PrintLine> lines = new ArrayList<>();
        final List<PrintedDate> dates = new ArrayList<>();

        Builder(ReceiptCase c, long seed, LocalDate today) {
            this.c = c;
            this.seed = seed;
            this.today = today;
            this.rnd = new Random(seed);
            this.width = c.paperWidth() == ReceiptCase.PaperWidth.CHARS_32 ? 32 : 42;
        }

        ReceiptContent build() {
            boolean restaurant = c.merchantType() == MerchantType.RESTAURANT;
            String merchant = pick(restaurant ? RESTAURANTS : STORES);

            // Purchase moments: "first" is printed where the case says; "second" (if any) is the later payment/slip time.
            boolean nextDay = c.dateCount() == DateCount.TWO_NEXT_DAY;
            LocalDate day = today.minusDays(1 + rnd.nextInt(365));
            LocalTime t = nextDay
                    ? LocalTime.of(23, 30 + rnd.nextInt(29), rnd.nextInt(60))
                    : LocalTime.of(7 + rnd.nextInt(15), rnd.nextInt(60), rnd.nextInt(60));
            LocalDateTime first = LocalDateTime.of(day, t);
            LocalDateTime second = c.dateCount() == DateCount.ONE ? null
                    : first.plusMinutes(nextDay ? 10 + rnd.nextInt(20) : 1 + rnd.nextInt(3));

            // Items and amounts
            List<Item> items = new ArrayList<>();
            int count = 1 + rnd.nextInt(4);
            if (c.decoy() == Decoy.FRACTION_ITEM && restaurant) {
                String[] f = pick(FRACTION_ITEMS);
                items.add(new Item(f[0], 1, bd(f[1])));
            }
            while (items.size() < count) {
                String[] p = pick(restaurant ? DISHES : PRODUCTS);
                int q = rnd.nextInt(5) == 0 ? 2 : 1;
                items.add(new Item(p[0], q, bd(p[1])));
            }
            BigDecimal gross = items.stream().map(Item::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            Item discount = null;
            if (c.discountStyle() != DiscountStyle.NONE) {
                BigDecimal off = pick(DISCOUNT_AMOUNTS);
                if (off.compareTo(gross) >= 0) {
                    off = bd("0.50");
                }
                discount = new Item(pick(DISCOUNTS), 1, off.negate());
                items.add(discount);
            }
            BigDecimal subtotal = items.stream().map(Item::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal taxRate = pick(TAX_RATES);
            BigDecimal tax = money(subtotal.multiply(taxRate));
            BigDecimal surcharge = restaurant && rnd.nextInt(3) == 0 ? money(subtotal.multiply(bd("0.03"))) : BigDecimal.ZERO.setScale(2);
            BigDecimal tip = BigDecimal.ZERO.setScale(2);
            BigDecimal total = subtotal.add(tax).add(surcharge).add(tip);

            // ---- header
            lines.add(PrintLine.center(merchant));
            lines.add(PrintLine.center((100 + rnd.nextInt(9800)) + " " + pick(STREETS)));
            lines.add(PrintLine.center(pick(CITIES) + "  " + (10000 + rnd.nextInt(89999))));
            lines.add(PrintLine.center(String.format("(555) %03d-%04d", rnd.nextInt(1000), rnd.nextInt(10000))));
            lines.add(PrintLine.blank());

            String leftInfo = restaurant ? "Server: " + pick(SERVERS) : "Store " + (100 + rnd.nextInt(900)) + "  Reg " + (1 + rnd.nextInt(9));
            String checkInfo = c.decoy() == Decoy.SLASH_CHECK_NUMBER
                    ? (restaurant ? "Chk " + (char) ('A' + rnd.nextInt(6)) + (1 + rnd.nextInt(30)) + "/1" : "Trans " + (10000 + rnd.nextInt(90000)) + "/1")
                    : (restaurant ? "Check #" + (1000 + rnd.nextInt(9000)) : "Trans #" + (10000 + rnd.nextInt(90000)));

            boolean headerDate = c.datePosition() == DatePosition.HEADER_RIGHT || c.datePosition() == DatePosition.HEADER_LEFT;
            if (headerDate) {
                addDateBlock(first, "purchase", "header", leftInfo);
                lines.add(PrintLine.left(checkInfo));
            } else {
                lines.add(PrintLine.left(leftInfo));
                lines.add(PrintLine.left(checkInfo));
            }
            if (restaurant) {
                lines.add(PrintLine.left("Guests: " + (1 + rnd.nextInt(4))));
            }
            if (c.decoy() == Decoy.OLDER_UNRELATED && !restaurant) {
                LocalDate since = day.minusYears(1 + rnd.nextInt(8)).minusDays(rnd.nextInt(300));
                String s = mmddyyyy(since);
                lines.add(PrintLine.left("Rewards member since " + s));
                dates.add(new PrintedDate(s, since, "unrelated", "header"));
            }
            lines.add(PrintLine.left("-".repeat(width)));

            // ---- items
            for (Item i : items) {
                if (i == discount) {
                    continue;
                }
                String lineTotal = money(i.lineTotal()).toPlainString();
                switch (c.itemLayout()) {
                    case QTY_COLUMN -> lines.add(PrintLine.left(twoCol(i.quantity() + "  " + i.name(), lineTotal)));
                    case QTY_AT_PRICE -> {
                        if (i.quantity() > 1) {
                            lines.add(PrintLine.left(i.name()));
                            lines.add(PrintLine.left(twoCol("  " + i.quantity() + " @ " + i.price().toPlainString(), lineTotal)));
                        } else {
                            lines.add(PrintLine.left(twoCol(i.name(), lineTotal)));
                        }
                    }
                    default -> lines.add(PrintLine.left(twoCol((i.quantity() > 1 ? i.quantity() + " " : "") + i.name(), lineTotal)));
                }
                if (!restaurant) {
                    lines.add(PrintLine.left("    " + (1000000 + rnd.nextInt(9000000))));
                } else if (rnd.nextInt(4) == 0) {
                    lines.add(PrintLine.left("  " + pick(MODIFIERS)));
                }
            }
            lines.add(PrintLine.left("-".repeat(width)));
            String subLabel = pickOf("Subtotal", "Sub-Total", "Subtotal:");
            switch (c.subtotalStyle()) {
                case FOOD_THEN_SUBTOTAL -> {
                    lines.add(PrintLine.left(twoCol("Food Sub-Total", money(gross).toPlainString())));
                    addDiscountLine(discount);
                    lines.add(PrintLine.left(twoCol("Sub-Total", subtotal.toPlainString())));
                }
                case MISPRINTED_ZERO -> {
                    addDiscountLine(discount);
                    lines.add(PrintLine.left(twoCol("Food Sub-Total", subtotal.toPlainString())));
                    lines.add(PrintLine.left(twoCol("Sub-Total", "0.00")));
                }
                case NOT_PRINTED -> addDiscountLine(discount);
                default -> {
                    addDiscountLine(discount);
                    lines.add(PrintLine.left(twoCol(subLabel, subtotal.toPlainString())));
                }
            }
            lines.add(PrintLine.left(twoCol(pickOf("Tax", "Sales Tax", "Taxes:"), tax.toPlainString())));
            if (surcharge.signum() > 0) {
                lines.add(PrintLine.left(twoCol(pickOf("Merchant Fee", "Card Surcharge"), surcharge.toPlainString())));
            }
            lines.add(PrintLine.wide(twoColWide(pickOf("TOTAL", "Total"), total.toPlainString())));
            if (discount != null && c.discountStyle() == DiscountStyle.WITH_SAVINGS_SUMMARY) {
                String saved = money(discount.price().negate()).toPlainString();
                lines.add(PrintLine.center(pickOf("TOTAL SAVINGS " + saved, "You saved $" + saved + " today!")));
            }
            lines.add(PrintLine.blank());

            // ---- payment / card slip
            boolean slip = c.datePosition() == DatePosition.PAYMENT_BLOCK || second != null
                    || c.decoy() == Decoy.CARD_EXPIRY || c.decoy() == Decoy.HYPHEN_REFERENCE;
            if (slip) {
                lines.add(PrintLine.left(twoCol("VISA", total.toPlainString())));
                lines.add(PrintLine.blank());
                lines.add(PrintLine.left(c.decoy() == Decoy.CARD_EXPIRY ? "MERCHANT COPY" : "CARDHOLDER COPY"));
                String card = "****" + String.format("%04d", rnd.nextInt(10000));
                if (c.decoy() == Decoy.CARD_EXPIRY) {
                    // FACTA forbids the expiry on the customer copy, so it only appears on a merchant copy.
                    lines.add(PrintLine.left(twoCol("Card", card + " EXP " + String.format("%02d/%02d", 1 + rnd.nextInt(12), (today.getYear() + 1 + rnd.nextInt(4)) % 100))));
                } else {
                    lines.add(PrintLine.left(twoCol("Card", card)));
                }
                if (c.datePosition() == DatePosition.PAYMENT_BLOCK) {
                    addDateBlock(first, "purchase", "payment", null);
                }
                if (second != null) {
                    // A payment terminal's own date/time lines: labelled, 24h with seconds.
                    String ds = mmddyyyy(second.toLocalDate());
                    lines.add(PrintLine.left(twoCol("Date", ds)));
                    lines.add(PrintLine.left(twoCol("Time", second.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm:ss")))));
                    dates.add(new PrintedDate(ds, second.toLocalDate(), "purchase", "card slip"));
                }
                lines.add(PrintLine.left(twoCol("Auth. code", String.format("%06d", rnd.nextInt(1000000)))));
                if (c.decoy() == Decoy.HYPHEN_REFERENCE) {
                    lines.add(PrintLine.left("Ref " + (1000 + rnd.nextInt(9000)) + "-" + (100000 + rnd.nextInt(900000))
                            + "-" + (10000 + rnd.nextInt(90000)) + "-" + (10000000 + rnd.nextInt(90000000))));
                }
                lines.add(PrintLine.left("APPROVED"));
                lines.add(PrintLine.blank());
            }

            // ---- suggested tip (restaurants, sometimes)
            if (restaurant && rnd.nextBoolean()) {
                lines.add(PrintLine.center("Suggested Gratuity"));
                for (int pct : new int[] {18, 20, 22}) {
                    lines.add(PrintLine.center(pct + "% $ " + money(subtotal.multiply(BigDecimal.valueOf(pct)).movePointLeft(2)).toPlainString()));
                }
                lines.add(PrintLine.blank());
            }

            // ---- footer
            lines.add(PrintLine.center(pickOf("Thank You!", "Thank you for visiting", "Please come again")));
            switch (c.decoy()) {
                case FUTURE_PROMO -> {
                    LocalDate until = day.plusDays(30 + rnd.nextInt(60));
                    String s = mmddyyyy(until);
                    lines.add(PrintLine.center("10% off next visit"));
                    lines.add(PrintLine.center("Valid thru " + s));
                    dates.add(new PrintedDate(s, until, "unrelated", "footer"));
                }
                case RETURN_BY -> {
                    LocalDate until = day.plusDays(30);
                    String s = mmddyyyy(until);
                    lines.add(PrintLine.center("Returns accepted until " + s));
                    dates.add(new PrintedDate(s, until, "unrelated", "footer"));
                }
                case OLDER_UNRELATED -> {
                    if (restaurant) {
                        LocalDate last = day.minusDays(14 + rnd.nextInt(200));
                        String s = mmddyyyy(last);
                        lines.add(PrintLine.center("Rewards: last visit " + s));
                        dates.add(new PrintedDate(s, last, "unrelated", "footer"));
                    }
                }
                default -> {
                }
            }
            if (c.datePosition() == DatePosition.FOOTER) {
                addDateBlock(first, "purchase", "footer", null);
            }
            lines.add(PrintLine.center("www." + merchant.toLowerCase(Locale.US).replaceAll("[^a-z]", "") + ".com"));

            LocalDate expected = dates.stream().filter(d -> d.role().equals("purchase"))
                    .map(PrintedDate::date).min(LocalDate::compareTo).orElseThrow();
            GroundTruth truth = new GroundTruth(seed, c.asMap(), merchant, expected, List.copyOf(dates),
                    List.copyOf(items), subtotal,
                    c.subtotalStyle() == SubtotalStyle.NOT_PRINTED ? null : subtotal, taxRate, tax, surcharge, tip, total);
            return new ReceiptContent(List.copyOf(lines), truth);
        }

        /** Prints a date and its time according to the case's format, label, position and time relation. */
        private void addDateBlock(LocalDateTime when, String role, String where, String leftInfo) {
            String d = formatDate(when.toLocalDate());
            String tm = formatTime(when.toLocalTime());
            dates.add(new PrintedDate(d, when.toLocalDate(), role, where));
            boolean right = c.datePosition() == DatePosition.HEADER_RIGHT;
            DateLabel label = c.dateLabel();
            TimeRelation rel = c.timeRelation();

            if (label == DateLabel.HEADER_ROW) {
                String head;
                String vals;
                if (rel == TimeRelation.SAME_LINE_BEFORE) {
                    head = twoColRaw("Time", "Date", tm.length(), d.length());
                    vals = tm + "  " + d;
                } else {
                    head = twoColRaw("Date", "Time", d.length(), tm.length());
                    vals = d + "  " + tm;
                }
                if (leftInfo != null) {
                    lines.add(PrintLine.left(leftInfo));
                }
                lines.add(right ? PrintLine.right(head) : PrintLine.left(head));
                lines.add(right ? PrintLine.right(vals) : PrintLine.left(vals));
                return;
            }

            String prefix = switch (label) {
                case DATE -> "Date ";
                case DATE_COLON -> "Date: ";
                default -> "";
            };
            List<String> out = new ArrayList<>();
            switch (rel) {
                case SAME_LINE_AFTER -> out.add(prefix + d + " " + tm);
                case SAME_LINE_BEFORE -> out.add(tm + "  " + prefix + d);
                case NEXT_LINE -> {
                    out.add(prefix + d);
                    out.add(tm);
                }
                case LABELLED_LINE -> {
                    out.add(prefix + d);
                    out.add("Time: " + tm);
                }
            }
            for (int k = 0; k < out.size(); k++) {
                String s = out.get(k);
                if (k == 0 && leftInfo != null && right && leftInfo.length() + s.length() + 2 <= width) {
                    lines.add(PrintLine.left(twoCol(leftInfo, s)));
                } else {
                    if (k == 0 && leftInfo != null) {
                        lines.add(PrintLine.left(leftInfo));
                    }
                    lines.add(right ? PrintLine.right(s) : PrintLine.left(s));
                }
            }
        }

        private String formatDate(LocalDate d) {
            String mon = d.getMonth().getDisplayName(TextStyle.SHORT, Locale.US);
            String dow = d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.US);
            return switch (c.dateFormat()) {
                case MM_DD_YYYY -> mmddyyyy(d);
                case MM_DD_YY -> String.format("%02d/%02d/%02d", d.getMonthValue(), d.getDayOfMonth(), d.getYear() % 100);
                case M_D_YYYY -> String.format("%d/%d/%d", d.getMonthValue(), d.getDayOfMonth(), d.getYear());
                case MM_DD_YYYY_DASH -> String.format("%02d-%02d-%d", d.getMonthValue(), d.getDayOfMonth(), d.getYear());
                case MON_DD_YYYY -> String.format("%s %02d, %d", mon, d.getDayOfMonth(), d.getYear());
                case DOW_MON_D_YYYY -> String.format("%s %s %d, %d", dow, mon, d.getDayOfMonth(), d.getYear());
                case DD_MON_YYYY -> String.format("%02d-%s-%d", d.getDayOfMonth(), mon, d.getYear());
                case MON_DD_YY_APOS -> String.format("%s %02d '%02d", mon.toUpperCase(Locale.US), d.getDayOfMonth(), d.getYear() % 100);
                case ISO -> d.toString();
            };
        }

        private String formatTime(LocalTime t) {
            int h12 = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
            String ampm = t.getHour() < 12 ? "AM" : "PM";
            return switch (c.timeFormat()) {
                case H_MM_AMPM -> String.format("%d:%02d %s", h12, t.getMinute(), ampm);
                case HH_MM_AMPM -> String.format("%02d:%02d %s", h12, t.getMinute(), ampm);
                case H_MM_SS_AMPM -> String.format("%d:%02d:%02d %s", h12, t.getMinute(), t.getSecond(), ampm);
                case HH_MM_SS_24 -> String.format("%02d:%02d:%02d", t.getHour(), t.getMinute(), t.getSecond());
                case HH_MM_24 -> String.format("%02d:%02d", t.getHour(), t.getMinute());
                case H_MMAMPM_COMPACT -> String.format("%d:%02d%s", h12, t.getMinute(), ampm);
                case H_MM_P -> String.format("%d:%02d%s", h12, t.getMinute(), ampm.substring(0, 1).toLowerCase(Locale.US));
            };
        }

        /** Prints the discount line in the case's style, or nothing when there is no discount. */
        private void addDiscountLine(Item discount) {
            if (discount == null) {
                return;
            }
            String amt = money(discount.price().negate()).toPlainString();
            String printed = switch (c.discountStyle()) {
                case PARENS -> "(" + amt + ")";
                case TRAILING_MINUS -> amt + "-";
                default -> "-" + amt;
            };
            lines.add(PrintLine.left(twoCol(discount.name(), printed)));
        }

        private String twoCol(String left, String right) {
            int pad = Math.max(1, width - left.length() - right.length());
            return left + " ".repeat(pad) + right;
        }

        private String twoColWide(String left, String right) {
            int w = width / 2;
            int pad = Math.max(1, w - left.length() - right.length());
            return left + " ".repeat(pad) + right;
        }

        /** Header labels over values: each label left-aligned over its value. */
        private static String twoColRaw(String a, String b, int aWidth, int bWidth) {
            return a + " ".repeat(Math.max(2, aWidth + 2 - a.length())) + b;
        }

        private <T> T pick(T[] arr) {
            return arr[rnd.nextInt(arr.length)];
        }

        private String pickOf(String... s) {
            return s[rnd.nextInt(s.length)];
        }
    }

    static String mmddyyyy(LocalDate d) {
        return String.format("%02d/%02d/%d", d.getMonthValue(), d.getDayOfMonth(), d.getYear());
    }

    static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
