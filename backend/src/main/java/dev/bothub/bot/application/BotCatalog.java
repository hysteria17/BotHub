package dev.bothub.bot.application;

import dev.bothub.bot.domain.BotSortField;
import dev.bothub.bot.domain.CatalogBot;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.http.CollectionQuery;
import dev.bothub.http.CollectionQuery.Order;
import java.util.List;
import java.util.UUID;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
public class BotCatalog {
    private static final CollectionQuery<BotSortField> DEFAULT_PAGE =
            new CollectionQuery<>(0, 25, List.of(new Order<>(BotSortField.ID, false)));
    private final BotRepository bots;
    private volatile String defaultPageCacheKey = UUID.randomUUID().toString();

    BotCatalog(BotRepository bots) {
        this.bots = bots;
    }

    @Cacheable(
            cacheNames = CatalogCacheConfiguration.CACHE_NAME,
            condition = "#root.target.isDefaultPage(#p0, #p1)",
            key = "#root.target.defaultPageCacheKey()")
    public CatalogBot.Page list(CollectionQuery<BotSortField> query, String search) {
        var rows = bots.findCatalogPage(query, search);
        return new CatalogBot.Page(
                rows.stream().limit(query.pageSize()).toList(),
                query.page(),
                query.pageSize(),
                rows.size() > query.pageSize(),
                search);
    }

    public boolean isDefaultPage(CollectionQuery<BotSortField> query, String search) {
        return search.isEmpty() && DEFAULT_PAGE.equals(query);
    }

    public String defaultPageCacheKey() {
        return defaultPageCacheKey;
    }

    @TransactionalEventListener
    public void catalogChanged(BotManagement.CatalogChanged event) {
        // In-flight fills retain their original key. Redis expires the old entries.
        defaultPageCacheKey = UUID.randomUUID().toString();
    }

    public CatalogBot view(long id) {
        return bots.findPublished(id)
                .orElseThrow(
                        () -> new BotOperationException(BotOperationException.Failure.NOT_FOUND));
    }
}
