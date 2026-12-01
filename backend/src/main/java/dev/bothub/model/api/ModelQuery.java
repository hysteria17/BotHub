package dev.bothub.model.api;

import dev.bothub.http.CollectionQuery;
import dev.bothub.model.domain.ModelSortField;
import java.util.Map;

final class ModelQuery {
    private static final Map<String, ModelSortField> SORT_FIELDS =
            Map.of(
                    "id",
                    ModelSortField.ID,
                    "name",
                    ModelSortField.NAME,
                    "requestCostBotties",
                    ModelSortField.REQUEST_COST);

    private ModelQuery() {}

    static CollectionQuery<ModelSortField> parse(Map<String, String[]> parameters) {
        return CollectionQuery.parse(
                parameters,
                SORT_FIELDS,
                ModelSortField.ID,
                () -> new ModelApiException(ModelApiException.INVALID_QUERY));
    }

    static long id(String value) {
        return CollectionQuery.positiveId(value)
                .orElseThrow(() -> new ModelApiException(ModelApiException.INVALID_ID));
    }
}
