package dev.bothub.bot.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.bothub.bot.domain.CatalogBot;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "BOTHUB_TEST_REDIS_PASSWORD", matches = ".+")
class CatalogRedisTest {
    @Test
    void cachesAnEmptyPageWithoutRefreshingItsTtlAndReloadsAfterExpiry() {
        var server = new RedisStandaloneConfiguration("127.0.0.1", 6379);
        server.setPassword(System.getenv("BOTHUB_TEST_REDIS_PASSWORD"));
        var client =
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(2)).build();
        var connections = new LettuceConnectionFactory(server, client);
        connections.afterPropertiesSet();
        var redis = new StringRedisTemplate(connections);
        String entry = UUID.randomUUID().toString();
        String key = CatalogCacheConfiguration.CACHE_NAME + "::" + entry;
        var manager =
                new CatalogCacheConfiguration()
                        .redisCacheManager(connections, JsonMapper.builder().build());
        manager.afterPropertiesSet();
        var cache = manager.getCache(CatalogCacheConfiguration.CACHE_NAME);
        var empty = new CatalogBot.Page(List.of(), 0, 25, false, "");
        var populated =
                new CatalogBot.Page(
                        List.of(new CatalogBot.Card("1", "Synthetic", "Public")), 0, 25, false, "");

        try {
            assertThat(cache.get(entry)).isNull();
            cache.put(entry, empty);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () ->
                                    assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS))
                                            .isBetween(55_000L, 60_000L));
            assertThat(redis.expire(key, Duration.ofMillis(1500))).isTrue();
            assertThat(cache.get(entry, CatalogBot.Page.class)).isEqualTo(empty);
            assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 1500L);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> Boolean.FALSE.equals(redis.hasKey(key)));
            assertThat(cache.get(entry)).isNull();
            cache.put(entry, populated);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () ->
                                    assertThat(cache.get(entry, CatalogBot.Page.class))
                                            .isEqualTo(populated));
        } finally {
            try {
                redis.delete(key);
            } finally {
                connections.destroy();
            }
        }
    }
}
