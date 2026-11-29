package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.idempotency.IdempotencyKeys;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.math.BigDecimal;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class TransferRequestValidationTest {
    private static final String VALID_NUMBER = "127001000000000000000155";

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @Test
    void validRequestHasNoViolations() {
        assertEquals(Set.of(), invalidFields(new TransferRequest(1L, VALID_NUMBER, new BigDecimal("800.00"), "Rent")));
        assertEquals(Set.of(), invalidFields(new TransferRequest(1L, VALID_NUMBER, new BigDecimal("0.01"), null)));
    }

    @Test
    void amountMustBePositive() {
        assertEquals(Set.of("amount"), invalidFields(request(new BigDecimal("0"))));
        assertEquals(Set.of("amount"), invalidFields(request(new BigDecimal("-5.00"))));
        assertEquals(Set.of("amount"), invalidFields(request(null)));
    }

    @Test
    void amountHasAtMostTwoDecimals() {
        assertEquals(Set.of("amount"), invalidFields(request(new BigDecimal("10.001"))));
    }

    @Test
    void descriptionIsAtMost140Characters() {
        assertEquals(Set.of(), invalidFields(
                new TransferRequest(1L, VALID_NUMBER, BigDecimal.TEN, "x".repeat(140))));
        assertEquals(Set.of("description"), invalidFields(
                new TransferRequest(1L, VALID_NUMBER, BigDecimal.TEN, "x".repeat(141))));
    }

    @Test
    void destinationMustBeA24DigitNumber() {
        assertEquals(Set.of("toAccountNumber"), invalidFields(
                new TransferRequest(1L, "12345", BigDecimal.TEN, null)));
        assertEquals(Set.of("toAccountNumber"), invalidFields(
                new TransferRequest(1L, "12700100000000000000015A", BigDecimal.TEN, null)));
        assertEquals(Set.of("toAccountNumber"), invalidFields(
                new TransferRequest(1L, null, BigDecimal.TEN, null)));
    }

    @Test
    void sourceAccountIdIsRequiredAndPositive() {
        assertEquals(Set.of("fromAccountId"), invalidFields(
                new TransferRequest(null, VALID_NUMBER, BigDecimal.TEN, null)));
        assertEquals(Set.of("fromAccountId"), invalidFields(
                new TransferRequest(0L, VALID_NUMBER, BigDecimal.TEN, null)));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "        ", "1234567"})
    void idempotencyKeyShorterThan8IsRejected(String key) {
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> IdempotencyKeys.requireValid(key));
        assertEquals(ErrorCode.VALIDATION_FAILED, exception.getErrorCode());
    }

    @Test
    void idempotencyKeyLongerThan64IsRejected() {
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> IdempotencyKeys.requireValid("k".repeat(65)));
        assertEquals(ErrorCode.VALIDATION_FAILED, exception.getErrorCode());
    }

    @Test
    void idempotencyKeyOf8To64CharactersIsAccepted() {
        assertDoesNotThrow(() -> IdempotencyKeys.requireValid("12345678"));
        assertDoesNotThrow(() -> IdempotencyKeys.requireValid("k".repeat(64)));
        assertTrue(IdempotencyKeys.MIN_LENGTH == 8 && IdempotencyKeys.MAX_LENGTH == 64);
    }

    private static TransferRequest request(BigDecimal amount) {
        return new TransferRequest(1L, VALID_NUMBER, amount, null);
    }

    private static Set<String> invalidFields(TransferRequest request) {
        return validator.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }
}
