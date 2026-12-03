package dev.bothub.auth.api;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.application.AccountEvents;
import dev.bothub.auth.application.EmailAddress;
import dev.bothub.auth.application.PasswordReset;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class AuthenticationController {
    static final String MERGE_PATCH_JSON = "application/merge-patch+json";
    private static final Pattern WHITESPACE =
            Pattern.compile("\\s*", Pattern.UNICODE_CHARACTER_CLASS);
    private final AccountAuthentication accounts;
    private final AccountEvents events;
    private final PasswordReset passwordReset;
    private final HttpSessionSecurityContextRepository securityContexts;
    private final HttpSessionCsrfTokenRepository csrfTokens;

    AuthenticationController(
            AccountAuthentication accounts,
            AccountEvents events,
            PasswordReset passwordReset,
            HttpSessionSecurityContextRepository securityContexts,
            HttpSessionCsrfTokenRepository csrfTokens) {
        this.accounts = accounts;
        this.events = events;
        this.passwordReset = passwordReset;
        this.securityContexts = securityContexts;
        this.csrfTokens = csrfTokens;
    }

    @GetMapping(AuthenticationRoutes.CSRF_TOKEN)
    CsrfResponse csrfToken(CsrfToken token) {
        return new CsrfResponse(token.getToken());
    }

    @PostMapping(path = AuthenticationRoutes.REGISTER, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> register(@RequestBody(required = false) JsonNode body) {
        ApiProblem bodyProblem = objectBodyProblem(body);
        if (bodyProblem != null) {
            return bodyProblem.toResponse();
        }
        List<ApiProblem.FieldError> errors = new ArrayList<>();
        String email = emailField(body, errors);
        String password = textField(body, "password", "Password", errors);
        String confirmation =
                textField(body, "passwordConfirmation", "Password confirmation", errors);
        rejectUnknownFields(body, Set.of("email", "password", "passwordConfirmation"), errors);
        validatePasswordConfirmation(password, confirmation, errors);
        if (!errors.isEmpty()) {
            return ApiProblem.validation(errors).toResponse();
        }

        Account account = accounts.register(email, password);
        return ResponseEntity.created(URI.create("/api/v1/users/" + account.id()))
                .body(AccountResponse.from(account));
    }

    @PostMapping(
            path = AuthenticationRoutes.PASSWORD_RESET_REQUEST,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> requestPasswordReset(@RequestBody(required = false) JsonNode body) {
        ApiProblem bodyProblem = objectBodyProblem(body);
        if (bodyProblem != null) {
            return bodyProblem.toResponse();
        }
        List<ApiProblem.FieldError> errors = new ArrayList<>();
        String email = emailField(body, errors);
        rejectUnknownFields(body, Set.of("email"), errors);
        if (!errors.isEmpty()) {
            return ApiProblem.validation(errors).toResponse();
        }
        passwordReset.request(email);
        return ResponseEntity.accepted()
                .body(
                        new PasswordResetAcknowledgment(
                                "If the account is eligible, a password reset link will be generated."));
    }

    @PostMapping(
            path = AuthenticationRoutes.PASSWORD_RESET_CONFIRM,
            consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> confirmPasswordReset(@RequestBody(required = false) JsonNode body) {
        ApiProblem bodyProblem = objectBodyProblem(body);
        if (bodyProblem != null) {
            return bodyProblem.toResponse();
        }
        List<ApiProblem.FieldError> errors = new ArrayList<>();
        String token = textField(body, "token", "Reset token", errors);
        String password = textField(body, "password", "Password", errors);
        String confirmation =
                textField(body, "passwordConfirmation", "Password confirmation", errors);
        rejectUnknownFields(body, Set.of("token", "password", "passwordConfirmation"), errors);
        validatePasswordConfirmation(password, confirmation, errors);
        if (!errors.isEmpty()) {
            return ApiProblem.validation(errors).toResponse();
        }
        if (!passwordReset.confirm(token, password)) {
            return ApiProblem.validation(
                            List.of(
                                    new ApiProblem.FieldError(
                                            "/token",
                                            "invalid_reset_token",
                                            "This password reset link is invalid or has expired. Request a new link.")))
                    .toResponse();
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = AuthenticationRoutes.LOGIN, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> signIn(
            @RequestBody(required = false) JsonNode body,
            HttpServletRequest request,
            HttpServletResponse response) {
        ApiProblem bodyProblem = objectBodyProblem(body);
        if (bodyProblem != null) {
            return bodyProblem.toResponse();
        }

        List<ApiProblem.FieldError> errors = new ArrayList<>();
        String email = emailField(body, errors);
        String password = textField(body, "password", "Password", errors);
        if (!errors.isEmpty()) {
            return ApiProblem.validation(errors).toResponse();
        }

        Account account = accounts.signIn(email, password);
        request.changeSessionId();
        csrfTokens.saveToken(null, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(account.id(), null, List.of()));
        SecurityContextHolder.setContext(context);
        securityContexts.saveContext(context, request, response);
        events.signedIn(account.id());
        return ResponseEntity.ok(AccountResponse.from(account));
    }

    @GetMapping(AuthenticationRoutes.CURRENT_ACCOUNT)
    AccountResponse currentAccount(@AuthenticationPrincipal Account account) {
        return AccountResponse.from(account);
    }

    @PatchMapping(path = AuthenticationRoutes.CURRENT_ACCOUNT, consumes = MERGE_PATCH_JSON)
    ResponseEntity<?> updateCurrentAccount(
            @AuthenticationPrincipal Account account,
            @RequestBody(required = false) JsonNode body) {
        ApiProblem bodyProblem = objectBodyProblem(body);
        if (bodyProblem != null) {
            return bodyProblem.toResponse();
        }
        List<ApiProblem.FieldError> errors = new ArrayList<>();
        rejectUnknownFields(body, Set.of("username"), errors);
        String username = null;
        JsonNode value = body.get("username");
        if (value != null) {
            if (value.isNull()) {
                errors.add(
                        new ApiProblem.FieldError(
                                "/username", "required", "Username is required."));
            } else if (!value.isString()) {
                errors.add(
                        new ApiProblem.FieldError(
                                "/username", "invalid_type", "Username must be a string."));
            } else {
                username = value.asString();
                if (WHITESPACE.matcher(username).matches()) {
                    errors.add(
                            new ApiProblem.FieldError("/username", "blank", "Enter a username."));
                }
            }
        }
        if (!errors.isEmpty()) {
            return ApiProblem.validation(errors).toResponse();
        }
        return ResponseEntity.ok(
                AccountResponse.from(
                        accounts.updateUsername(account.id(), Optional.ofNullable(username))));
    }

    @PostMapping(AuthenticationRoutes.LOGOUT)
    ResponseEntity<Void> signOut(
            @AuthenticationPrincipal Account account, HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) {
            throw new AuthenticationCredentialsNotFoundException("Sign in to continue.");
        }
        try {
            session.invalidate();
        } catch (IllegalStateException ended) {
            throw new AuthenticationCredentialsNotFoundException("Sign in to continue.", ended);
        }
        SecurityContextHolder.clearContext();
        var cookie =
                ResponseCookie.from("JSESSIONID", "")
                        .path("/api/v1")
                        .maxAge(Duration.ZERO)
                        .httpOnly(true)
                        .secure(request.isSecure())
                        .sameSite("Lax")
                        .build();
        events.signedOut(account.id());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }

    private static ApiProblem objectBodyProblem(JsonNode body) {
        if (body == null) {
            return AuthenticationErrors.INVALID_BODY;
        }
        if (!body.isObject()) {
            return ApiProblem.validation(
                    List.of(
                            new ApiProblem.FieldError(
                                    "", "invalid_type", "Provide a JSON object.")));
        }
        return null;
    }

    private static String emailField(JsonNode body, List<ApiProblem.FieldError> errors) {
        String email = textField(body, "email", "Email", errors);
        if (email != null && !EmailAddress.isValid(email)) {
            errors.add(
                    new ApiProblem.FieldError(
                            "/email", "invalid_email", "Enter a valid email address."));
        }
        return email;
    }

    private static void rejectUnknownFields(
            JsonNode body, Set<String> allowed, List<ApiProblem.FieldError> errors) {
        for (String name : body.propertyNames()) {
            if (!allowed.contains(name)) {
                String pointer = "/" + name.replace("~", "~0").replace("/", "~1");
                errors.add(
                        new ApiProblem.FieldError(
                                pointer, "unknown_field", "This field is not accepted."));
            }
        }
    }

    private static String textField(
            JsonNode body, String name, String label, List<ApiProblem.FieldError> errors) {
        JsonNode field = body.get(name);
        if (field == null || (field.isString() && field.asString().isEmpty())) {
            errors.add(new ApiProblem.FieldError("/" + name, "required", label + " is required."));
            return null;
        }
        if (!field.isString()) {
            errors.add(
                    new ApiProblem.FieldError(
                            "/" + name, "invalid_type", label + " must be a string."));
            return null;
        }
        return field.asString();
    }

    private static void validatePasswordConfirmation(
            String password, String confirmation, List<ApiProblem.FieldError> errors) {
        if (password != null && confirmation != null && !password.equals(confirmation)) {
            errors.add(
                    new ApiProblem.FieldError(
                            "/passwordConfirmation", "password_mismatch", "Passwords must match."));
        }
    }

    record CsrfResponse(String token) {}

    record PasswordResetAcknowledgment(String message) {}

    record AccountResponse(String id, String username, boolean isAdmin, int bottiesBalance) {
        static AccountResponse from(Account account) {
            return new AccountResponse(
                    Long.toString(account.id()),
                    account.username(),
                    account.admin(),
                    account.bottiesBalance());
        }
    }
}
