package dev.bothub.bot.api;

import dev.bothub.bot.domain.BotPageQuery;
import dev.bothub.bot.domain.BotPageQuery.Field;
import dev.bothub.bot.domain.BotPageQuery.Order;
import dev.bothub.http.CollectionQuery;
import java.util.Map;
import java.util.Set;

final class BotQueries {
    private static final Map<String, Field> SORT_FIELDS =
            Map.of("id", Field.ID, "name", Field.NAME);

    private BotQueries() {}

    static BotPageQuery page(Map<String, String[]> parameters, Set<String> filters) {
        var query =
                CollectionQuery.parse(
                        parameters, SORT_FIELDS, Field.ID, filters, BotQueries::invalidQuery);
        var order =
                query.order().stream()
                        .map(term -> new Order(term.field(), term.descending()))
                        .toList();
        return new BotPageQuery(query.page(), query.pageSize(), order);
    }

    static BotErrors.InvalidInput invalidQuery() {
        return new BotErrors.InvalidInput(BotErrors.INVALID_QUERY);
    }
}
