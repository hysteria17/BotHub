package dev.bothub.bot.persistence;

import dev.bothub.bot.domain.BotSortField;
import dev.bothub.bot.domain.BotSummary;
import dev.bothub.bot.domain.CatalogBot;
import dev.bothub.http.CollectionQuery;
import java.util.List;
import java.util.Optional;

public interface BotPages {
    List<BotSummary> findPage(CollectionQuery<BotSortField> query, Long ownerId);

    List<CatalogBot.Card> findCatalogPage(CollectionQuery<BotSortField> query, String search);

    Optional<CatalogBot> findPublished(long id);
}
