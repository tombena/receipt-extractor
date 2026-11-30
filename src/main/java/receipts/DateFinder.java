package receipts;

import java.time.LocalDate;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds dates in free OCR text. Used as a fallback when the receipt model's
 * TransactionDate field is missing or unparseable.
 *
 * Covers ISO (2026-11-26), numeric (11/26/2026, 11-26-26, 26.11.26) and
 * English month names (Nov 26, 2026 / 26 November 2026 / NOV 26 '26). Rejects dates in
 * the future and dates before 2000, skips lines about unrelated dates (member since,
 * valid thru, return by), and returns the earliest plausible match.
 */
public final class DateFinder {

    /** US receipts: 03/04/2026 reads as March 4. Flips automatically when one reading is impossible. */
    private final boolean monthFirst;
    private final LocalDate today;

    private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);

    // OCR can insert a space around the hyphens (2026 -03 -27).
    private static final Pattern ISO =
            Pattern.compile("\\b(\\d{4}) ?- ?(\\d{1,2}) ?- ?(\\d{1,2})\\b");

    // Three numeric parts are required, so a card expiry like 12/28 never matches.
    // A single space is allowed around separators because OCR sometimes inserts one (11 /11/ 2026).
    private static final Pattern NUMERIC =
            Pattern.compile("(?<![\\d/.\\-])(\\d{1,2}) ?([/.\\-]) ?(\\d{1,2}) ?\\2 ?(\\d{4}|\\d{2})(?![\\d/.\\-])");

    private static final String MONTHS =
            "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?"
            + "|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?";

    // Nov 26, 2026  /  November 26 2026  /  Nov 26th, 26  /  NOV 26 '26
    private static final Pattern MONTH_DAY_YEAR = Pattern.compile(
            "\\b" + MONTHS + "\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+['\u2019]?(\\d{4}|\\d{2})\\b",
            Pattern.CASE_INSENSITIVE);

    // 26 Nov 2026  /  26-Nov-2026  /  26 November, 2026
    // The day can't follow a colon or digit, so the seconds in "15:51:23  Jul 25, 2026" are not a day.
    private static final Pattern DAY_MONTH_YEAR = Pattern.compile(
            "(?<![:\\d])\\b(\\d{1,2})(?:st|nd|rd|th)?[\\s\\-]+" + MONTHS + ",?[\\s\\-]+(\\d{4}|\\d{2})\\b",
            Pattern.CASE_INSENSITIVE);

    public DateFinder() {
        this(true, LocalDate.now());
    }

    public DateFinder(boolean monthFirst, LocalDate today) {
        this.monthFirst = monthFirst;
        this.today = today;
    }

    /**
     * Lines whose dates are never the purchase date: loyalty, promotions, return policies,
     * prescriptions. Matched case-insensitively anywhere in the line.
     */
    private static final Pattern UNRELATED = Pattern.compile(
            "\\b(member|since|last\\s+visit|valid|thru|through|until|expires?|expiration|returns?"
            + "|offer|birthday|renew\\w*|filled|rx)\\b",
            Pattern.CASE_INSENSITIVE);

    /** True if a line's dates are unrelated to the purchase, e.g. "Member since 03/12/2019". */
    public static boolean isUnrelated(String line) {
        return line != null && UNRELATED.matcher(line).find();
    }

    /** Earliest plausible purchase date across all lines, if any. */
    public Optional<LocalDate> find(List<String> lines) {
        return purchaseDates(lines).stream().min(LocalDate::compareTo);
    }

    /** Every plausible date on lines that are not {@linkplain #isUnrelated unrelated}, in line order. */
    public List<LocalDate> purchaseDates(List<String> lines) {
        List<LocalDate> out = new ArrayList<>();
        for (String line : lines) {
            if (!isUnrelated(line)) {
                out.addAll(findAll(line));
            }
        }
        return out;
    }

    /** A numeric date whose year OCR cut short: "10-17-2" or "10/17/202" for 10/17/2026. */
    private static final Pattern CUT_OFF_YEAR =
            Pattern.compile("(?<![\\d/.\\-])(\\d{1,2}) ?([/.\\-]) ?(\\d{1,2}) ?\\2 ?(\\d|\\d{3})(?![\\d/.\\-])");

    /**
     * Dates whose printed year OCR cut short, completed with the latest year that starts with the
     * digits read and keeps the date in the past year ("10-17-2" read on 2026-11-30 is 2026-10-17).
     * A last resort, used only when no full date is printed and the model gives none either.
     */
    public List<LocalDate> cutOffYearDates(List<String> lines) {
        List<LocalDate> out = new ArrayList<>();
        for (String line : lines) {
            if (line == null || isUnrelated(line)) {
                continue;
            }
            Matcher m = CUT_OFF_YEAR.matcher(line);
            while (m.find()) {
                int a = toInt(m.group(1));
                int b = toInt(m.group(3));
                int month = monthFirst ? a : b;
                int day = monthFirst ? b : a;
                for (int year = today.getYear(); year >= today.getYear() - 1; year--) {
                    if (!Integer.toString(year).startsWith(m.group(4))) {
                        continue;
                    }
                    List<LocalDate> found = new ArrayList<>();
                    addIfPlausible(found, year, month, day);
                    if (!found.isEmpty() && found.get(0).isAfter(today.minusYears(1))) {
                        out.addAll(found);
                        break;
                    }
                }
            }
        }
        return out;
    }

    /** Parses a single value, e.g. the raw text of the model's TransactionDate field. */
    public Optional<LocalDate> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        return findAll(text).stream().findFirst();
    }

    /** All plausible dates in one line of text, in order of appearance by pattern. */
    public List<LocalDate> findAll(String text) {
        List<LocalDate> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }

        Matcher m = ISO.matcher(text);
        while (m.find()) {
            addIfPlausible(out, toInt(m.group(1)), toInt(m.group(2)), toInt(m.group(3)));
        }

        m = NUMERIC.matcher(text);
        while (m.find()) {
            int a = toInt(m.group(1));
            int b = toInt(m.group(3));
            int year = expandYear(m.group(4));
            int month = monthFirst ? a : b;
            int day = monthFirst ? b : a;
            if (month > 12 && day <= 12) { // impossible reading: flip
                int t = month;
                month = day;
                day = t;
            }
            addIfPlausible(out, year, month, day);
        }

        m = MONTH_DAY_YEAR.matcher(text);
        java.util.Set<Integer> monthDayStarts = new java.util.HashSet<>();
        while (m.find()) {
            monthDayStarts.add(m.start(1));
            addIfPlausible(out, expandYear(m.group(3)), monthNumber(m.group(1)), toInt(m.group(2)));
        }

        m = DAY_MONTH_YEAR.matcher(text);
        while (m.find()) {
            // In "Reg 1  Sep 20, 2026" the month starts a month-day-year date; "1 Sep 20" is not a second one.
            if (monthDayStarts.contains(m.start(2))) {
                continue;
            }
            addIfPlausible(out, expandYear(m.group(3)), monthNumber(m.group(2)), toInt(m.group(1)));
        }
        return out;
    }

    private void addIfPlausible(List<LocalDate> out, int year, int month, int day) {
        if (month < 1 || month > 12 || day < 1 || day > 31) {
            return;
        }
        LocalDate d;
        try {
            d = LocalDate.of(year, month, day);
        } catch (java.time.DateTimeException e) {
            return; // e.g. Feb 30
        }
        if (d.isBefore(MIN_DATE) || d.isAfter(today)) {
            return;
        }
        out.add(d);
    }

    private static int expandYear(String y) {
        int v = toInt(y);
        return y.length() == 2 ? 2000 + v : v;
    }

    private static int monthNumber(String name) {
        String key = name.replace(".", "").toLowerCase(Locale.ROOT);
        for (Month month : Month.values()) {
            String full = month.getDisplayName(TextStyle.FULL, Locale.ENGLISH).toLowerCase(Locale.ROOT);
            if (full.startsWith(key.substring(0, 3))) {
                return month.getValue();
            }
        }
        return -1;
    }

    private static int toInt(String s) {
        return Integer.parseInt(s);
    }
}
