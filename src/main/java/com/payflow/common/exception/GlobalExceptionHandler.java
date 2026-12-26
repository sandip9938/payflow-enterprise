package com.payflow.common.exception;

import com.payflow.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Translates domain, validation, web, and unexpected exceptions into RFC 7807
 * {@code application/problem+json} responses without leaking stack traces or sensitive values.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String ERROR_TYPE_PREFIX = "https://api.payflow.dev/errors/";
    private static final String UNKNOWN_CORRELATION_ID = "unknown";

    private static final Comparator<FieldErrorDetail> FIELD_ERROR_ORDER =
            Comparator.comparing(FieldErrorDetail::field, Comparator.nullsLast(String::compareTo))
                    .thenComparing(FieldErrorDetail::message, Comparator.nullsLast(String::compareTo));

    public record FieldErrorDetail(String field, String message) {
    }

    @ExceptionHandler(PayFlowException.class)
    public ResponseEntity<ProblemDetail> handlePayFlowException(
            PayFlowException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        if (ex.getStatus().is5xxServerError()) {
            log.error("Unhandled PayFlow server exception [correlationId={}, errorCode={}, path={}]",
                    correlationId, ex.getErrorCode(), request.getRequestURI(), ex);
        } else {
            log.warn("Request rejected [correlationId={}, status={}, errorCode={}, path={}]",
                    correlationId, ex.getStatus().value(), ex.getErrorCode(), request.getRequestURI());
        }
        ProblemDetail problem = buildProblem(
                ex.getStatus(),
                ex.getTitle(),
                ex.getMessage(),
                ex.getErrorCode(),
                correlationId,
                request
        );
        if (ex.getStatus() == HttpStatus.UNAUTHORIZED) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"payflow\"")
                    .body(problem);
        }
        return toResponse(ex.getStatus(), problem);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        List<FieldErrorDetail> fieldErrors = Stream.concat(
                        ex.getBindingResult().getFieldErrors().stream()
                                .map(GlobalExceptionHandler::toFieldErrorDetail),
                        ex.getBindingResult().getGlobalErrors().stream()
                                .map(GlobalExceptionHandler::toObjectErrorDetail))
                .sorted(FIELD_ERROR_ORDER)
                .toList();
        log.warn("Request body validation failed [correlationId={}, path={}, errorCount={}]",
                correlationId, request.getRequestURI(), fieldErrors.size());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "One or more request fields failed validation.",
                "VALIDATION_FAILED",
                correlationId,
                request
        );
        problem.setProperty("fieldErrors", fieldErrors);
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        List<FieldErrorDetail> fieldErrors = ex.getConstraintViolations().stream()
                .map(v -> new FieldErrorDetail(v.getPropertyPath().toString(), safeMessage(v.getMessage())))
                .sorted(FIELD_ERROR_ORDER)
                .toList();
        log.warn("Constraint validation failed [correlationId={}, path={}, errorCount={}]",
                correlationId, request.getRequestURI(), fieldErrors.size());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "One or more request parameters failed validation.",
                "VALIDATION_FAILED",
                correlationId,
                request
        );
        problem.setProperty("fieldErrors", fieldErrors);
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetail> handleHandlerMethodValidation(
            HandlerMethodValidationException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        List<FieldErrorDetail> fieldErrors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            String paramName = result.getMethodParameter().getParameterName();
            String field = paramName != null ? paramName : "parameter";
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                fieldErrors.add(new FieldErrorDetail(field, safeMessage(error.getDefaultMessage())));
            }
        }
        fieldErrors.sort(FIELD_ERROR_ORDER);
        log.warn("Handler method validation failed [correlationId={}, path={}, errorCount={}]",
                correlationId, request.getRequestURI(), fieldErrors.size());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Validation Failed",
                "One or more request parameters failed validation.",
                "VALIDATION_FAILED",
                correlationId,
                request
        );
        problem.setProperty("fieldErrors", fieldErrors);
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Malformed request body [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Malformed Request Body",
                "Request body is missing or cannot be parsed.",
                "MALFORMED_REQUEST",
                correlationId,
                request
        );
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Parameter type mismatch [correlationId={}, path={}, parameter={}]",
                correlationId, request.getRequestURI(), ex.getName());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Invalid Parameter",
                "Parameter '" + ex.getName() + "' has an invalid value.",
                "INVALID_PARAMETER",
                correlationId,
                request
        );
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ProblemDetail> handleMissingParameter(
            MissingServletRequestParameterException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Missing request parameter [correlationId={}, path={}, parameter={}]",
                correlationId, request.getRequestURI(), ex.getParameterName());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Missing Parameter",
                "Required parameter '" + ex.getParameterName() + "' is missing.",
                "MISSING_PARAMETER",
                correlationId,
                request
        );
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ProblemDetail> handleMissingHeader(
            MissingRequestHeaderException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Missing request header [correlationId={}, path={}, header={}]",
                correlationId, request.getRequestURI(), ex.getHeaderName());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Missing Header",
                "Required header '" + ex.getHeaderName() + "' is missing.",
                "MISSING_HEADER",
                correlationId,
                request
        );
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ProblemDetail> handleMissingRequestPart(
            MissingServletRequestPartException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Missing request part [correlationId={}, path={}, partName={}]",
                correlationId, request.getRequestURI(), ex.getRequestPartName());
        ProblemDetail problem = buildProblem(
                HttpStatus.BAD_REQUEST,
                "Missing Request Part",
                "Required request part '" + ex.getRequestPartName() + "' is missing.",
                "MISSING_REQUEST_PART",
                correlationId,
                request
        );
        return toResponse(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Unsupported media type [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "Unsupported Media Type",
                "The request content type is not supported.",
                "UNSUPPORTED_MEDIA_TYPE",
                correlationId,
                request
        );
        return toResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE, problem);
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ProblemDetail> handleMediaTypeNotAcceptable(
            HttpMediaTypeNotAcceptableException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Not acceptable media type [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.NOT_ACCEPTABLE,
                "Not Acceptable",
                "The requested response media type is not supported.",
                "NOT_ACCEPTABLE",
                correlationId,
                request
        );
        return toResponse(HttpStatus.NOT_ACCEPTABLE, problem);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Method not allowed [correlationId={}, path={}, method={}]",
                correlationId, request.getRequestURI(), ex.getMethod());
        ProblemDetail problem = buildProblem(
                HttpStatus.METHOD_NOT_ALLOWED,
                "Method Not Allowed",
                "HTTP method '" + ex.getMethod() + "' is not supported for this endpoint.",
                "METHOD_NOT_ALLOWED",
                correlationId,
                request
        );
        return toResponse(HttpStatus.METHOD_NOT_ALLOWED, problem);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResourceFound(
            NoResourceFoundException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Resource not found [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.NOT_FOUND,
                "Resource Not Found",
                "The requested resource was not found.",
                "RESOURCE_NOT_FOUND",
                correlationId,
                request
        );
        return toResponse(HttpStatus.NOT_FOUND, problem);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthenticationException(
            AuthenticationException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Authentication failed [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.UNAUTHORIZED,
                "Unauthorized",
                "Authentication is required to access this resource.",
                "UNAUTHORIZED",
                correlationId,
                request
        );
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"payflow\"")
                .body(problem);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Access denied [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.FORBIDDEN,
                ForbiddenOperationException.DEFAULT_TITLE,
                "You do not have permission to access this resource.",
                ForbiddenOperationException.DEFAULT_ERROR_CODE,
                correlationId,
                request
        );
        return toResponse(HttpStatus.FORBIDDEN, problem);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleOptimisticLock(
            OptimisticLockingFailureException ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.warn("Concurrent modification detected [correlationId={}, path={}]",
                correlationId, request.getRequestURI());
        ProblemDetail problem = buildProblem(
                HttpStatus.CONFLICT,
                "Concurrent Modification",
                "The resource was modified concurrently. Please retry the request.",
                "CONCURRENT_MODIFICATION",
                correlationId,
                request
        );
        return toResponse(HttpStatus.CONFLICT, problem);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpectedException(
            Exception ex,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String correlationId = resolveCorrelationId(response);
        log.error("Unexpected error [correlationId={}, path={}]",
                correlationId, request.getRequestURI(), ex);
        ProblemDetail problem = buildProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Internal Server Error",
                "An unexpected error occurred. Please contact support with the correlation ID.",
                "INTERNAL_ERROR",
                correlationId,
                request
        );
        return toResponse(HttpStatus.INTERNAL_SERVER_ERROR, problem);
    }

    private static ProblemDetail buildProblem(
            HttpStatus status,
            String title,
            String detail,
            String errorCode,
            String correlationId,
            HttpServletRequest request
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(buildTypeUri(errorCode));
        problem.setTitle(title);
        URI instance = safeUri(request.getRequestURI());
        if (instance != null) {
            problem.setInstance(instance);
        }
        problem.setProperty("errorCode", errorCode);
        problem.setProperty("correlationId", correlationId);
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }

    private static ResponseEntity<ProblemDetail> toResponse(HttpStatus status, ProblemDetail problem) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    private static FieldErrorDetail toFieldErrorDetail(FieldError error) {
        return new FieldErrorDetail(error.getField(), safeMessage(error.getDefaultMessage()));
    }

    private static FieldErrorDetail toObjectErrorDetail(ObjectError error) {
        return new FieldErrorDetail(error.getObjectName(), safeMessage(error.getDefaultMessage()));
    }

    private static String safeMessage(String message) {
        return (message == null || message.isBlank()) ? "Invalid value" : message;
    }

    private static URI buildTypeUri(String errorCode) {
        String slug = errorCode.toLowerCase(Locale.ROOT).replace('_', '-');
        return URI.create(ERROR_TYPE_PREFIX + slug);
    }

    private static URI safeUri(String requestUri) {
        if (requestUri == null || requestUri.isBlank()) {
            return null;
        }
        try {
            return URI.create(requestUri);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String resolveCorrelationId(HttpServletResponse response) {
        String mdcCorrelationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (mdcCorrelationId != null && !mdcCorrelationId.isBlank()) {
            return mdcCorrelationId;
        }
        String responseCorrelationId = response.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
        if (responseCorrelationId != null && !responseCorrelationId.isBlank()) {
            return responseCorrelationId;
        }
        return UNKNOWN_CORRELATION_ID;
    }
}
