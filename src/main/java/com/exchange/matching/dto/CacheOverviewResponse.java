package com.exchange.matching.dto;

import java.util.List;

/**
 * Vue d'ensemble des caches (GET /api/admin/caches).
 *
 * @param mode      LOCAL (Caffeine) ou REDIS
 * @param caches    caches applicatifs (Spring Cache)
 * @param hibernate cache de second niveau d'Hibernate et nombre de requetes SQL
 */
public record CacheOverviewResponse(
    String mode,
    List<CacheStatsResponse> caches,
    HibernateCacheStats hibernate
) {

    /**
     * @param secondLevelCacheEnabled le cache L2 est-il actif (coupe en mode Redis)
     * @param queryCount              requetes SQL (JPQL / derivees) executees depuis le demarrage
     * @param entityLoads             entites chargees depuis la base
     */
    public record HibernateCacheStats(
        boolean secondLevelCacheEnabled,
        long secondLevelHits,
        long secondLevelMisses,
        long secondLevelPuts,
        long queryCount,
        long entityLoads
    ) {}
}
