package dev.bothub.bot.api;

import dev.bothub.auth.application.Account;
import dev.bothub.bot.api.BotErrors.InvalidInput;
import dev.bothub.bot.application.BotManagement;
import dev.bothub.bot.domain.BotDetails;
import dev.bothub.http.CollectionQuery;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class BotController {
    private final BotManagement bots;

    BotController(BotManagement bots) {
        this.bots = bots;
    }

    @GetMapping(BotRoutes.COLLECTION)
    BotManagement.Page list(@AuthenticationPrincipal Account account, HttpServletRequest request) {
        var parameters = request.getParameterMap();
        var query = BotQueries.page(parameters, Set.of("scope"));
        boolean mine = parameters.containsKey("scope");
        if (mine && !"mine".equals(parameters.get("scope")[0])) {
            throw BotQueries.invalidQuery();
        }
        return bots.list(account, query, mine);
    }

    @GetMapping(BotRoutes.DETAIL)
    BotDetails view(@PathVariable String botId, @AuthenticationPrincipal Account account) {
        return bots.view(account, id(botId));
    }

    @PostMapping(path = BotRoutes.COLLECTION, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<BotDetails> create(
            @RequestBody JsonNode body, @AuthenticationPrincipal Account account) {
        var bot = bots.create(account, BotInput.settings(body, null));
        return ResponseEntity.created(URI.create(BotRoutes.COLLECTION + "/" + bot.id())).body(bot);
    }

    @PatchMapping(path = BotRoutes.DETAIL, consumes = "application/merge-patch+json")
    BotDetails update(
            @PathVariable String botId,
            @RequestBody JsonNode body,
            @AuthenticationPrincipal Account account) {
        return bots.update(account, id(botId), current -> BotInput.settings(body, current));
    }

    @DeleteMapping(BotRoutes.DETAIL)
    ResponseEntity<Void> delete(
            @PathVariable String botId, @AuthenticationPrincipal Account account) {
        bots.delete(account, id(botId));
        return ResponseEntity.noContent().build();
    }

    private static long id(String value) {
        return CollectionQuery.positiveId(value)
                .orElseThrow(() -> new InvalidInput(BotErrors.INVALID_ID));
    }
}
