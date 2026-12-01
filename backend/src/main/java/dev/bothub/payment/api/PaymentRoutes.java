package dev.bothub.payment.api;

import dev.bothub.auth.application.Account;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public final class PaymentRoutes {
    public static final String CARDS = "/api/v1/payment-cards";
    public static final String CARD = CARDS + "/{paymentCardId}";
    public static final String PACKAGES = "/api/v1/bottie-packages";
    public static final String PURCHASES = "/api/v1/bottie-purchases";

    private static final String ACCOUNT_ID = PaymentRoutes.class.getName() + ".accountId";
    private static final List<PathPattern> PATTERNS =
            List.of(CARDS, CARD, PACKAGES, PURCHASES).stream()
                    .map(PathPatternParser.defaultInstance::parse)
                    .toList();

    private PaymentRoutes() {}

    public static String route(HttpServletRequest request) {
        try {
            var path =
                    PathContainer.parsePath(
                            request.getRequestURI().substring(request.getContextPath().length()));
            return PATTERNS.stream()
                    .filter(pattern -> pattern.matches(path))
                    .map(PathPattern::getPatternString)
                    .findFirst()
                    .orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static void accountResolved(HttpServletRequest request, Account account) {
        request.setAttribute(ACCOUNT_ID, account.id());
    }

    static long accountId(HttpServletRequest request) {
        return (Long) request.getAttribute(ACCOUNT_ID);
    }
}
