package com.bank.management.ledger.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class AccountNumberGeneratorTest {
    private final AccountNumberGenerator generator =
            new AccountNumberGenerator(
                    mock(JdbcTemplate.class),
                    "127",
                    "001");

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
}
