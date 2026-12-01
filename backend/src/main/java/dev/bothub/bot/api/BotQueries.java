package dev.bothub.bot.api;

import dev.bothub.bot.domain.BotSortField;
import dev.bothub.http.CollectionQuery;
import java.util.Map;
import java.util.Set;

final class BotQueries {
    private static final Map<String, BotSortField> SORT_FIELDS =
            Map.of("id", BotSortField.ID, "name", BotSortField.NAME);

    private BotQueries() {}

    static CollectionQuery<BotSortField> page(
            Map<String, String[]> parameters, Set<String> filters) {
        return CollectionQuery.parse(
                parameters, SORT_FIELDS, BotSortField.ID, filters, BotQueries::invalidQuery);
    }

    static BotErrors.InvalidInput invalidQuery() {
        return new BotErrors.InvalidInput(BotErrors.INVALID_QUERY);
    }
}
