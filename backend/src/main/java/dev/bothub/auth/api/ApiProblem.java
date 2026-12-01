package dev.bothub.auth.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiProblem(
        String type,
        String title,
        int status,
        String code,
        String detail,
        List<FieldError> errors) {
    private static final String SESSION_CHALLENGE = "Session realm=\"BotHub\"";
    private static final String CODE_ATTRIBUTE = ApiProblem.class.getName() + ".code";

    public static final ApiProblem AUTHENTICATION_REQUIRED =
            problem(
                    401,
                    "authentication_required",
                    "Authentication required",
                    "Sign in to continue.");
    public static final ApiProblem ACCESS_DENIED =
            problem(
                    403,
                    "access_denied",
                    "Access denied",
                    "This account cannot access the requested resource.");
    public static final ApiProblem CSRF_FAILED =
            problem(
                    403,
                    "csrf_failed",
                    "CSRF check failed",
                    "Refresh the sign-in page and try again.");
    public static final ApiProblem INTERNAL_ERROR =
            problem(
                    500,
                    "internal_error",
                    "Internal server error",
                    "An unexpected server error occurred.");

    public static ApiProblem problem(int status, String code, String title, String detail) {
        return new ApiProblem(
                "/problems/" + code.replace('_', '-'), title, status, code, detail, null);
    }

    public static ApiProblem validation(List<FieldError> errors) {
        return new ApiProblem(
                "/problems/validation-failed",
                "Validation failed",
                422,
                "validation_failed",
                "Correct the invalid fields and try again.",
                List.copyOf(errors));
    }

    public ResponseEntity<ApiProblem> toResponse() {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .headers(
                        headers -> {
                            if (status == 401) {
                                headers.set(HttpHeaders.WWW_AUTHENTICATE, SESSION_CHALLENGE);
                            }
                        })
                .body(this);
    }

    public static String responseCode(HttpServletRequest request) {
        return (String) request.getAttribute(CODE_ATTRIBUTE);
    }

    void recordCode(HttpServletRequest request) {
        request.setAttribute(CODE_ATTRIBUTE, code);
    }

    public void write(HttpServletRequest request, HttpServletResponse response, ObjectMapper mapper)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        if (status == 401) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, SESSION_CHALLENGE);
        }
        mapper.writeValue(response.getOutputStream(), this);
        recordCode(request);
    }

    public record FieldError(String location, String pointer, String code, String message) {
        public FieldError(String pointer, String code, String message) {
            this("body", pointer, code, message);
        }
    }
}
