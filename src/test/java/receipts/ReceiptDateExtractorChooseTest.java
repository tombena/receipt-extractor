package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** How the extractor combines OCI's TransactionDate with the OCR text. Offline; shapes taken from generated receipts that failed on OCI. */
class ReceiptDateExtractorChooseTest {

    private final DateFinder finder = new DateFinder(true, LocalDate.of(2026, 11, 27));

    private ReceiptDateExtractor.Extraction choose(LocalDate model, String... lines) {
        ReceiptDateExtractor.Extraction ex = new ReceiptDateExtractor.Extraction();
        ex.modelDate = Optional.ofNullable(model);
        ex.ocrLines.addAll(List.of(lines));
        ReceiptDateExtractor.choose(ex, finder);
        return ex;
    }

    @Test
    void ignoresModelDateThatIsNotPrinted() { // case-001: model said 05'11
        var ex = choose(LocalDate.of(2026, 5, 11), "11:47 PM  Sat May 30, 2026", "Date      05/31/2026", "Time        00:03:33");
        assertEquals(LocalDate.of(2026, 5, 30), ex.date.orElseThrow());
        assertTrue(ex.source.contains("not printed"), ex.source);
    }

    @Test
    void prefersOlderPurchaseDateOverModelsLaterOne() { // case-006: model picked the card slip after midnight
        var ex = choose(LocalDate.of(2025, 12, 4), "Date      12/04/2025", "Time        00:00:39",
                "Valid thru 02/08/2026", "Date 03-Dec-2025 11:31p");
        assertEquals(LocalDate.of(2025, 12, 3), ex.date.orElseThrow());
    }

    @Test
    void readsApostropheYearWhenModelHasNoDate() { // case-013
        var ex = choose(null, "JAN 06 '26", "Time: 11:54:56 PM", "Date      01/07/2026", "Time        00:08:56");
        assertEquals(LocalDate.of(2026, 1, 6), ex.date.orElseThrow());
    }

    @Test
    void ignoresMemberSinceDate() { // case-007 / case-009 if OCI had not got it right
        var ex = choose(LocalDate.of(2026, 3, 8), "7:01p  MAR 08 '26", "Rewards member since 06/02/2021");
        assertEquals(LocalDate.of(2026, 3, 8), ex.date.orElseThrow());
        assertTrue(ex.source.contains("agrees"), ex.source);
    }

    @Test
    void fallsBackToModelWhenOcrHasNoDate() {
        var ex = choose(LocalDate.of(2026, 2, 2), "Thank you", "TOTAL 12.00");
        assertEquals(LocalDate.of(2026, 2, 2), ex.date.orElseThrow());
    }

    @org.junit.jupiter.api.Test
    void showsYearNeedsTheYearDigits() {
        org.junit.jupiter.api.Assertions.assertTrue(ReceiptDateExtractor.showsYear("10/17/2026", 2026));
        org.junit.jupiter.api.Assertions.assertTrue(ReceiptDateExtractor.showsYear("JUN 10 '26", 2026));
        org.junit.jupiter.api.Assertions.assertFalse(ReceiptDateExtractor.showsYear("10-17-2", 2002), "cut-off year");
        org.junit.jupiter.api.Assertions.assertFalse(ReceiptDateExtractor.showsYear("6/14", 2026), "no year");
    }
}
