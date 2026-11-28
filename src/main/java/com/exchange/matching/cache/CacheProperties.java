package com.exchange.matching.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Reglages du cache (prefixe "exchange.cache" dans application.yml).
 *
 * @param mode         LOCAL (Caffeine, en memoire de l'application) ou REDIS (cache partage)
 * @param maximumSize  nombre maximal d'entrees par cache en mode LOCAL (eviction LRU au-dela)
 * @param defaultTtl   duree de vie par defaut d'une entree
 * @param ttl          duree de vie par cache, prioritaire sur defaultTtl
 * @param keyPrefix    prefixe des cles Redis (plusieurs applications peuvent partager un Redis)
 */
@ConfigurationProperties(prefix = "exchange.cache")
public record CacheProperties(
    Mode mode,
    Long maximumSize,
    Duration defaultTtl,
    Map<String, Duration> ttl,
    String keyPrefix
) {

    public enum Mode {
        /** Monolithe / full-stack: une seule instance, cache en memoire (Caffeine). */
        LOCAL,
        /** Microservices / plusieurs instances: cache partage dans Redis. */
        REDIS
    }

    public CacheProperties {
        if (mode == null) mode = Mode.LOCAL;
        if (maximumSize == null || maximumSize < 1) maximumSize = 10_000L;
        if (defaultTtl == null) defaultTtl = Duration.ofMinutes(10);
        // Cles normalisees (minuscules, sans tiret): "marketSummaries", "market-summaries"
        // et "marketsummaries" designent le meme cache, quelle que soit la facon dont
        // Spring Boot a lu la cle dans le YAML.
        Map<String, Duration> normalized = new HashMap<>();
        if (ttl != null) {
            ttl.forEach((name, duration) -> normalized.put(normalize(name), duration));
        }
        ttl = Map.copyOf(normalized);
        if (keyPrefix == null || keyPrefix.isBlank()) keyPrefix = "stockxchange:";
    }

    /** Duree de vie d'un cache donne. */
    public Duration ttlOf(String cacheName) {
        return ttl.getOrDefault(normalize(cacheName), defaultTtl);
    }

    private static String normalize(String name) {
        return name.replace("-", "").toLowerCase(java.util.Locale.ROOT);
    }
}
