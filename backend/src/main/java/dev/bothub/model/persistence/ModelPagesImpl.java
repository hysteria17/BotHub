package dev.bothub.model.persistence;

import dev.bothub.http.CollectionQuery;
import dev.bothub.model.domain.ModelSortField;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.stream.Collectors;
import org.hibernate.Session;

class ModelPagesImpl implements ModelPages {
    private final EntityManager entities;

    ModelPagesImpl(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public List<Model> findPage(CollectionQuery<ModelSortField> query) {
        String order =
                query.order().stream()
                        .map(
                                term -> {
                                    String column =
                                            switch (term.field()) {
                                                case ID -> "id";
                                                case NAME -> "lower(name)";
                                                case REQUEST_COST -> "request_cost_botties";
                                            };
                                    return column + (term.descending() ? " DESC" : " ASC");
                                })
                        .collect(Collectors.joining(", "));
        return entities.unwrap(Session.class)
                .createNativeQuery(
                        "SELECT * FROM {h-schema}models ORDER BY "
                                + order
                                + " LIMIT :limit OFFSET :offset",
                        Model.class)
                .setParameter("limit", query.pageSize() + 1)
                .setParameter("offset", query.offset())
                .getResultList();
    }
}
