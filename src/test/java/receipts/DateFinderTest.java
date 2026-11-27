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
        assertEquals(LocalDate.of(2026, 11, 11), find("Server: Alex 11 /11/ 2026").orElseThrow());
        assertEquals(LocalDate.of(2026, 11, 11), find("11/11 /2026 6:08 PM").orElseThrow());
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
}
