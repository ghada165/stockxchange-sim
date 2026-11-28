package com.exchange.matching.cache;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Invalidation PROGRAMMATIQUE des donnees de marche en cache.
 *
 * Les lectures sont mises en cache de facon declarative (@Cacheable sur
 * TradingService.getMarketSummaries, ReportingService.stats et candles).
 * Ici, on vide exactement ce qu'un evenement de marche rend faux:
 *   - tout nouvel ordre ou annulation change les meilleurs prix -> resumes
 *   - une execution change en plus les statistiques et les chandeliers du symbole
 *
 * On passe par le CacheManager plutot que par @CacheEvict car la cle des
 * chandeliers est composee (symbole + intervalle): on retire les 4 cles du
 * symbole concerne, sans toucher aux autres symboles.
 */
@Component
public class MarketDataCache {

    /** Intervalles exposes par l'API (voir ReportingService). */
    public static final List<String> CANDLE_INTERVALS = List.of("1m", "5m", "15m", "1h");

    @Autowired
    private CacheManager cacheManager;

    /** Un ordre a ete place ou annule sur {@code symbol}; {@code traded} = au moins une execution. */
    public void marketChanged(String symbol, boolean traded) {
        clear(CacheNames.MARKET_SUMMARIES);
        if (traded) {
            evict(CacheNames.SYMBOL_STATS, symbol);
            for (String interval : CANDLE_INTERVALS) {
                evict(CacheNames.CANDLES, candleKey(symbol, interval));
            }
        }
    }

    /** Cle d'un chandelier en cache; utilisee aussi par @Cacheable dans ReportingService. */
    public static String candleKey(String symbol, String interval) {
        return symbol + ":" + interval;
    }

    private void evict(String cacheName, Object key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }

    private void clear(String cacheName) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.clear();
        }
    }
}
