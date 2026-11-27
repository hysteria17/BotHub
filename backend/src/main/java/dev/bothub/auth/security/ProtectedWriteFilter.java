package dev.bothub.auth.security;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.application.AccountAuthentication;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

final class ProtectedWriteFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(ProtectedWriteFilter.class);
    private static final RequestMatcher PROTECTED_WRITES =
            new OrRequestMatcher(
                    PathPatternRequestMatcher.withDefaults()
                            .matcher(HttpMethod.PATCH, "/api/v1/users/me"),
                    PathPatternRequestMatcher.withDefaults()
                            .matcher(HttpMethod.POST, "/api/v1/auth/logout"));

    private final AccountAuthentication accounts;
    private final ObjectMapper mapper;

    ProtectedWriteFilter(AccountAuthentication accounts, ObjectMapper mapper) {
        this.accounts = accounts;
        this.mapper = mapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !PROTECTED_WRITES.matches(request);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Long userId)) {
            ApiProblem.AUTHENTICATION_REQUIRED.write(response, mapper);
            return;
        }
        try {
            accounts.currentAccount(userId);
        } catch (AuthenticationCredentialsNotFoundException error) {
            ApiProblem.AUTHENTICATION_REQUIRED.write(response, mapper);
            return;
        } catch (AccessDeniedException error) {
            ApiProblem.ACCESS_DENIED.write(response, mapper);
            return;
        } catch (RuntimeException error) {
            LOGGER.error("Account access check failed ({})", error.getClass().getSimpleName());
            ApiProblem.INTERNAL_ERROR.write(response, mapper);
            return;
        }
        chain.doFilter(request, response);
    }
}
