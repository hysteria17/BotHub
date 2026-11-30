package dev.bothub.bot.persistence;

import dev.bothub.bot.domain.BotPageQuery;
import dev.bothub.bot.domain.BotSummary;
import dev.bothub.bot.domain.CatalogBot;
import java.util.List;
import java.util.Optional;

public interface BotPages {
    List<BotSummary> findPage(BotPageQuery query, Long ownerId);

    List<CatalogBot.Card> findCatalogPage(BotPageQuery query, String search);

    Optional<CatalogBot> findPublished(long id);
}
