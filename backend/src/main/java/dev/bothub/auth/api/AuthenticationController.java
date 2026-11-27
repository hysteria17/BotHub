package dev.bothub.auth.api;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.auth.application.EmailAddress;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1")
class AuthenticationController {
    private final AccountAuthentication accounts;
    private final HttpSessionSecurityContextRepository securityContexts;
    private final HttpSessionCsrfTokenRepository csrfTokens;

    AuthenticationController(
            AccountAuthentication accounts,
            HttpSessionSecurityContextRepository securityContexts,
            HttpSessionCsrfTokenRepository csrfTokens) {
        this.accounts = accounts;
        this.securityContexts = securityContexts;
        this.csrfTokens = csrfTokens;
    }

    @GetMapping("/auth/csrf-token")
    CsrfResponse csrfToken(CsrfToken token) {
        return new CsrfResponse(token.getToken());
    }

    @PostMapping(path = "/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> signIn(
            @RequestBody(required = false) JsonNode body,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (body == null) {
            return AuthenticationErrors.INVALID_BODY.toResponse();
        }
        if (!body.isObject()) {
            return ApiProblem.validation(
                            List.of(
                                    new ApiProblem.FieldError(
                                            "", "invalid_type", "Provide a JSON object.")))
                    .toResponse();
        }

        List<ApiProblem.FieldError> errors = new ArrayList<>();
        String email = textField(body, "email", "Email", errors);
        String password = textField(body, "password", "Password", errors);
        if (email != null && !EmailAddress.isValid(email)) {
            errors.add(
                    new ApiProblem.FieldError(
                            "/email", "invalid_email", "Enter a valid email address."));
        }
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
        return ResponseEntity.ok(AccountResponse.from(account));
    }

    @GetMapping("/users/me")
    AccountResponse currentAccount(@AuthenticationPrincipal Long userId) {
        return AccountResponse.from(accounts.currentAccount(userId));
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

    record CsrfResponse(String token) {}

    record AccountResponse(String id, String username, boolean isAdmin) {
        static AccountResponse from(Account account) {
            return new AccountResponse(
                    Long.toString(account.id()), account.username(), account.admin());
        }
    }
}
