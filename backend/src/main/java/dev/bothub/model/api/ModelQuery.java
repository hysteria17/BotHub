package dev.bothub.model.api;

import dev.bothub.http.CollectionQuery;
import dev.bothub.model.domain.ModelPageQuery;
import dev.bothub.model.domain.ModelPageQuery.Field;
import dev.bothub.model.domain.ModelPageQuery.Order;
import java.util.Map;

final class ModelQuery {
    private static final Map<String, Field> SORT_FIELDS =
            Map.of("id", Field.ID, "name", Field.NAME, "requestCostBotties", Field.REQUEST_COST);

    private ModelQuery() {}

    static ModelPageQuery parse(Map<String, String[]> parameters) {
        var query =
                CollectionQuery.parse(
                        parameters,
                        SORT_FIELDS,
                        Field.ID,
                        () -> new ModelApiException(ModelApiException.INVALID_QUERY));
        var order =
                query.order().stream()
                        .map(term -> new Order(term.field(), term.descending()))
                        .toList();
        return new ModelPageQuery(query.page(), query.pageSize(), order);
    }

    static long id(String value) {
        return CollectionQuery.positiveId(
                value, () -> new ModelApiException(ModelApiException.INVALID_ID));
    }
}
