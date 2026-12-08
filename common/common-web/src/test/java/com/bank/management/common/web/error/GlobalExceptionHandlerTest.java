package com.bank.management.common.web.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.bank.management.common.core.error.ApiFieldError;
import com.bank.management.common.core.error.DuplicateException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.InvalidFieldException;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

class GlobalExceptionHandlerTest {
    private static final String CORRELATION_ID = "request-42";

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void mapsBusinessExceptionToItsStatusAndErrorCode() {
        MockHttpServletRequest request = request();

        var response = handler.handleBusinessException(
                new NotFoundException("Account was not found"),
                request);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals(ErrorCode.NOT_FOUND.name(), response.getBody().code());
        assertEquals("Account was not found", response.getBody().message());
        assertEquals(CORRELATION_ID, response.getBody().correlationId());
        assertEquals(CORRELATION_ID, response.getHeaders().getFirst(CorrelationIdFilter.HEADER_NAME));
        assertEquals("/api/accounts/1", response.getBody().path());
    }

    @Test
    void duplicateNamesItsFieldInTheErrors() {
        var response = handler.handleBusinessException(
                new DuplicateException("email", "Email is already registered"),
                request());

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(ErrorCode.DUPLICATE.name(), response.getBody().code());
        assertEquals(
                List.of(new ApiFieldError("email", "Email is already registered")),
                response.getBody().errors());
    }

    @Test
    void invalidFieldIs400NamingTheField() {
        var response = handler.handleBusinessException(
                new InvalidFieldException("currentPassword", "is wrong"), request());

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorCode.VALIDATION_FAILED.name(), response.getBody().code());
        assertEquals(List.of(new ApiFieldError("currentPassword", "is wrong")), response.getBody().errors());
    }

    @Test
    void otherBusinessErrorsHaveNoFieldErrors() {
        var response = handler.handleBusinessException(new NotFoundException("Account was not found"), request());

        assertEquals(List.of(), response.getBody().errors());
    }

    @Test
    void mapsValidationErrorsToBadRequestWithFieldDetails() throws Exception {
        var response = handler.handleValidationException(validationException(), request());

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorCode.VALIDATION_FAILED.name(), response.getBody().code());
        assertEquals(1, response.getBody().errors().size());
        assertEquals(new ApiFieldError("amount", "must be positive"), response.getBody().errors().get(0));
    }

    @Test
    void mapsMethodParameterValidationErrorsToBadRequest() throws Exception {
        var response = handler.handleMethodValidationException(methodValidationException(), request());

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorCode.VALIDATION_FAILED.name(), response.getBody().code());
        assertEquals(new ApiFieldError("amount", "must be positive"), response.getBody().errors().get(0));
    }

    record Line(BigDecimal amount) {
    }

    record Entry(LocalDate day, List<Line> lines) {
    }

    /** A wrong type inside the JSON names the field (with its place in a list), never the value. */
    @Test
    void wrongTypeInsideJsonNamesTheFieldPath() {
        ObjectMapper json = new ObjectMapper();

        Throwable wrongDate = assertThrowsJackson(() -> json.readValue("{\"day\":\"yesterday\"}", Entry.class));
        Throwable wrongAmount = assertThrowsJackson(
                () -> json.readValue("{\"lines\":[{\"amount\":1},{\"amount\":\"abc\"}]}", Entry.class));
        Throwable brokenJson = assertThrowsJackson(() -> json.readValue("{not json", Entry.class));

        assertEquals("day", GlobalExceptionHandler.jsonField(wrongDate));
        assertEquals("lines[1].amount", GlobalExceptionHandler.jsonField(wrongAmount));
        assertNull(GlobalExceptionHandler.jsonField(brokenJson), "broken JSON has no field to blame");
        assertNull(GlobalExceptionHandler.jsonField(new IllegalStateException("not from Jackson")));
        // Spring wraps Jackson's exception; the field is still found.
        assertEquals("day", GlobalExceptionHandler.jsonField(new IllegalStateException("wrapper", wrongDate)));
    }

    private static Throwable assertThrowsJackson(Executable executable) {
        return assertThrows(JacksonException.class, executable);
    }

    @Test
    void hidesUnexpectedExceptionDetailsFromTheResponse() {
        String privateDetail = "sensitive-account-value";
        var response = handler.handleUnexpectedException(
                new IllegalStateException(privateDetail),
                request());

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(ErrorCode.INTERNAL_ERROR.name(), response.getBody().code());
        assertFalse(response.getBody().message().contains(privateDetail));
        assertEquals(CORRELATION_ID, response.getBody().correlationId());
        assertEquals(500, ErrorCode.INTERNAL_ERROR.httpStatus());
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/accounts/1");
        request.setAttribute(CorrelationIdFilter.ATTRIBUTE_NAME, CORRELATION_ID);
        return request;
    }

    private static MethodArgumentNotValidException validationException() throws NoSuchMethodException {
        MethodParameter parameter = new MethodParameter(
                ValidationTarget.class.getDeclaredMethod("submit", String.class),
                0);
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.addError(new FieldError("request", "amount", "must be positive"));
        return new MethodArgumentNotValidException(parameter, bindingResult);
    }

    private static HandlerMethodValidationException methodValidationException() throws NoSuchMethodException {
        var method = ValidationTarget.class.getDeclaredMethod("submit", String.class);
        MethodParameter parameter = new MethodParameter(method, 0);
        ParameterValidationResult parameterResult = new ParameterValidationResult(
                parameter,
                "invalid",
                List.of(new ObjectError("amount", "must be positive")),
                null,
                null,
                null,
                (error, targetType) -> null);
        MethodValidationResult validationResult = MethodValidationResult.create(
                new ValidationTarget(),
                method,
                List.of(parameterResult));
        return new HandlerMethodValidationException(validationResult);
    }

    private static final class ValidationTarget {
        @SuppressWarnings("unused")
        void submit(String amount) {
        }
    }
}
