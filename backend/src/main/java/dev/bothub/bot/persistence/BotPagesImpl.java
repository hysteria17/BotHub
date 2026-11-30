package dev.bothub.bot.persistence;

import dev.bothub.bot.domain.BotPageQuery;
import dev.bothub.bot.domain.BotSummary;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.stream.Collectors;
import org.hibernate.Session;

class BotPagesImpl implements BotPages {
    private final EntityManager entities;

    BotPagesImpl(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public List<BotSummary> findPage(BotPageQuery query, Long ownerId) {
        String order =
                query.order().stream()
                        .map(
                                term -> {
                                    String column =
                                            switch (term.field()) {
                                                case ID -> "b.id";
                                                case NAME -> "lower(b.name)";
                                            };
                                    return column + (term.descending() ? " DESC" : " ASC");
                                })
                        .collect(Collectors.joining(", "));
        String scope = ownerId == null ? "" : " WHERE b.user_id = :ownerId";
        var rows =
                entities.unwrap(Session.class)
                        .createNativeQuery(
                                "SELECT cast(b.id as text), cast(b.user_id as text), b.name, b.type,"
                                        + " b.published FROM {h-schema}bots b"
                                        + scope
                                        + " ORDER BY "
                                        + order
                                        + " LIMIT :limit OFFSET :offset",
                                BotSummary.class)
                        .setParameter("limit", query.pageSize() + 1)
                        .setParameter("offset", query.offset());
        if (ownerId != null) {
            rows.setParameter("ownerId", ownerId);
        }
        return rows.getResultList();
    }
}
