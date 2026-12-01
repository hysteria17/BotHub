package dev.bothub.http;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

public record CollectionQuery<F>(int page, int pageSize, List<Order<F>> order) {
    private static final Set<String> PARAMETERS = Set.of("page", "pageSize", "sort");

    public long offset() {
        return (long) page * pageSize;
    }

    public record Order<F>(F field, boolean descending) {}

    public static <F> CollectionQuery<F> parse(
            Map<String, String[]> parameters,
            Map<String, F> sortFields,
            F id,
            Supplier<? extends RuntimeException> invalidQuery) {
        return parse(parameters, sortFields, id, Set.of(), invalidQuery);
    }

    public static <F> CollectionQuery<F> parse(
            Map<String, String[]> parameters,
            Map<String, F> sortFields,
            F id,
            Set<String> filters,
            Supplier<? extends RuntimeException> invalidQuery) {
        if (parameters.entrySet().stream()
                .anyMatch(
                        entry ->
                                (!PARAMETERS.contains(entry.getKey())
                                                && !filters.contains(entry.getKey()))
                                        || entry.getValue().length != 1)) {
            throw invalidQuery.get();
        }
        int page = number(parameters.get("page"), 0, 0, Integer.MAX_VALUE, invalidQuery);
        int size = number(parameters.get("pageSize"), 25, 1, 100, invalidQuery);
        var order = new ArrayList<Order<F>>();
        var seen = new HashSet<F>();
        if (parameters.containsKey("sort")) {
            for (String term : parameters.get("sort")[0].split(",", -1)) {
                boolean descending = term.startsWith("-");
                F field = sortFields.get(descending ? term.substring(1) : term);
                if (field == null || !seen.add(field)) {
                    throw invalidQuery.get();
                }
                order.add(new Order<>(field, descending));
            }
        }
        if (!seen.contains(id)) {
            order.add(new Order<>(id, false));
        }
        return new CollectionQuery<>(page, size, List.copyOf(order));
    }

    public static OptionalLong positiveId(String value) {
        if (value.matches("[1-9][0-9]{0,18}")) {
            try {
                return OptionalLong.of(Long.parseLong(value));
            } catch (NumberFormatException ignored) {
                // A syntactically valid ID can still exceed BIGINT.
            }
        }
        return OptionalLong.empty();
    }

    private static int number(
            String[] parameter,
            int fallback,
            int min,
            int max,
            Supplier<? extends RuntimeException> invalidQuery) {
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
        throw invalidQuery.get();
    }
}
