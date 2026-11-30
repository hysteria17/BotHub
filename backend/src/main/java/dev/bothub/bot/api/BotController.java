package dev.bothub.bot.api;

import dev.bothub.bot.api.BotErrors.InvalidInput;
import dev.bothub.bot.application.BotManagement;
import dev.bothub.bot.domain.BotDetails;
import dev.bothub.bot.domain.BotPageQuery;
import dev.bothub.bot.domain.BotPageQuery.Field;
import dev.bothub.bot.domain.BotPageQuery.Order;
import dev.bothub.http.CollectionQuery;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
    private static final Map<String, Field> SORT_FIELDS =
            Map.of("id", Field.ID, "name", Field.NAME);
    private final BotManagement bots;

    BotController(BotManagement bots) {
        this.bots = bots;
    }

    @GetMapping(BotRequest.COLLECTION)
    BotManagement.Page list(HttpServletRequest request) {
        var query =
                CollectionQuery.parse(
                        request.getParameterMap(),
                        SORT_FIELDS,
                        Field.ID,
                        () -> new InvalidInput(BotErrors.INVALID_QUERY));
        var order =
                query.order().stream()
                        .map(term -> new Order(term.field(), term.descending()))
                        .toList();
        return bots.list(
                BotRequest.account(request),
                new BotPageQuery(query.page(), query.pageSize(), order));
    }

    @GetMapping(BotRequest.DETAIL)
    BotDetails view(@PathVariable String botId, HttpServletRequest request) {
        return bots.view(BotRequest.account(request), id(botId));
    }

    @PostMapping(path = BotRequest.COLLECTION, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<BotDetails> create(@RequestBody JsonNode body, HttpServletRequest request) {
        var bot = bots.create(BotRequest.account(request), BotInput.settings(body, null));
        return ResponseEntity.created(URI.create(BotRequest.COLLECTION + "/" + bot.id())).body(bot);
    }

    @PatchMapping(path = BotRequest.DETAIL, consumes = "application/merge-patch+json")
    BotDetails update(
            @PathVariable String botId, @RequestBody JsonNode body, HttpServletRequest request) {
        return bots.update(
                BotRequest.account(request),
                id(botId),
                current -> BotInput.settings(body, current));
    }

    @DeleteMapping(BotRequest.DETAIL)
    ResponseEntity<Void> delete(@PathVariable String botId, HttpServletRequest request) {
        bots.delete(BotRequest.account(request), id(botId));
        return ResponseEntity.noContent().build();
    }

    private static long id(String value) {
        return CollectionQuery.positiveId(value, () -> new InvalidInput(BotErrors.INVALID_ID));
    }
}
