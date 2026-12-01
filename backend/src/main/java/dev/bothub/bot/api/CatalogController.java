package dev.bothub.bot.api;

import dev.bothub.bot.application.BotCatalog;
import dev.bothub.bot.domain.CatalogBot;
import dev.bothub.http.CollectionQuery;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CatalogController {
    private final BotCatalog catalog;

    CatalogController(BotCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping(CatalogRoutes.COLLECTION)
    CatalogBot.Page list(HttpServletRequest request) {
        var parameters = request.getParameterMap();
        var query = BotQueries.page(parameters, Set.of("q"));
        String search = parameters.containsKey("q") ? parameters.get("q")[0] : "";
        if (search.indexOf(0) >= 0) {
            throw BotQueries.invalidQuery();
        }
        return catalog.list(query, search.strip());
    }

    @GetMapping(CatalogRoutes.DETAIL)
    CatalogBot view(@PathVariable String botId) {
        return catalog.view(
                CollectionQuery.positiveId(botId)
                        .orElseThrow(() -> new BotErrors.InvalidInput(BotErrors.INVALID_ID)));
    }
}
