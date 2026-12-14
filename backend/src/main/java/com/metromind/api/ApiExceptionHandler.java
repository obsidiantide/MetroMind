package com.metromind.api;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One error contract for every {@code /api} controller: a status code and {@code {"error": "..."}} naming what was
 * wrong with the request in terms of the API (parameter and field names, allowed values), never in terms of the
 * code behind it. Before this, bean-validation failures came back as Spring Boot's bare {@code "Bad Request"} with
 * no hint of which parameter failed, and conversion failures echoed JDK messages such as
 * {@code No enum constant com.metromind.incident.BenchmarkReport.IncidentKind.X}, leaking class names.
 * <p>
 * Controllers keep their own handlers for domain outcomes such as {@code 409} and {@code 429}; Spring prefers a
 * controller's handlers over this advice, so only the exceptions they do not handle land here.
 */
@RestControllerAdvice(basePackageClasses = ApiExceptionHandler.class)
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** Domain validation in the engine and services: their messages are written for API callers. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    /** A constraint on a query or path parameter, e.g. {@code @Min(1)} on {@code limit}. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<Map<String, String>> invalidParameter(HandlerMethodValidationException e) {
        String message = e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> name(result.getMethodParameter()) + ": " + error.getDefaultMessage()))
                .sorted()
                .collect(Collectors.joining("; "));
        return error(HttpStatus.BAD_REQUEST, message.isEmpty() ? "Invalid request" : message);
    }

    /** A constraint on a field of a JSON body, e.g. {@code @NotBlank} on {@code trainId}. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalidBody(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .sorted()
                .collect(Collectors.joining("; "));
        if (message.isEmpty()) {
            message = e.getBindingResult().getAllErrors().stream()
                    .filter(error -> !(error instanceof FieldError))
                    .map(error -> String.valueOf(error.getDefaultMessage()))
                    .collect(Collectors.joining("; "));
        }
        return error(HttpStatus.BAD_REQUEST, message.isEmpty() ? "Invalid request body" : message);
    }

    /** A query or path parameter that cannot be converted, e.g. {@code limit=abc} or an unknown enum constant. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> typeMismatch(MethodArgumentTypeMismatchException e) {
        Class<?> type = elementType(e.getParameter());
        String expected;
        if (type.isEnum()) {
            expected = "one of " + Arrays.stream(type.getEnumConstants()).map(Object::toString)
                    .collect(Collectors.joining(", "));
        } else if (Number.class.isAssignableFrom(type) || (type.isPrimitive() && type != boolean.class)) {
            expected = "a number";
        } else {
            expected = "a valid " + type.getSimpleName();
        }
        return error(HttpStatus.BAD_REQUEST, "Parameter '%s' must be %s".formatted(e.getName(), expected));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, String>> missingParameter(MissingServletRequestParameterException e) {
        return error(HttpStatus.BAD_REQUEST, "Parameter '%s' is required".formatted(e.getParameterName()));
    }

    /** Malformed JSON or a value of the wrong type; Jackson's own message names internal classes, so it is dropped. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
        return error(HttpStatus.BAD_REQUEST, "Request body is missing or is not valid JSON for this endpoint");
    }

    /**
     * Everything else: Spring's own HTTP errors (wrong method, unsupported media type, ...) keep their status and
     * short reason; anything unexpected is logged here and answered with a {@code 500} that reveals nothing.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> unexpected(Exception e, HttpServletRequest request) {
        if (e instanceof ErrorResponse response) {
            HttpStatusCode status = response.getStatusCode();
            String detail = response.getBody().getDetail();
            return error(status, detail != null ? detail : HttpStatus.valueOf(status.value()).getReasonPhrase());
        }
        log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatusCode status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    private static String name(MethodParameter parameter) {
        String name = parameter.getParameterName();
        return name != null ? name : "argument " + parameter.getParameterIndex();
    }

    /** The type a value must convert to: the element type for a collection such as {@code Set<IncidentKind>}. */
    private static Class<?> elementType(MethodParameter parameter) {
        ResolvableType type = ResolvableType.forMethodParameter(parameter);
        Class<?> resolved = type.asCollection() != ResolvableType.NONE
                ? type.asCollection().resolveGeneric(0) : type.resolve();
        return resolved != null ? resolved : Object.class;
    }
}
