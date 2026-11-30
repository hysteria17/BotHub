package dev.bothub.bot.application;

import dev.bothub.bot.domain.CatalogBot;
import java.time.Duration;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.JacksonObjectWriter;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableCaching
class CatalogCacheConfiguration implements CachingConfigurer {
    static final String CACHE_NAME = "bothub:catalog:v2";

    @Bean
    RedisCacheManager redisCacheManager(RedisConnectionFactory connections, ObjectMapper mapper) {
        var reader =
                mapper.readerFor(CatalogBot.Page.class)
                        .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                        .with(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES);
        var serializer =
                new JacksonJsonRedisSerializer<CatalogBot.Page>(
                        mapper,
                        reader.getValueType(),
                        (ignored, bytes, type) -> reader.readValue(bytes),
                        JacksonObjectWriter.create());
        var configuration =
                RedisCacheConfiguration.defaultCacheConfig()
                        .entryTtl(Duration.ofSeconds(60))
                        .disableCachingNullValues()
                        .serializeValuesWith(SerializationPair.fromSerializer(serializer));
        return RedisCacheManager.builder(connections)
                .withCacheConfiguration(CACHE_NAME, configuration)
                .disableCreateOnMissingCache()
                .build();
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler(false);
    }
}
