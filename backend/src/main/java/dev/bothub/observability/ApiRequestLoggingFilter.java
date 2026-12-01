package dev.bothub.observability;

import dev.bothub.auth.api.AuthenticationRoutes;
import dev.bothub.bot.api.BotRequest;
import dev.bothub.bot.api.CatalogRoutes;
import dev.bothub.chat.api.ChatRoutes;
import dev.bothub.model.api.ModelRequest;
import dev.bothub.payment.api.PaymentRoutes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class ApiRequestLoggingFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApiRequestLoggingFilter.class);
    private static final Set<String> KNOWN_PATHS =
            Set.of(
                    AuthenticationRoutes.CSRF_TOKEN,
                    AuthenticationRoutes.REGISTER,
                    AuthenticationRoutes.LOGIN,
                    AuthenticationRoutes.LOGOUT,
                    AuthenticationRoutes.CURRENT_ACCOUNT);
    private static final Set<String> HTTP_METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = applicationPath(request);
        return !path.equals("/api/v1") && !path.startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString();
        long startedAt = System.nanoTime();
        response.setHeader("X-Request-ID", requestId);
        try (var correlation = MDC.putCloseable("requestId", requestId)) {
            var modelRequest = ModelRequest.start(request);
            boolean completed = false;
            try {
                chain.doFilter(request, response);
                completed = true;
            } finally {
                int status = completed || response.isCommitted() ? response.getStatus() : 500;
                if (modelRequest != null) {
                    modelRequest.finish(status);
                }
                String method = request.getMethod();
                LOGGER.atInfo()
                        .addKeyValue("event", "http_request")
                        .addKeyValue("method", HTTP_METHODS.contains(method) ? method : "OTHER")
                        .addKeyValue("path", logPath(request))
                        .addKeyValue("status", status)
                        .addKeyValue(
                                "durationMs",
                                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
                        .log("API request completed");
            }
        }
    }

    private static String logPath(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern instanceof String route && route.startsWith("/api/v1/")) {
            return route;
        }
        String modelRoute = ModelRequest.route(request);
        if (modelRoute != null) {
            return modelRoute;
        }
        String botRoute = BotRequest.route(request);
        if (botRoute != null) {
            return botRoute;
        }
        String chatRoute = ChatRoutes.route(request);
        if (chatRoute != null) {
            return chatRoute;
        }
        String paymentRoute = PaymentRoutes.route(request);
        if (paymentRoute != null) {
            return paymentRoute;
        }
        String catalogRoute = CatalogRoutes.route(request);
        if (catalogRoute != null) {
            return catalogRoute;
        }
        String path = applicationPath(request);
        return KNOWN_PATHS.contains(path) ? path : "[unmatched]";
    }

    private static String applicationPath(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}
