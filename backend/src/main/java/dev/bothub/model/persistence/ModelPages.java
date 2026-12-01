package dev.bothub.model.persistence;

import dev.bothub.http.CollectionQuery;
import dev.bothub.model.domain.ModelSortField;
import java.util.List;

public interface ModelPages {
    List<Model> findPage(CollectionQuery<ModelSortField> query);
}
