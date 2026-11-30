package dev.bothub.bot.api;

import dev.bothub.auth.application.Account;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public final class BotRequest {
    public static final String COLLECTION = "/api/v1/bots";
    public static final String DETAIL = COLLECTION + "/{botId}";
    private static final String ACCOUNT = BotRequest.class.getName() + ".account";
    private static final PathPatternParser PATHS = PathPatternParser.defaultInstance;
    private static final PathPattern COLLECTION_PATTERN = PATHS.parse(COLLECTION);
    private static final PathPattern DETAIL_PATTERN = PATHS.parse(DETAIL);

    private BotRequest() {}

    public static String route(HttpServletRequest request) {
        try {
            var path =
                    PathContainer.parsePath(
                            request.getRequestURI().substring(request.getContextPath().length()));
            if (COLLECTION_PATTERN.matches(path)) {
                return COLLECTION;
            }
            return DETAIL_PATTERN.matches(path) ? DETAIL : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static void accountResolved(HttpServletRequest request, Account account) {
        request.setAttribute(ACCOUNT, account);
    }

    static Account account(HttpServletRequest request) {
        return (Account) request.getAttribute(ACCOUNT);
    }
}
