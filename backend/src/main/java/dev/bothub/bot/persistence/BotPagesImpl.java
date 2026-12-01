package dev.bothub.bot.persistence;

import dev.bothub.bot.domain.BotSortField;
import dev.bothub.bot.domain.BotSummary;
import dev.bothub.bot.domain.CatalogBot;
import dev.bothub.http.CollectionQuery;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.hibernate.Session;

class BotPagesImpl implements BotPages {
    private final EntityManager entities;

    BotPagesImpl(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public List<BotSummary> findPage(CollectionQuery<BotSortField> query, Long ownerId) {
        String scope = ownerId == null ? "" : " WHERE b.user_id = :ownerId";
        var rows =
                entities.unwrap(Session.class)
                        .createNativeQuery(
                                "SELECT cast(b.id as text), cast(b.user_id as text), b.name, b.type,"
                                        + " b.published FROM {h-schema}bots b"
                                        + scope
                                        + " ORDER BY "
                                        + orderBy(query)
                                        + " LIMIT :limit OFFSET :offset",
                                BotSummary.class)
                        .setParameter("limit", query.pageSize() + 1)
                        .setParameter("offset", query.offset());
        if (ownerId != null) {
            rows.setParameter("ownerId", ownerId);
        }
        return rows.getResultList();
    }

    @Override
    public List<CatalogBot.Card> findCatalogPage(
            CollectionQuery<BotSortField> query, String search) {
        String filter =
                search.isEmpty()
                        ? ""
                        : " AND (b.name ILIKE :pattern ESCAPE '!'"
                                + " OR b.description ILIKE :pattern ESCAPE '!')";
        var rows =
                entities.unwrap(Session.class)
                        .createNativeQuery(
                                "SELECT cast(b.id as text), b.name, b.description"
                                        + " FROM {h-schema}bots b WHERE b.published = true"
                                        + filter
                                        + " ORDER BY "
                                        + orderBy(query)
                                        + " LIMIT :limit OFFSET :offset",
                                CatalogBot.Card.class)
                        .setParameter("limit", query.pageSize() + 1)
                        .setParameter("offset", query.offset());
        if (!search.isEmpty()) {
            String literal = search.replace("!", "!!").replace("%", "!%").replace("_", "!_");
            rows.setParameter("pattern", "%" + literal + "%");
        }
        return rows.getResultList();
    }

    @Override
    public Optional<CatalogBot> findPublished(long id) {
        return entities.unwrap(Session.class)
                .createNativeQuery(
                        """
                        SELECT cast(b.id as text), b.name, b.description, u.username
                        FROM {h-schema}bots b JOIN {h-schema}users u ON u.id = b.user_id
                        WHERE b.published = true AND b.id = :id
                        """,
                        CatalogBot.class)
                .setParameter("id", id)
                .uniqueResultOptional();
    }

    private static String orderBy(CollectionQuery<BotSortField> query) {
        return query.order().stream()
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
    }
}
