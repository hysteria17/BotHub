package dev.bothub.model.application;

import dev.bothub.model.domain.ModelDetails;
import dev.bothub.model.domain.ModelPageQuery;
import dev.bothub.model.domain.ModelSettings;
import dev.bothub.model.persistence.Model;
import dev.bothub.model.persistence.ModelRepository;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.function.UnaryOperator;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelManagement {
    private final ModelRepository models;
    private final ModelEvents events;

    ModelManagement(ModelRepository models, ModelEvents events) {
        this.models = models;
        this.events = events;
    }

    public Page list(ModelPageQuery query) {
        var rows = models.findPage(query);
        var items = rows.stream().limit(query.pageSize()).map(Model::details).toList();
        return new Page(items, query.page(), query.pageSize(), rows.size() > query.pageSize());
    }

    public ModelDetails view(long id, LongConsumer identified) {
        return identify(models.findById(id).orElseThrow(this::notFound), identified).details();
    }

    @Transactional
    public ModelDetails create(long accountId, ModelSettings settings) {
        Model model = new Model(settings);
        save(model);
        events.onCommit(ModelEvents.Change.CREATED, accountId, model.getId());
        return model.details();
    }

    @Transactional
    public ModelDetails update(
            long accountId, long id, LongConsumer identified, UnaryOperator<ModelSettings> patch) {
        Model model = lock(id, identified);
        model.update(patch.apply(model.settings()));
        save(model);
        events.onCommit(ModelEvents.Change.UPDATED, accountId, id);
        return model.details();
    }

    @Transactional
    public void delete(long accountId, long id, LongConsumer identified) {
        models.delete(lock(id, identified));
        events.onCommit(ModelEvents.Change.DELETED, accountId, id);
    }

    private void save(Model model) {
        try {
            models.saveAndFlush(model);
        } catch (DataIntegrityViolationException error) {
            if (error.getCause() instanceof ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())
                    && "models_name_lower_unique".equals(violation.getConstraintName())) {
                throw new ModelOperationException(ModelOperationException.Failure.NAME_CONFLICT);
            }
            throw error;
        }
    }

    private Model lock(long id, LongConsumer identified) {
        return identify(models.lockById(id).orElseThrow(this::notFound), identified);
    }

    private static Model identify(Model model, LongConsumer identified) {
        identified.accept(model.getId());
        return model;
    }

    private ModelOperationException notFound() {
        return new ModelOperationException(ModelOperationException.Failure.NOT_FOUND);
    }

    public record Page(List<ModelDetails> items, int page, int pageSize, boolean hasNext) {}
}
