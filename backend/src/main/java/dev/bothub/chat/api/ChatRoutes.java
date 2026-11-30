package dev.bothub.chat.api;

import dev.bothub.auth.application.Account;
import dev.bothub.bot.api.BotRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public final class ChatRoutes {
    public static final String MODELS = "/api/v1/chat-models";
    public static final String CURRENT = BotRequest.DETAIL + "/conversations/current";
    public static final String MESSAGES = CURRENT + "/messages";
    private static final String ACCOUNT_ID = ChatRoutes.class.getName() + ".accountId";
    private static final List<PathPattern> PATTERNS =
            List.of(CURRENT, MESSAGES).stream()
                    .map(PathPatternParser.defaultInstance::parse)
                    .toList();

    private ChatRoutes() {}

    public static String route(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (MODELS.equals(path)) {
            return MODELS;
        }
        try {
            var parsed = PathContainer.parsePath(path);
            return PATTERNS.stream()
                    .filter(pattern -> pattern.matches(parsed))
                    .map(pattern -> pattern.getPatternString())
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
