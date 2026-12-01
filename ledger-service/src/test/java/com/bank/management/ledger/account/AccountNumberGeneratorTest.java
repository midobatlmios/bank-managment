package com.bank.management.ledger.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class AccountNumberGeneratorTest {
    private static final long MAX_SEQUENCE = 9_999_999_999_999_999L;
    private static final String SELECT_NEXT = "SELECT next_value FROM account_number_seq WHERE id = 1 FOR UPDATE";
    private static final String UPDATE_NEXT = "UPDATE account_number_seq SET next_value = ? WHERE id = 1";

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final AccountNumberGenerator generator = new AccountNumberGenerator(jdbcTemplate, "127", "001");

    @Test
    void generatedNumberHasTheRequiredLengthAndValidKey() {
        String accountNumber = generator.generate(1);

        assertEquals(24, accountNumber.length());
        assertTrue(generator.isValid(accountNumber));
        assertEquals("127001", accountNumber.substring(0, 6));
    }

    @Test
    void changingOneDigitMakesTheNumberInvalid() {
        String accountNumber = generator.generate(123456789);
        char replacement = accountNumber.charAt(10) == '0' ? '1' : '0';
        String changed = accountNumber.substring(0, 10)
                + replacement
                + accountNumber.substring(11);

        assertFalse(generator.isValid(changed));
    }

    @Test
    void malformedNumbersAreInvalid() {
        assertFalse(generator.isValid(null));
        assertFalse(generator.isValid(""));
        assertFalse(generator.isValid("127001000000000000000000"));
        assertFalse(generator.isValid("ABC0010000000000000000000"));
    }

    /**
     * Worked by hand (DESIGN §8.2): base = 127 001 0000000000000001 (22 digits).
     * 1270010000000000000001 mod 97 = 88, so the key is 97 - 88 = 09 (always two digits).
     */
    @Test
    void knownExampleHasTheExpectedCheckKey() {
        assertEquals("127001000000000000000109", generator.generate(1));
        assertEquals("127001000000000012345635", generator.generate(123456));
    }

    /** When the base is a multiple of 97 the key is 97 (never 00). Sequence 10 is such a case. */
    @Test
    void checkKeyCanBe97() {
        String accountNumber = generator.generate(10);

        assertEquals("97", accountNumber.substring(22));
        assertTrue(generator.isValid(accountNumber));
    }

    @Test
    void numberFromAnotherBankOrBranchIsInvalidHereEvenWithACorrectKey() {
        String otherBank = new AccountNumberGenerator(jdbcTemplate, "128", "001").generate(1);
        String otherBranch = new AccountNumberGenerator(jdbcTemplate, "127", "002").generate(1);

        assertFalse(generator.isValid(otherBank));
        assertFalse(generator.isValid(otherBranch));
    }

    @Test
    void swappingTwoDigitsIsCaught() {
        String accountNumber = generator.generate(123456789);
        char[] digits = accountNumber.toCharArray();
        int i = 14; // a position inside the sequence where the two digits differ
        while (digits[i] == digits[i + 1]) {
            i++;
        }
        char tmp = digits[i];
        digits[i] = digits[i + 1];
        digits[i + 1] = tmp;

        assertFalse(generator.isValid(new String(digits)));
    }

    @Test
    void sequenceMustFitInSixteenDigits() {
        assertThrows(IllegalArgumentException.class, () -> generator.generate(0));
        assertThrows(IllegalArgumentException.class, () -> generator.generate(MAX_SEQUENCE + 1));
        assertTrue(generator.isValid(generator.generate(MAX_SEQUENCE)));
    }

    @Test
    void bankAndBranchCodesMustBeThreeDigits() {
        assertThrows(IllegalArgumentException.class, () -> new AccountNumberGenerator(jdbcTemplate, "12", "001"));
        assertThrows(IllegalArgumentException.class, () -> new AccountNumberGenerator(jdbcTemplate, "127", "0A1"));
        assertThrows(IllegalArgumentException.class, () -> new AccountNumberGenerator(jdbcTemplate, null, "001"));
    }

    @Test
    void generateNextUsesTheSequenceAndMovesItOn() {
        when(jdbcTemplate.queryForObject(SELECT_NEXT, Long.class)).thenReturn(1L);
        when(jdbcTemplate.update(UPDATE_NEXT, 2L)).thenReturn(1);

        assertEquals("127001000000000000000109", generator.generateNext());
        verify(jdbcTemplate).update(UPDATE_NEXT, 2L);
    }

    /** The last number can still be used once; the sequence just isn't moved past the maximum. */
    @Test
    void lastSequenceValueIsUsedWithoutMovingOn() {
        when(jdbcTemplate.queryForObject(SELECT_NEXT, Long.class)).thenReturn(MAX_SEQUENCE);

        assertTrue(generator.isValid(generator.generateNext()));
        verify(jdbcTemplate, never()).update(anyString(), eq(MAX_SEQUENCE + 1));
    }

    @Test
    void brokenSequenceFailsInsteadOfGivingABadNumber() {
        when(jdbcTemplate.queryForObject(SELECT_NEXT, Long.class)).thenReturn(null, 0L, MAX_SEQUENCE + 1, 5L);
        when(jdbcTemplate.update(UPDATE_NEXT, 6L)).thenReturn(0);

        assertThrows(IllegalStateException.class, generator::generateNext); // null (no row)
        assertThrows(IllegalStateException.class, generator::generateNext); // 0
        assertThrows(IllegalStateException.class, generator::generateNext); // past the max
        assertThrows(IllegalStateException.class, generator::generateNext); // update hit no row
    }
}
