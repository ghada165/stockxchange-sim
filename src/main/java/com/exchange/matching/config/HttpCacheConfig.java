package com.exchange.matching.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

import java.time.Duration;

/**
 * Cache HTTP (cote navigateur), pour les donnees PUBLIQUES du marche.
 *
 * 1. ETag: ShallowEtagHeaderFilter calcule une empreinte (hash) de chaque
 *    reponse de /api/market/**. Le navigateur la renvoie ensuite dans
 *    If-None-Match; si la reponse n'a pas change, le serveur repond
 *    "304 Not Modified" SANS corps: moins de donnees sur le reseau.
 *
 * 2. Cache-Control: chaque route du marche dit combien de temps sa reponse
 *    peut etre reutilisee sans redemander (voir les constantes ci-dessous et
 *    MarketController).
 *
 * Les donnees PRIVEES (wallet, ordres, historique, profil, admin) ne sont
 * jamais mises en cache par le navigateur: Spring Security leur ajoute
 * "Cache-Control: no-cache, no-store" par defaut.
 */
@Configuration
public class HttpCacheConfig {

    /** Donnees qui changent a chaque ordre (prix, carnet, transactions): toujours revalider, via l'ETag. */
    public static final CacheControl LIVE = CacheControl.noCache().cachePublic();

    /** Statistiques 24 h: reutilisables 10 s. */
    public static final CacheControl STATS = CacheControl.maxAge(Duration.ofSeconds(10)).cachePublic();

    /** Chandeliers: le dernier intervalle evolue lentement, reutilisables 15 s. */
    public static final CacheControl CANDLES = CacheControl.maxAge(Duration.ofSeconds(15)).cachePublic();

    /** Horaires du marche: modifies rarement par l'admin, reutilisables 30 s. */
    public static final CacheControl MARKET_HOURS = CacheControl.maxAge(Duration.ofSeconds(30)).cachePublic();

    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> etagFilter() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> registration =
            new FilterRegistrationBean<>(new ShallowEtagHeaderFilter());
        registration.addUrlPatterns("/api/market/*");
        registration.setName("etagFilter");
        return registration;
    }
}
