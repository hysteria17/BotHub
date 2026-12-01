package dev.bothub.auth.security;

import dev.bothub.auth.application.Account;
import dev.bothub.auth.application.AccountAuthentication;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

final class FreshAccountFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(FreshAccountFilter.class);
    private static final AuthenticationTrustResolverImpl TRUST =
            new AuthenticationTrustResolverImpl();
    private static final SimpleGrantedAuthority ADMIN = new SimpleGrantedAuthority("ROLE_ADMIN");

    private final AccountAuthentication accounts;
    private final RequestMatcher protectedRoutes;

    FreshAccountFilter(AccountAuthentication accounts, RequestMatcher protectedRoutes) {
        this.accounts = accounts;
        this.protectedRoutes = protectedRoutes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !protectedRoutes.matches(request);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (TRUST.isAuthenticated(authentication)) {
            if (!(authentication.getPrincipal() instanceof Long userId)) {
                throw new AuthenticationCredentialsNotFoundException("Sign in to continue.");
            }
            var account = loadAccount(userId);
            var fresh = SecurityContextHolder.createEmptyContext();
            fresh.setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(
                            account, null, account.admin() ? List.of(ADMIN) : List.of()));
            SecurityContextHolder.setContext(fresh);
        }
        chain.doFilter(request, response);
    }

    private Account loadAccount(long userId) {
        try {
            return accounts.currentAccount(userId);
        } catch (AuthenticationCredentialsNotFoundException | AccessDeniedException error) {
            throw error;
        } catch (RuntimeException error) {
            LOGGER.error("Account access check failed ({})", error.getClass().getSimpleName());
            throw new InternalAuthenticationServiceException("Account access check failed.");
        }
    }
}
