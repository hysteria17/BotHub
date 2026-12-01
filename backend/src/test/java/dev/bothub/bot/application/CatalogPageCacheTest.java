package dev.bothub.bot.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.bothub.bot.domain.BotSortField;
import dev.bothub.bot.domain.CatalogBot;
import dev.bothub.bot.persistence.BotRepository;
import dev.bothub.http.CollectionQuery;
import dev.bothub.http.CollectionQuery.Order;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig({BotCatalog.class, CatalogCacheConfiguration.class})
class CatalogPageCacheTest {
    private static final List<Order<BotSortField>> ID_ORDER =
            List.of(new Order<>(BotSortField.ID, false));
    private static final CollectionQuery<BotSortField> DEFAULT_PAGE =
            new CollectionQuery<>(0, 25, ID_ORDER);
    private static final CatalogBot.Card CARD = new CatalogBot.Card("1", "Study Bot", "Public");

    @MockitoBean private BotRepository repository;
    @MockitoBean private CacheManager manager;
    @Autowired private BotCatalog catalog;

    private final ConcurrentMapCache cache =
            spy(new ConcurrentMapCache(CatalogCacheConfiguration.CACHE_NAME));

    @BeforeEach
    void prepare() {
        when(manager.getCache(CatalogCacheConfiguration.CACHE_NAME)).thenReturn(cache);
    }

    @Test
    void cacheReadAndFillFailuresReturnTheDatabaseResult() {
        var unavailable = new RedisConnectionFailureException("Synthetic Redis failure");
        when(cache.get(anyString()))
                .thenThrow(new SerializationException("Synthetic invalid JSON"))
                .thenThrow(unavailable);
        doThrow(unavailable).when(cache).put(anyString(), any());
        when(repository.findCatalogPage(DEFAULT_PAGE, "")).thenReturn(List.of(CARD));

        assertThat(catalog.list(DEFAULT_PAGE, "").items()).containsExactly(CARD);
        assertThat(catalog.list(DEFAULT_PAGE, "").items()).containsExactly(CARD);
    }

    @Test
    void allNonDefaultQueriesAndDetailsBypassRedis() {
        assertThat(catalog.list(DEFAULT_PAGE, "search").items()).isEmpty();
        for (var query :
                List.of(
                        new CollectionQuery<>(1, 25, ID_ORDER),
                        new CollectionQuery<>(0, 26, ID_ORDER),
                        new CollectionQuery<>(0, 25, List.of(new Order<>(BotSortField.ID, true))),
                        new CollectionQuery<>(
                                0,
                                25,
                                List.of(
                                        new Order<>(BotSortField.NAME, false),
                                        ID_ORDER.getFirst())))) {
            assertThat(catalog.list(query, "").items()).isEmpty();
            verify(repository).findCatalogPage(query, "");
        }
        verify(repository).findCatalogPage(DEFAULT_PAGE, "search");
        var detail = new CatalogBot("1", "Study Bot", "Public", "Synthetic author");
        when(repository.findPublished(1)).thenReturn(Optional.of(detail));
        assertThat(catalog.view(1)).isEqualTo(detail);
        verify(cache, never()).get(any());
        verify(cache, never()).put(any(), any());
    }
}
