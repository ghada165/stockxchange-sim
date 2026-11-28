package com.exchange.matching.dto;

/**
 * Statistiques d'un cache applicatif.
 *
 * @param size    entrees en memoire (mode local seulement; null en mode Redis)
 * @param hitRate part des lectures servies par le cache, de 0 a 1 (null si aucune lecture)
 */
public record CacheStatsResponse(
    String name,
    long ttlSeconds,
    Long size,
    long hits,
    long misses,
    Double hitRate
) {

    public static CacheStatsResponse of(String name, long ttlSeconds, Long size, long hits, long misses) {
        long reads = hits + misses;
        return new CacheStatsResponse(name, ttlSeconds, size, hits, misses, reads == 0 ? null : (double) hits / reads);
    }
}
