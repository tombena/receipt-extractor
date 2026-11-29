package receipts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AmountsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "18.75                 | 18.75",
            "Subtotal: 12.36       | 12.36",
            "18% $ 3.75            | 3.75",
            "TOTAL $ 9.64         | 9.64",
            "$1,234.50             | 1234.50",
            "Coupon -3.00          | -3.00",
            "Coupon -$3.00         | -3.00",
            "Coupon $-3.00         | -3.00",
            "Member Savings (1.25) | -1.25",
            "Member Savings 1.25-  | -1.25",
            "2 VISA 9.64          | 9.64",
    })
    void readsTheLastAmount(String line, String expected) {
        assertEquals(Optional.of(new BigDecimal(expected)), Amounts.last(line));
    }

    @ParameterizedTest
    @ValueSource(strings = {"4:38:19 PM", "11/12/2026", "4417-220913-30552-11873", "Guests: 1", "Till: 220913",
            "(555) 404-1188", "C7/1", "v1.2.3", "IP 10.0.0.12"})
    void ignoresThingsThatAreNotAmounts(String line) {
        assertEquals(List.of(), Amounts.findAll(line));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Subtotal: 12.36 | Subtotal:", "Pork Belly Bowl 18.75 | Pork Belly Bowl", "6.89 | ''"})
    void labelIsTheTextBeforeTheAmount(String line, String label) {
        assertEquals(label, Amounts.labelBeforeLast(line));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"18.75 | 18.75", "$6.89 | 6.89", "-1.00 | -1.00", "1 | 1", "2.5 | 2.5", "1,000 | 1000"})
    void parsesFieldValues(String text, String expected) {
        assertEquals(Optional.of(new BigDecimal(expected)), Amounts.parse(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "abc", "1.00 2.00"})
    void rejectsFieldValuesThatAreNotOneAmount(String text) {
        assertEquals(Optional.empty(), Amounts.parse(text));
    }

    @org.junit.jupiter.api.Test
    void onlyAmount() {
        assertTrue(Amounts.isOnlyAmount("9.64"));
        assertTrue(Amounts.isOnlyAmount("$ 9.64"));
        assertTrue(Amounts.isOnlyAmount("USD 9.64"));
        assertFalse(Amounts.isOnlyAmount("Total 9.64"));
        assertFalse(Amounts.isOnlyAmount("1183582"));
    }
}
