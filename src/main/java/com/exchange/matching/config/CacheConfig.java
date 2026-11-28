package com.exchange.matching.config;

import com.exchange.matching.cache.CacheNames;
import com.exchange.matching.cache.CacheProperties;
import com.exchange.matching.dto.CandleResponse;
import com.exchange.matching.dto.MarketSummaryResponse;
import com.exchange.matching.dto.SymbolStatsResponse;
import com.exchange.matching.dto.UserProfileResponse;
import com.exchange.matching.model.SymbolInfo;
import com.exchange.matching.security.UserSecurityState;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.type.TypeFactory;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.apache.commons.logging.LogFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.cache.transaction.TransactionAwareCacheManagerProxy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration du cache applicatif (abstraction Spring Cache).
 *
 * Le code metier n'utilise que les annotations @Cacheable / @CachePut /
 * @CacheEvict: il ne sait pas OU les donnees sont gardees. Le stockage se
 * choisit ici, avec exchange.cache.mode:
 *
 *   LOCAL (defaut) - monolithe / full-stack, une seule instance de l'application:
 *     Caffeine, cache en memoire de la JVM. Tres rapide (pas de reseau), mais
 *     chaque instance aurait sa propre copie.
 *
 *   REDIS - microservices / plusieurs instances derriere un repartiteur:
 *     un seul cache partage. Une invalidation faite par une instance est vue
 *     immediatement par toutes les autres.
 *
 * Dans les deux cas:
 *   - chaque cache a sa duree de vie (TTL) et, en local, une taille maximale;
 *   - le CacheManager est "transaction-aware": une ecriture ou une invalidation
 *     demandee pendant une transaction n'est appliquee qu'apres son COMMIT (on ne
 *     met jamais en cache une donnee qui serait ensuite annulee par un rollback);
 *   - une panne du cache n'est pas une panne de l'application: l'erreur est
 *     journalisee et la donnee est lue en base (LoggingCacheErrorHandler).
 */
@Configuration
@EnableCaching
@EnableConfigurationProperties(CacheProperties.class)
public class CacheConfig implements CachingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    /** Cache LOCAL: un cache Caffeine par nom, avec son TTL, sa taille maximale et ses statistiques. */
    @Bean
    @ConditionalOnProperty(name = "exchange.cache.mode", havingValue = "local", matchIfMissing = true)
    public CacheManager localCacheManager(CacheProperties properties) {
        CaffeineCacheManager manager = new CaffeineCacheManager();
        manager.setAllowNullValues(false);
        for (String name : CacheNames.ALL) {
            manager.registerCustomCache(name, Caffeine.newBuilder()
                .maximumSize(properties.maximumSize())
                .expireAfterWrite(properties.ttlOf(name))
                .recordStats()
                .build());
        }
        log.info("Cache LOCAL (Caffeine): {} caches, {} entrees max chacun", CacheNames.ALL.size(), properties.maximumSize());
        return new TransactionAwareCacheManagerProxy(manager);
    }

    /**
     * Cache DISTRIBUE: Redis. Les valeurs sont stockees en JSON lisible, avec un
     * serialiseur TYPE par cache (pas de type Java ecrit dans le JSON, donc pas
     * de deserialisation polymorphe exploitable par un attaquant), et les cles
     * prefixees "stockxchange:<cache>::<cle>".
     */
    @Bean
    @ConditionalOnProperty(name = "exchange.cache.mode", havingValue = "redis")
    public CacheManager redisCacheManager(RedisConnectionFactory connectionFactory, CacheProperties properties,
                                          ObjectMapper objectMapper) {
        TypeFactory types = objectMapper.getTypeFactory();
        Map<String, JavaType> valueTypes = Map.of(
            CacheNames.SYMBOLS, types.constructCollectionType(List.class, SymbolInfo.class),
            CacheNames.MARKET_SUMMARIES, types.constructCollectionType(List.class, MarketSummaryResponse.class),
            CacheNames.SYMBOL_STATS, types.constructType(SymbolStatsResponse.class),
            CacheNames.CANDLES, types.constructCollectionType(List.class, CandleResponse.class),
            CacheNames.USER_SECURITY, types.constructType(UserSecurityState.class),
            CacheNames.REVOKED_TOKENS, types.constructType(Boolean.class),
            CacheNames.USER_PROFILES, types.constructType(UserProfileResponse.class)
        );

        Map<String, RedisCacheConfiguration> configurations = new HashMap<>();
        for (String name : CacheNames.ALL) {
            configurations.put(name, RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(properties.ttlOf(name))
                .disableCachingNullValues()
                .prefixCacheNameWith(properties.keyPrefix())
                .serializeKeysWith(SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(SerializationPair.fromSerializer(
                    new Jackson2JsonRedisSerializer<>(objectMapper, valueTypes.get(name)))));
        }

        RedisCacheManager manager = RedisCacheManager.builder(connectionFactory)
            .withInitialCacheConfigurations(configurations)
            .disableCreateOnMissingCache() // un nom de cache inconnu est une erreur de programmation
            .enableStatistics()
            .build();
        manager.afterPropertiesSet();
        log.info("Cache DISTRIBUE (Redis): {} caches, prefixe '{}'", CacheNames.ALL.size(), properties.keyPrefix());
        return new TransactionAwareCacheManagerProxy(manager);
    }

    /** Une panne du cache (Redis injoignable...) ne doit jamais faire echouer une requete. */
    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler(LogFactory.getLog("com.exchange.matching.cache"), false);
    }
}
