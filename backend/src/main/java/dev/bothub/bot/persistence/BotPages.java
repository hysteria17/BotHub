package dev.bothub.bot.persistence;

import dev.bothub.bot.domain.BotPageQuery;
import dev.bothub.bot.domain.BotSummary;
import java.util.List;

public interface BotPages {
    List<BotSummary> findPage(BotPageQuery query, Long ownerId);
}
