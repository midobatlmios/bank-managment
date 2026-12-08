package com.bank.management.common.web.error;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.bank.management.common.core.error.ApiErrorResponse;
import com.bank.management.common.core.error.ApiFieldError;
import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;

/**
 * Turns every exception into the one error body of DESIGN §12.
 *
 * <p>Why the client-mistake handlers below exist: Spring asks this advice <em>before</em> its
 * own built-in error handling. Without them, the catch-all {@code Exception} handler would
 * answer 500 for things like broken JSON or {@code ?size=abc}, telling the client the server
 * broke when the client made the mistake. Within one advice Spring always picks the most
 * specific matching handler, so these win over the catch-all.
 *
 * <p>Their messages never repeat the value that was sent: a wrong value could be an account
 * number or other personal data, and it would end up in logs and screenshots.
 */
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
        // An error about one field (a duplicate, a wrong current password) names it, so the
        // client can show the message next to that input.
        List<ApiFieldError> errors = exception.getField() == null
                ? List.of()
                : List.of(new ApiFieldError(exception.getField(), message));
        return response(
                HttpStatusCode.valueOf(errorCode.httpStatus()),
                errorCode.name(),
                message,
                request,
                errors);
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

    /**
     * Body missing, not JSON, or a value of the wrong type inside it (e.g. "amount": "abc").
     * For a wrong type, Jackson knows <i>where</i> it failed, so {@code errors[]} names the field
     * (like any other validation error, the client can show it next to the right input). The
     * bad value itself is never echoed: it could be anything the client typed.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(
            HttpMessageNotReadableException exception,
            HttpServletRequest request) {
        String field = jsonField(exception.getCause());
        return response(
                HttpStatus.BAD_REQUEST,
                ErrorCode.VALIDATION_FAILED.name(),
                "Request body is missing or is not valid JSON",
                request,
                field == null ? List.of() : List.of(new ApiFieldError(field, "has an invalid value")));
    }

    /** "from", "lines[1].amount"… or null when the JSON itself is broken (no field to blame). */
    static String jsonField(Throwable cause) {
        // Walk down the causes to Jackson's own exception: it is not always the deepest one
        // (a bad date is Jackson's exception wrapping a DateTimeParseException).
        while (cause != null && !(cause instanceof JacksonException)) {
            cause = cause.getCause();
        }
        if (!(cause instanceof JacksonException jacksonException)) {
            return null;
        }
        StringBuilder field = new StringBuilder();
        for (JacksonException.Reference reference : jacksonException.getPath()) {
            if (reference.getPropertyName() != null) {
                if (!field.isEmpty()) {
                    field.append('.');
                }
                field.append(reference.getPropertyName());
            } else if (reference.getIndex() >= 0) {
                field.append('[').append(reference.getIndex()).append(']');
            }
        }
        return field.isEmpty() ? null : field.toString();
    }

    /** A path variable or query parameter of the wrong type: {@code /transfers/abc}, {@code ?size=abc}. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleArgumentTypeMismatch(
            MethodArgumentTypeMismatchException exception,
            HttpServletRequest request) {
        return validationResponse(
                request,
                List.of(new ApiFieldError(exception.getName(), "has an invalid value")));
    }

    /** Other type conversions that fail before the controller runs. */
    @ExceptionHandler(TypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(
            TypeMismatchException exception,
            HttpServletRequest request) {
        String field = exception.getPropertyName() == null ? "request" : exception.getPropertyName();
        return validationResponse(request, List.of(new ApiFieldError(field, "has an invalid value")));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException exception,
            HttpServletRequest request) {
        return validationResponse(
                request,
                List.of(new ApiFieldError(exception.getParameterName(), "is required")));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingHeader(
            MissingRequestHeaderException exception,
            HttpServletRequest request) {
        return validationResponse(
                request,
                List.of(new ApiFieldError(exception.getHeaderName(), "header is required")));
    }

    /** The parent of the two above: any other request value that couldn't be bound. */
    @ExceptionHandler(ServletRequestBindingException.class)
    public ResponseEntity<ApiErrorResponse> handleRequestBinding(
            ServletRequestBindingException exception,
            HttpServletRequest request) {
        return validationResponse(request, List.of());
    }

    /** No controller for this path. Same code as a missing resource, so paths can't be probed either. */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNoHandler(
            Exception exception,
            HttpServletRequest request) {
        return response(
                HttpStatus.NOT_FOUND,
                ErrorCode.NOT_FOUND.name(),
                "Resource not found",
                request,
                List.of());
    }

    /** HTTP requires an {@code Allow} header on 405, listing the methods that do work. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException exception,
            HttpServletRequest request) {
        ResponseEntity<ApiErrorResponse> response = response(
                HttpStatus.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED.name(),
                "This HTTP method is not supported for this path",
                request,
                List.of());
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(response.getHeaders());
        if (exception.getSupportedHttpMethods() != null) {
            headers.setAllow(exception.getSupportedHttpMethods());
        }
        return new ResponseEntity<>(response.getBody(), headers, response.getStatusCode());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException exception,
            HttpServletRequest request) {
        return response(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE.name(),
                "Content-Type must be application/json",
                request,
                List.of());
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
