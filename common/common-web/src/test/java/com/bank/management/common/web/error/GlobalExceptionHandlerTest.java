package com.bank.management.common.web.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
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
