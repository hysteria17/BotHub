package dev.bothub.bot.application;

import dev.bothub.auth.application.Account;
import dev.bothub.bot.application.BotOperationException.Failure;
import dev.bothub.bot.domain.BotDetails;
import dev.bothub.bot.domain.BotSettings;
import dev.bothub.bot.domain.BotSortField;
import dev.bothub.bot.domain.BotSummary;
import dev.bothub.bot.persistence.Bot;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.http.CollectionQuery;
import java.util.List;
import java.util.function.UnaryOperator;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BotManagement {
    private final BotRepository bots;

    private final ApplicationEventPublisher events;

    BotManagement(BotRepository bots, ApplicationEventPublisher events) {
        this.bots = bots;
        this.events = events;
    }

    public record CatalogChanged() {}

    public Page list(Account account, CollectionQuery<BotSortField> query, boolean mine) {
        Long ownerId = mine ? Long.valueOf(account.id()) : ownerScope(account);
        var rows = bots.findPage(query, ownerId);
        return new Page(
                rows.stream().limit(query.pageSize()).toList(),
                query.page(),
                query.pageSize(),
                rows.size() > query.pageSize());
    }

    public BotDetails view(Account account, long id) {
        return bots.findManaged(id, ownerScope(account))
                .orElseThrow(BotManagement::notFound)
                .details();
    }

    @Transactional
    public BotDetails create(Account account, BotSettings settings) {
        Bot bot = new Bot(account.id(), settings);
        save(bot);
        return bot.details();
    }

    @Transactional
    public BotDetails update(Account account, long id, UnaryOperator<BotSettings> patch) {
        Bot bot = lock(account, id);
        BotSettings before = bot.settings();
        BotSettings after = patch.apply(before);
        bot.update(after);
        save(bot);
        if (before.published() != after.published()
                || (after.published()
                        && (!before.name().equals(after.name())
                                || !before.description().equals(after.description())))) {
            events.publishEvent(new CatalogChanged());
        }
        return bot.details();
    }

    @Transactional
    public void delete(Account account, long id) {
        Bot bot = lock(account, id);
        bots.delete(bot);
        if (bot.settings().published()) {
            events.publishEvent(new CatalogChanged());
        }
    }

    private Bot lock(Account account, long id) {
        return bots.lockManaged(id, ownerScope(account)).orElseThrow(BotManagement::notFound);
    }

    private void save(Bot bot) {
        try {
            bots.saveAndFlush(bot);
        } catch (DataIntegrityViolationException error) {
            if (error.getCause() instanceof ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())
                    && "bots_name_lower_unique".equals(violation.getConstraintName())) {
                throw new BotOperationException(Failure.NAME_CONFLICT);
            }
            throw error;
        }
    }

    private static BotOperationException notFound() {
        return new BotOperationException(Failure.NOT_FOUND);
    }

    private static Long ownerScope(Account account) {
        return account.admin() ? null : account.id();
    }

    public record Page(List<BotSummary> items, int page, int pageSize, boolean hasNext) {}
}
