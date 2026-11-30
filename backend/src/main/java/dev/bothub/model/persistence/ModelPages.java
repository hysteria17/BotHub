package dev.bothub.model.persistence;

import dev.bothub.model.domain.ModelPageQuery;
import java.util.List;

public interface ModelPages {
    List<Model> findPage(ModelPageQuery query);
}
