package dev.bothub.model.api;

import dev.bothub.model.domain.ModelPageQuery;
import dev.bothub.model.domain.ModelPageQuery.Field;
import dev.bothub.model.domain.ModelPageQuery.Order;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

final class ModelQuery {
    private static final Set<String> PARAMS = Set.of("page", "pageSize", "sort");
    private static final Map<String, Field> SORT_FIELDS =
            Map.of("id", Field.ID, "name", Field.NAME, "requestCostBotties", Field.REQUEST_COST);

    private ModelQuery() {}

    static ModelPageQuery parse(Map<String, String[]> parameters) {
        if (parameters.entrySet().stream()
                .anyMatch(
                        entry ->
                                !PARAMS.contains(entry.getKey()) || entry.getValue().length != 1)) {
            throw invalidQuery();
        }
        int page = number(parameters.get("page"), 0, 0, Integer.MAX_VALUE);
        int size = number(parameters.get("pageSize"), 25, 1, 100);
        var orders = new ArrayList<Order>();
        var seen = EnumSet.noneOf(Field.class);
        if (parameters.containsKey("sort")) {
            for (String term : parameters.get("sort")[0].split(",", -1)) {
                boolean descending = term.startsWith("-");
                Field field = SORT_FIELDS.get(descending ? term.substring(1) : term);
                if (field == null || !seen.add(field)) {
                    throw invalidQuery();
                }
                orders.add(new Order(field, descending));
            }
        }
        if (!seen.contains(Field.ID)) {
            orders.add(new Order(Field.ID, false));
        }
        return new ModelPageQuery(page, size, orders);
    }

    static long id(String value) {
        if (value.matches("[1-9][0-9]{0,18}")) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                // A syntactically valid ID can still exceed BIGINT.
            }
        }
        throw new ModelApiException(ModelApiException.INVALID_ID);
    }

    private static int number(String[] parameter, int fallback, int min, int max) {
        if (parameter == null) {
            return fallback;
        }
        if (parameter[0].matches("[0-9]+")) {
            try {
                int value = Integer.parseInt(parameter[0]);
                if (value >= min && value <= max) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // Treat overflow as an invalid query parameter.
            }
        }
        throw invalidQuery();
    }

    private static ModelApiException invalidQuery() {
        return new ModelApiException(ModelApiException.INVALID_QUERY);
    }
}
