package dev.bothub.bot.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

public final class CatalogRoutes {
    public static final String COLLECTION = "/api/v1/catalog/bots";
    public static final String DETAIL = COLLECTION + "/{botId}";
    private static final PathPattern DETAIL_PATTERN =
            PathPatternParser.defaultInstance.parse(DETAIL);

    private CatalogRoutes() {}

    public static String route(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.equals(COLLECTION)) {
            return COLLECTION;
        }
        try {
            return DETAIL_PATTERN.matches(PathContainer.parsePath(path)) ? DETAIL : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
