package com.bank.management.common.web.error;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String INTERNAL_ERROR_MESSAGE = "An unexpected error occurred";
    private static final String VALIDATION_ERROR_MESSAGE = "Request validation failed";

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessException(
            BusinessException exception,
            HttpServletRequest request) {
        ErrorCode errorCode = exception.getErrorCode();
        String message = exception.getMessage() == null
                ? errorCode.name()
                : exception.getMessage();
        return response(
                HttpStatusCode.valueOf(errorCode.httpStatus()),
                errorCode.name(),
                message,
                request,
                List.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationException(
            MethodArgumentNotValidException exception,
            HttpServletRequest request) {
        List<ApiFieldError> errors = exception.getBindingResult().getFieldErrors().stream()
                .map(GlobalExceptionHandler::toApiFieldError)
                .toList();

        return validationResponse(request, errors);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodValidationException(
            HandlerMethodValidationException exception,
            HttpServletRequest request) {
        if (exception.isForReturnValue()) {
            return handleUnexpectedException(exception, request);
        }

        List<ApiFieldError> errors = new ArrayList<>();
        for (ParameterValidationResult result : exception.getParameterValidationResults()) {
            if (result instanceof ParameterErrors parameterErrors) {
                parameterErrors.getFieldErrors().stream()
                        .map(GlobalExceptionHandler::toApiFieldError)
                        .forEach(errors::add);
            } else {
                String parameterName = result.getMethodParameter().getParameterName();
                if (parameterName == null) {
                    parameterName = "parameter[" + result.getMethodParameter().getParameterIndex() + "]";
                }
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    errors.add(new ApiFieldError(parameterName, errorMessage(error)));
                }
            }
        }
        for (MessageSourceResolvable error : exception.getCrossParameterValidationResults()) {
            errors.add(new ApiFieldError("request", errorMessage(error)));
        }

        return validationResponse(request, errors);
    }

    private static ResponseEntity<ApiErrorResponse> validationResponse(
            HttpServletRequest request,
            List<ApiFieldError> errors) {
        return response(
                HttpStatus.BAD_REQUEST,
                ErrorCode.VALIDATION_FAILED.name(),
                VALIDATION_ERROR_MESSAGE,
                request,
                errors);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpectedException(
            Exception exception,
            HttpServletRequest request) {
        String correlationId = correlationId(request);
        LOGGER.error(
                "Unhandled request exception type={} correlationId={}",
                exception.getClass().getName(),
                correlationId);
        return response(
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_ERROR.name(),
                INTERNAL_ERROR_MESSAGE,
                request,
                List.of());
    }

    private static ApiFieldError toApiFieldError(FieldError error) {
        return new ApiFieldError(error.getField(), errorMessage(error));
    }

    private static String errorMessage(MessageSourceResolvable error) {
        return error.getDefaultMessage() == null ? "Invalid value" : error.getDefaultMessage();
    }

    private static ResponseEntity<ApiErrorResponse> response(
            HttpStatusCode status,
            String code,
            String message,
            HttpServletRequest request,
            List<ApiFieldError> errors) {
        String correlationId = correlationId(request);
        ApiErrorResponse body = new ApiErrorResponse(
                code,
                message,
                Instant.now(),
                request.getRequestURI(),
                correlationId,
                errors);
        return ResponseEntity.status(status)
                .header(CorrelationIdFilter.HEADER_NAME, correlationId)
                .body(body);
    }

    private static String correlationId(HttpServletRequest request) {
        Object attribute = request.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME);
        if (attribute instanceof String correlationId) {
            return correlationId;
        }

        String mdcCorrelationId = MDC.get(CorrelationIdFilter.HEADER_NAME);
        if (mdcCorrelationId != null) {
            return mdcCorrelationId;
        }

        String correlationId = UUID.randomUUID().toString();
        request.setAttribute(CorrelationIdFilter.ATTRIBUTE_NAME, correlationId);
        return correlationId;
    }
}
