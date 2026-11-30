package dev.bothub.auth.api;

import dev.bothub.auth.application.AccountEvents;
import dev.bothub.auth.application.EmailAlreadyRegisteredException;
import dev.bothub.model.api.ModelRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class AuthenticationErrors {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthenticationErrors.class);
    static final ApiProblem INVALID_BODY =
            ApiProblem.problem(
                    400,
                    "invalid_request_body",
                    "Invalid request body",
                    "Provide a well-formed JSON body.");
    private final AccountEvents events;

    AuthenticationErrors(AccountEvents events) {
        this.events = events;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiProblem> invalidBody(HttpServletRequest request) {
        return ModelRequest.recordProblem(request, INVALID_BODY).toResponse();
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiProblem> unsupportedMediaType(
            HttpMediaTypeNotSupportedException error, HttpServletRequest request) {
        var problem =
                ApiProblem.problem(
                        415,
                        "unsupported_media_type",
                        "Unsupported media type",
                        error.getSupportedMediaTypes().stream()
                                .findFirst()
                                .map(type -> "Use " + type + " for the request body.")
                                .orElse("Use a supported media type for the request body."));
        return ModelRequest.recordProblem(request, problem).toResponse();
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiProblem> methodNotAllowed(HttpRequestMethodNotSupportedException error) {
        var problem =
                ApiProblem.problem(
                        405,
                        "method_not_allowed",
                        "Method not allowed",
                        "Use a supported HTTP method.");
        return ResponseEntity.status(405)
                .headers(error.getHeaders())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @ExceptionHandler(BadCredentialsException.class)
    ResponseEntity<ApiProblem> invalidCredentials() {
        events.signInFailed();
        return ApiProblem.problem(
                        401,
                        "invalid_credentials",
                        "Sign-in failed",
                        "The email or password is incorrect.")
                .toResponse();
    }

    @ExceptionHandler(EmailAlreadyRegisteredException.class)
    ResponseEntity<ApiProblem> emailAlreadyRegistered() {
        return ApiProblem.problem(
                        409,
                        "email_already_registered",
                        "Email already registered",
                        "An account with this email address already exists.")
                .toResponse();
    }

    @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
    ResponseEntity<ApiProblem> authenticationRequired() {
        return ApiProblem.AUTHENTICATION_REQUIRED.toResponse();
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiProblem> accessDenied() {
        return ApiProblem.ACCESS_DENIED.toResponse();
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ApiProblem> internalError(RuntimeException error, HttpServletRequest request) {
        if (ModelRequest.from(request) != null) {
            return ModelRequest.recordProblem(request, ApiProblem.INTERNAL_ERROR).toResponse();
        }
        // Exception details can contain user input or database values.
        LOGGER.error("Authentication request failed ({})", error.getClass().getSimpleName());
        return ApiProblem.INTERNAL_ERROR.toResponse();
    }
}
