package com.exchange.matching.service;

import com.exchange.matching.cache.CacheNames;
import com.exchange.matching.cache.CacheProperties;
import com.exchange.matching.dto.CacheOverviewResponse;
import com.exchange.matching.dto.CacheOverviewResponse.HibernateCacheStats;
import com.exchange.matching.dto.CacheStatsResponse;
import com.exchange.matching.model.ActivityType;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** Supervision des caches par l'administrateur: statistiques et vidage. */
@Service
public class CacheAdminService {

    @Autowired
    private CacheManager cacheManager;
    @Autowired
    private CacheProperties properties;
    @Autowired
    private EntityManagerFactory entityManagerFactory;
    @Autowired
    private ActivityLogService activityLog;

    public CacheOverviewResponse overview() {
        List<CacheStatsResponse> caches = new ArrayList<>();
        for (String name : CacheNames.ALL) {
            caches.add(statsOf(name, unwrap(cacheManager.getCache(name))));
        }
        return new CacheOverviewResponse(properties.mode().name(), caches, hibernateStats());
    }

    /** Vide tous les caches applicatifs et le cache de second niveau d'Hibernate. */
    public CacheOverviewResponse clearAll(String admin) {
        for (String name : CacheNames.ALL) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
        entityManagerFactory.getCache().evictAll();
        activityLog.record(admin, ActivityType.CACHES_CLEARED, "Tous les caches vides");
        return overview();
    }

    private CacheStatsResponse statsOf(String name, Cache cache) {
        long ttl = properties.ttlOf(name).toSeconds();
        if (cache instanceof CaffeineCache caffeine) {
            CacheStats stats = caffeine.getNativeCache().stats();
            return CacheStatsResponse.of(name, ttl, caffeine.getNativeCache().estimatedSize(), stats.hitCount(), stats.missCount());
        }
        if (cache instanceof RedisCache redis) {
            var stats = redis.getStatistics();
            return CacheStatsResponse.of(name, ttl, null, stats.getHits(), stats.getMisses());
        }
        return CacheStatsResponse.of(name, ttl, null, 0, 0);
    }

    /** Le CacheManager est "transaction-aware": chaque cache est enveloppe dans un decorateur. */
    private static Cache unwrap(Cache cache) {
        return cache instanceof TransactionAwareCacheDecorator decorator ? decorator.getTargetCache() : cache;
    }

    private HibernateCacheStats hibernateStats() {
        SessionFactory sessionFactory = entityManagerFactory.unwrap(SessionFactory.class);
        Statistics stats = sessionFactory.getStatistics();
        boolean enabled = sessionFactory.getSessionFactoryOptions().isSecondLevelCacheEnabled();
        return new HibernateCacheStats(enabled, stats.getSecondLevelCacheHitCount(), stats.getSecondLevelCacheMissCount(),
            stats.getSecondLevelCachePutCount(), stats.getQueryExecutionCount(), stats.getEntityLoadCount());
    }
}
