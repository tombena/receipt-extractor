package receipts;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dollar amounts in receipt text, as exact {@link BigDecimal}s with two decimals. Never floating point.
 *
 * <p>An amount has exactly two decimals ({@code 6.89}, {@code 1,234.50}, {@code $ 3.75}). It is negative
 * when written {@code -3.00}, {@code -$3.00}, {@code $-3.00}, {@code (3.00)} or {@code 3.00-}, the ways US
 * tills print discounts. Times ({@code 4:38:19}), dates and long reference numbers are not amounts.
 */
final class Amounts {

    private Amounts() {
    }

    private static final Pattern AMOUNT = Pattern.compile(
            "(?<![\\w.,:/])(?<open>\\()?(?<minus>-)?\\s?\\$?\\s?(?<minus2>-)?"
                    + "(?<int>\\d{1,3}(?:,\\d{3})+|\\d+)\\.(?<cents>\\d{2})"
                    + "(?<close>\\))?(?<trail>-)?(?![\\w.,:/])");

    /** Every amount in one line of text, left to right. */
    static List<BigDecimal> findAll(String text) {
        List<BigDecimal> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        Matcher m = AMOUNT.matcher(text);
        while (m.find()) {
            out.add(toAmount(m));
        }
        return out;
    }

    /** The last amount in a line, which on receipts is the price column. */
    static Optional<BigDecimal> last(String text) {
        List<BigDecimal> all = findAll(text);
        return all.isEmpty() ? Optional.empty() : Optional.of(all.get(all.size() - 1));
    }

    /** The text of a line before its last amount, trimmed: the label of a "label amount" line. */
    static String labelBeforeLast(String text) {
        Matcher m = AMOUNT.matcher(text);
        int start = -1;
        while (m.find()) {
            start = m.start();
        }
        return start < 0 ? text.strip() : text.substring(0, start).strip();
    }

    /** True when the line holds one amount and nothing else (apart from a currency word). */
    static boolean isOnlyAmount(String text) {
        if (text == null) {
            return false;
        }
        Matcher m = AMOUNT.matcher(text.strip());
        if (!m.find()) {
            return false;
        }
        String rest = (text.strip().substring(0, m.start()) + text.strip().substring(m.end()))
                .replaceAll("(?i)\\bUSD\\b", "").strip();
        return rest.isEmpty();
    }

    /**
     * Reads one value such as OCI's field text ({@code "18.75"}, {@code "$6.89"}, {@code "-1.00"}).
     * Whole numbers ({@code "3"}) are read too, since OCI writes quantities that way.
     */
    static Optional<BigDecimal> parse(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        List<BigDecimal> all = findAll(text);
        if (all.size() == 1) {
            return Optional.of(all.get(0));
        }
        String plain = text.strip().replace(",", "");
        if (plain.matches("-?\\d+(\\.\\d+)?")) {
            return Optional.of(new BigDecimal(plain));
        }
        return Optional.empty();
    }

    private static BigDecimal toAmount(Matcher m) {
        BigDecimal value = new BigDecimal(m.group("int").replace(",", "") + "." + m.group("cents"));
        boolean negative = m.group("minus") != null || m.group("minus2") != null || m.group("trail") != null
                || (m.group("open") != null && m.group("close") != null);
        return negative ? value.negate() : value;
    }
}
