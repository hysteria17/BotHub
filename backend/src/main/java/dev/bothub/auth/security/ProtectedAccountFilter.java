package dev.bothub.auth.security;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.AuthenticationRoutes;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.bot.api.BotRequest;
import dev.bothub.chat.api.ChatRoutes;
import dev.bothub.model.api.ModelRequest;
import dev.bothub.payment.api.PaymentRoutes;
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

final class ProtectedAccountFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(ProtectedAccountFilter.class);
    private static final RequestMatcher PROTECTED_WRITES =
            new OrRequestMatcher(
                    PathPatternRequestMatcher.withDefaults()
                            .matcher(HttpMethod.PATCH, AuthenticationRoutes.CURRENT_ACCOUNT),
                    PathPatternRequestMatcher.withDefaults()
                            .matcher(HttpMethod.POST, AuthenticationRoutes.LOGOUT));

    private final AccountAuthentication accounts;
    private final ObjectMapper mapper;

    ProtectedAccountFilter(AccountAuthentication accounts, ObjectMapper mapper) {
        this.accounts = accounts;
        this.mapper = mapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !PROTECTED_WRITES.matches(request)
                && ModelRequest.route(request) == null
                && BotRequest.route(request) == null
                && ChatRoutes.route(request) == null
                && PaymentRoutes.route(request) == null;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Long userId)) {
            reject(request, response, ApiProblem.AUTHENTICATION_REQUIRED);
            return;
        }
        try {
            if (ModelRequest.route(request) != null) {
                accounts.requireAdministrator(userId);
                ModelRequest.accountResolved(request, userId);
            } else {
                var account = accounts.currentAccount(userId);
                if (BotRequest.route(request) != null) {
                    BotRequest.accountResolved(request, account);
                }
                if (ChatRoutes.route(request) != null) {
                    ChatRoutes.accountResolved(request, account);
                }
                if (PaymentRoutes.route(request) != null) {
                    PaymentRoutes.accountResolved(request, account);
                }
            }
        } catch (AuthenticationCredentialsNotFoundException error) {
            reject(request, response, ApiProblem.AUTHENTICATION_REQUIRED);
            return;
        } catch (AccessDeniedException error) {
            ModelRequest.accountResolved(request, userId);
            reject(request, response, ApiProblem.ACCESS_DENIED);
            return;
        } catch (RuntimeException error) {
            LOGGER.error("Account access check failed ({})", error.getClass().getSimpleName());
            reject(request, response, ApiProblem.INTERNAL_ERROR);
            return;
        }
        chain.doFilter(request, response);
    }

    private void reject(
            HttpServletRequest request, HttpServletResponse response, ApiProblem problem)
            throws IOException {
        ModelRequest.recordProblem(request, problem).write(response, mapper);
    }
}
