package receipts;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import receipts.gen.ContentGenerator;
import receipts.gen.GenerateReceipts;
import receipts.gen.ReceiptCase;
import receipts.gen.ReceiptContent;
import receipts.gen.ReceiptContent.PrintedDate;

/**
 * Metamorphic checks on receipt text, offline. Each relation changes a generated receipt's
 * printed lines (the "follow-up") and states how the extractor's answer must relate to its
 * answer on the original (the "source"). No ground truth is needed for the follow-up.
 *
 * The lines go through {@link ReceiptDateExtractor#choose} with no TransactionDate, the path
 * the extractor takes for the OCR text of every OCI call.
 */
class MetamorphicTextTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    private static final int SEEDS_PER_CASE = 2;

    /** A follow-up: the changed lines and the answer they must give, given the source's answer. */
    record FollowUp(List<String> lines, Function<LocalDate, LocalDate> expected) {
    }

    /** A metamorphic relation: builds follow-ups from a source receipt. */
    interface Relation {
        List<FollowUp> followUps(ReceiptContent source, Random rnd);
    }

    @TestFactory
    Stream<DynamicTest> relations() {
        return Stream.of(
                DynamicTest.dynamicTest("MR1 reformat the purchase dates: same date", () -> check(MetamorphicTextTest::reformat)),
                DynamicTest.dynamicTest("MR2 add noise lines: same date", () -> check(MetamorphicTextTest::addNoise)),
                DynamicTest.dynamicTest("MR3 reorder lines: same date", () -> check(MetamorphicTextTest::reorder)),
                DynamicTest.dynamicTest("MR4a add a later purchase date: same date", () -> check(MetamorphicTextTest::addLater)),
                DynamicTest.dynamicTest("MR4b add an earlier purchase date: that date", () -> check(MetamorphicTextTest::addEarlier)),
                DynamicTest.dynamicTest("MR5 shift every date by N days: date shifts by N", MetamorphicTextTest::checkShift),
                DynamicTest.dynamicTest("MR6 OCR spacing and letter case: same date", () -> check(MetamorphicTextTest::ocrNoise)));
    }

    // ---- relations

    /** MR1: every purchase date rewritten in each US format. */
    static List<FollowUp> reformat(ReceiptContent src, Random rnd) {
        List<FollowUp> out = new ArrayList<>();
        for (Function<LocalDate, String> fmt : FORMATS) {
            List<String> lines = new ArrayList<>(src.textLines());
            for (PrintedDate d : src.truth().dates()) {
                if (d.role().equals("purchase")) {
                    lines.replaceAll(l -> l.replace(d.text(), fmt.apply(d.date())));
                }
            }
            out.add(new FollowUp(lines, same()));
        }
        return out;
    }

    /** MR2: decoy lines inserted at random positions. Unrelated dates are older or later than the purchase. */
    static List<FollowUp> addNoise(ReceiptContent src, Random rnd) {
        LocalDate p = src.truth().expectedDate();
        List<String> noise = List.of(
                "Rewards member since " + us(p.minusYears(3)),
                "MEMBER SINCE " + us(p.minusDays(400)),
                "Last visit " + us(p.minusDays(20)),
                "Valid thru " + us(p.plusDays(30)),
                "Offer expires " + iso(p.plusDays(10)),
                "Returns accepted until " + us(p.plusDays(30)),
                "(555) 123-4567",
                "Ref 1234-567890-12345-67890123",
                "VISA ****1234 EXP 08/29",
                "Table 12/4  Chk A7/1",
                "1/2 lb Burger            13.50",
                "Store 1752 Reg 03 Trans 10110");
        List<FollowUp> out = new ArrayList<>();
        for (String n : noise) {
            List<String> lines = new ArrayList<>(src.textLines());
            lines.add(rnd.nextInt(lines.size() + 1), n);
            out.add(new FollowUp(lines, same()));
        }
        return out;
    }

    /** MR3: line order does not matter (reversed, rotated, shuffled). */
    static List<FollowUp> reorder(ReceiptContent src, Random rnd) {
        List<String> reversed = new ArrayList<>(src.textLines());
        java.util.Collections.reverse(reversed);
        List<String> rotated = new ArrayList<>(src.textLines());
        java.util.Collections.rotate(rotated, rnd.nextInt(rotated.size()));
        List<String> shuffled = new ArrayList<>(src.textLines());
        java.util.Collections.shuffle(shuffled, rnd);
        return List.of(new FollowUp(reversed, same()), new FollowUp(rotated, same()), new FollowUp(shuffled, same()));
    }

    /** MR4a: a card slip after the purchase (same day or after midnight) does not change the answer. */
    static List<FollowUp> addLater(ReceiptContent src, Random rnd) {
        LocalDate p = src.truth().expectedDate();
        List<FollowUp> out = new ArrayList<>();
        for (LocalDate later : List.of(p, p.plusDays(1))) {
            if (later.isAfter(TODAY)) {
                continue;
            }
            List<String> lines = new ArrayList<>(src.textLines());
            lines.add("Date                  " + us(later));
            lines.add("Time                  00:04:10");
            out.add(new FollowUp(lines, same()));
        }
        return out;
    }

    /** MR4b: an earlier purchase date (check opened before midnight) becomes the answer. */
    static List<FollowUp> addEarlier(ReceiptContent src, Random rnd) {
        LocalDate earlier = src.truth().expectedDate().minusDays(1);
        List<String> lines = new ArrayList<>(src.textLines());
        lines.add(0, "Opened " + us(earlier) + " 11:58 PM");
        return List.of(new FollowUp(lines, x -> earlier));
    }

    /** MR6: OCR-style spaces around separators, upper and lower case, blank lines. */
    static List<FollowUp> ocrNoise(ReceiptContent src, Random rnd) {
        List<String> spaced = src.textLines().stream()
                .map(l -> l.replaceAll("(\\d)/(\\d)", "$1 /$2").replaceAll("(\\d)-(\\d)", "$1 -$2"))
                .toList();
        List<String> upper = src.textLines().stream().map(l -> l.toUpperCase(Locale.US)).toList();
        List<String> lower = src.textLines().stream().map(l -> l.toLowerCase(Locale.US)).toList();
        List<String> blanks = new ArrayList<>();
        src.textLines().forEach(l -> {
            blanks.add(l);
            blanks.add("");
        });
        return List.of(new FollowUp(spaced, same()), new FollowUp(upper, same()),
                new FollowUp(lower, same()), new FollowUp(blanks, same()));
    }

    // ---- running

    private static void check(Relation relation) {
        List<String> failures = new ArrayList<>();
        int followUps = 0;
        for (ReceiptContent src : sources(TODAY)) {
            LocalDate sourceAnswer = answer(src.textLines(), TODAY).orElse(null);
            assertTrue(src.truth().expectedDate().equals(sourceAnswer), "source must be right first: seed " + src.truth().seed());
            Random rnd = new Random(src.truth().seed());
            for (FollowUp f : relation.followUps(src, rnd)) {
                followUps++;
                LocalDate want = f.expected().apply(sourceAnswer);
                LocalDate got = answer(f.lines(), TODAY).orElse(null);
                if (!want.equals(got) && failures.size() < 10) {
                    failures.add("seed " + src.truth().seed() + ": want " + want + ", got " + got + " " + src.truth().variables()
                            + "\n      " + String.join(" | ", f.lines()));
                }
            }
        }
        assertTrue(followUps > 0);
        assertTrue(failures.isEmpty(), failures.size() + " follow-ups broke the relation:\n  " + String.join("\n  ", failures));
    }

    /** MR5: the same receipts generated one year later and 40 days earlier; every date moves with "today". */
    private static void checkShift() {
        List<String> failures = new ArrayList<>();
        for (long shift : new long[] {-40, 365}) {
            LocalDate shiftedToday = TODAY.plusDays(shift);
            List<ReceiptContent> before = sources(TODAY);
            List<ReceiptContent> after = sources(shiftedToday);
            for (int i = 0; i < before.size(); i++) {
                LocalDate a = answer(before.get(i).textLines(), TODAY).orElse(null);
                LocalDate b = answer(after.get(i).textLines(), shiftedToday).orElse(null);
                if (a == null || b == null || !a.plusDays(shift).equals(b)) {
                    failures.add("seed " + before.get(i).truth().seed() + " shift " + shift + ": " + a + " -> " + b);
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static Optional<LocalDate> answer(List<String> lines, LocalDate today) {
        ReceiptDateExtractor.Extraction ex = new ReceiptDateExtractor.Extraction();
        ex.ocrLines.addAll(lines);
        ReceiptDateExtractor.choose(ex, new DateFinder(true, today));
        return ex.date;
    }

    private static List<ReceiptContent> sources(LocalDate today) {
        List<ReceiptContent> out = new ArrayList<>();
        List<ReceiptCase> cases = GenerateReceipts.cases(42);
        for (int k = 0; k < cases.size(); k++) {
            for (int s = 0; s < SEEDS_PER_CASE; s++) {
                out.add(ContentGenerator.generate(cases.get(k), 7000L * k + s, today));
            }
        }
        return out;
    }

    private static Function<LocalDate, LocalDate> same() {
        return x -> x;
    }

    private static String us(LocalDate d) {
        return String.format("%02d/%02d/%d", d.getMonthValue(), d.getDayOfMonth(), d.getYear());
    }

    private static String iso(LocalDate d) {
        return d.toString();
    }

    private static final List<Function<LocalDate, String>> FORMATS = List.of(
            MetamorphicTextTest::us,
            d -> String.format("%02d/%02d/%02d", d.getMonthValue(), d.getDayOfMonth(), d.getYear() % 100),
            d -> String.format("%d/%d/%d", d.getMonthValue(), d.getDayOfMonth(), d.getYear()),
            d -> String.format("%02d-%02d-%d", d.getMonthValue(), d.getDayOfMonth(), d.getYear()),
            d -> String.format("%s %d, %d", mon(d), d.getDayOfMonth(), d.getYear()),
            d -> String.format("%s %d %d", d.getMonth().getDisplayName(TextStyle.FULL, Locale.US), d.getDayOfMonth(), d.getYear()),
            d -> String.format("%02d-%s-%d", d.getDayOfMonth(), mon(d), d.getYear()),
            d -> String.format("%s %02d '%02d", mon(d).toUpperCase(Locale.US), d.getDayOfMonth(), d.getYear() % 100),
            MetamorphicTextTest::iso);

    private static String mon(LocalDate d) {
        return d.getMonth().getDisplayName(TextStyle.SHORT, Locale.US);
    }
}
