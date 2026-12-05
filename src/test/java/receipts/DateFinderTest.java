package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DateFinderTest {

    private final DateFinder finder = new DateFinder(true, LocalDate.of(2026, 11, 27));

    private Optional<LocalDate> find(String... lines) {
        return finder.find(List.of(lines));
    }

    @Test
    void usNumericFormats() {
        assertEquals(LocalDate.of(2026, 11, 26), find("11/26/2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("11/26/26 7:42 PM").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("Date: 11-26-2026").orElseThrow());
    }

    @Test
    void toleratesOcrSpacesAroundSeparators() {
        assertEquals(LocalDate.of(2026, 10, 9), find("Server: Sam 10 /09/ 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 10, 9), find("10/09 /2026 7:15 PM").orElseThrow());
    }

    @Test
    void ambiguousIsMonthFirst() {
        assertEquals(LocalDate.of(2026, 3, 4), find("03/04/2026").orElseThrow());
    }

    @Test
    void flipsWhenMonthFirstIsImpossible() {
        assertEquals(LocalDate.of(2026, 11, 26), find("26/11/2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("26.11.26").orElseThrow());
    }

    @Test
    void isoAndMonthNames() {
        assertEquals(LocalDate.of(2026, 11, 26), find("2026-11-26 19:42").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("Nov 26, 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("November 26 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("26 Nov 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 9, 5), find("Sept. 5th, 2026").orElseThrow());
    }

    @Test
    void ignoresCardExpiryAndPhoneNumbers() {
        assertTrue(find("EXP 12/28", "Tel 404-555-1234").isEmpty());
        assertEquals(LocalDate.of(2026, 11, 26), find("VISA ****1234 EXP 12/28", "11/26/26").orElseThrow());
    }

    @Test
    void rejectsFutureAndPre2000() {
        assertTrue(find("12/25/2026").isEmpty());
        assertTrue(find("01/01/1999").isEmpty());
    }

    @Test
    void keepsEarliestPlausible() {
        assertEquals(LocalDate.of(2026, 11, 20), find("Printed 11/26/2026", "Order 11/20/2026").orElseThrow());
    }

    @Test
    void numberBeforeAMonthDayDateIsNotADay() {
        // Found by the generator: "Reg 1  Sep 20, 2026" was also read as "1 Sep 20" = 2020-09-01.
        assertEquals(LocalDate.of(2026, 9, 20), find("Store 245  Reg 1        Sep 20, 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 2, 5), find("Store 847  Reg 2        FEB 05 '26").orElseThrow());
        assertEquals(LocalDate.of(2026, 1, 26), find("Store 959  Reg 3 Jan 26, 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 26), find("26 Nov 2026").orElseThrow());
    }

    @Test
    void readsApostropheYear() {
        assertEquals(LocalDate.of(2026, 3, 4), find("MAR 04 '26").orElseThrow());
        assertEquals(LocalDate.of(2026, 3, 4), find("7:15p  Mar 4 ’26").orElseThrow());
    }

    @Test
    void skipsUnrelatedDates() {
        assertEquals(LocalDate.of(2026, 10, 9),
                find("Rewards member since 03/12/2019", "10/09/2026 7:15 PM").orElseThrow());
        assertEquals(LocalDate.of(2026, 10, 9),
                find("Rewards: last visit 08/01/2026", "Date: 10/09/2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 10, 9),
                find("Valid thru 11/01/2026", "Returns accepted until 11/08/2026", "10/09/2026").orElseThrow());
        assertTrue(find("Member since 03/12/2019").isEmpty());
    }

    // Found by MetamorphicTextTest (step 4).
    @Test
    void timeBeforeMonthNameDateIsNotADay() {
        assertEquals(LocalDate.of(2026, 7, 25), find("15:51:23  Jul 25, 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 7, 25), find("7:15 PM 25-Jul-2026").orElseThrow());
    }

    @Test
    void isoToleratesOcrSpaces() {
        assertEquals(LocalDate.of(2026, 3, 27), find("2026 -03 -27 19:15").orElseThrow());
        assertEquals(LocalDate.of(2026, 3, 27), find("2026- 03- 27").orElseThrow());
    }

    @Test
    void cutOffYearIsCompletedWithinThePastYear() {
        assertEquals(List.of(LocalDate.of(2026, 10, 17)), finder.cutOffYearDates(List.of("Date: 10-17-2", "12:53p")));
        assertEquals(List.of(LocalDate.of(2026, 3, 4)), finder.cutOffYearDates(List.of("03/04/202")));
        // December 2026 would be in the future, so it is December 2025.
        assertEquals(List.of(LocalDate.of(2025, 12, 9)), finder.cutOffYearDates(List.of("12-09-2")));
        assertEquals(List.of(), finder.cutOffYearDates(List.of("Valid thru 10-17-2", "Ref 4-5-7", "10-17-26")),
                "unrelated lines, years that start with another digit, and full dates are not cut off");
    }
}
